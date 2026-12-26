"""다단계 폴백 지오코더 및 원자적 번들 빌더 테스트."""

import gzip
import json
from pathlib import Path
from typing import Optional

from pipeline.builder import build_atomic_bundle, compute_sha256, load_existing_manifest
from pipeline.geocoder import (
    BaseGeocoderClient,
    GeocodeCache,
    KakaoGeocoderClient,
    NoOpGeocoderClient,
    StoreGeocoder,
)
from pipeline.normalizer import NormalizedStore


class FakeGeocoderClient(BaseGeocoderClient):
    def __init__(self) -> None:
        self.calls = 0

    def search_address(self, query: str) -> tuple[Optional[tuple[float, float]], bool]:
        self.calls += 1
        if "삼향읍" in query:
            return (34.8118, 126.4628), False
        return None, False

    def search_keyword(self, query: str, *, expected_sigungu: str) -> tuple[Optional[tuple[float, float]], bool]:
        self.calls += 1
        if "순천 CGV" in query and expected_sigungu == "순천시":
            return (34.9506, 127.4872), False
        return None, False


def test_geocoder_typo_fallback_keyword_and_cache(tmp_path: Path):
    cache = GeocodeCache(tmp_path / "geocode_cache.db")
    client = FakeGeocoderClient()
    geocoder = StoreGeocoder(client=client, cache=cache)

    s_typo = NormalizedStore(
        id="s1",
        name="남악 서점",
        category="BOOK_STATIONERY",
        raw_category="서점",
        sigungu="무안군",
        address="전라남도 무안군 상향읍 남악로 10",
        support_nh=True,
    )
    s_kw = NormalizedStore(
        id="s2",
        name="순천 CGV",
        category="CULTURE_ARTS",
        raw_category="영화관",
        sigungu="순천시",
        address="전라남도 순천시 알수없는길 999",
        support_gwangju=True,
    )
    s_manual = NormalizedStore(
        id="s3",
        name="수동 매장",
        category="OTHER",
        raw_category="",
        sigungu="여수시",
        address="전라남도 여수시 중앙로 1",
        support_gwangju=True,
    )

    results, stats = geocoder.geocode_stores(
        [s_typo, s_kw, s_manual],
        manual_coords={"s3": (34.7604, 127.6622)},
    )
    assert stats.geocoded == 3
    assert stats.manual_used == 1
    assert results["s1"].stage == "stage2_typo_fixed"
    assert results["s2"].stage == "stage4_keyword"
    assert results["s3"].stage == "manual"

    # 두 번째 호출은 캐시 히트로 API 호출 0회
    prev_calls = client.calls
    res_cached, calls2 = geocoder.geocode_one(s_typo)
    assert res_cached.from_cache is True
    assert calls2 == 0
    assert client.calls == prev_calls


def test_atomic_bundle_and_policy_info(tmp_path: Path):
    stores = [
        NormalizedStore(
            id="abc123456789",
            name="순천 CGV",
            category="CULTURE_ARTS",
            raw_category="영화관",
            sigungu="순천시",
            address="전라남도 순천시 장명로 30",
            phone="1544-1122",
            business_no="416-81-10001",  # 번들에는 미노출되어야 함
            support_gwangju=True,
            support_nh=True,
            latitude=34.9506,
            longitude=127.4872,
        )
    ]
    artifact = build_atomic_bundle(
        stores,
        tmp_path / "public",
        policy_info={"noticeBanner": "2026년 신청 접수 중"},
    )
    manifest = load_existing_manifest(tmp_path / "public")
    assert manifest is not None
    assert manifest["totalCount"] == 1
    assert manifest["cardTypeCounts"] == {"GWANGJU_BANK": 1, "NH_CARD": 1, "BOTH": 1}
    assert manifest["policyInfo"]["noticeBanner"] == "2026년 신청 접수 중"
    assert manifest["sha256"] == compute_sha256(artifact.data_path)

    with gzip.open(artifact.data_path, "rt", encoding="utf-8") as gz:
        items = json.load(gz)
    assert len(items) == 1
    assert items[0]["cardTypes"] == ["GWANGJU_BANK", "NH_CARD"]
    assert "businessNo" not in items[0]


def test_kakao_search_candidates_ranking_and_noop():
    class _FakeResp:
        def __init__(self, payload: dict, status_code: int = 200) -> None:
            self._payload = payload
            self.status_code = status_code

        def json(self) -> dict:
            return self._payload

    class _FakeSession:
        def get(self, url: str, *, params: dict, headers: dict, timeout: float):
            if "keyword.json" in url:
                return _FakeResp(
                    {
                        "documents": [
                            {
                                "place_name": "서울 중앙서점",
                                "road_address_name": "서울 중구 세종대로 1",
                                "address_name": "서울 중구 태평로1가 1",
                                "y": "37.5665",
                                "x": "126.9780",
                                "category_name": "서점",
                            },
                            {
                                "place_name": "순천 중앙서점",
                                "road_address_name": "전남 순천시 중앙로 10",
                                "address_name": "전남 순천시 장천동 10",
                                "y": "34.9506",
                                "x": "127.4872",
                                "category_name": "서점",
                            },
                        ]
                    }
                )
            return _FakeResp(
                {
                    "documents": [
                        {
                            "address_type": "REGION",
                            "address_name": "전남 순천시",
                            "y": "34.9500",
                            "x": "127.4870",
                        },
                        {
                            "address_type": "ROAD_ADDR",
                            "address_name": "전남 순천시 중앙로 10",
                            "road_address": {
                                "address_name": "전남 순천시 중앙로 10",
                                "building_name": "중앙빌딩",
                            },
                            "address": {"address_name": "전남 순천시 장천동 10"},
                            "y": "34.9507",
                            "x": "127.4873",
                        },
                    ]
                }
            )

    client = KakaoGeocoderClient("dummy-key", delay_seconds=0.0, session=_FakeSession())  # type: ignore[arg-type]
    geocoder = StoreGeocoder(client=client)
    res = geocoder.search_candidates("중앙서점", sigungu="순천시", limit=5)
    assert res["available"] is True
    assert res["transientError"] is False
    # 순천시 + 전남 범위 내 후보가 서울 후보보다 상단에 정렬되고 REGION은 제외되어야 함
    assert len(res["items"]) == 3
    assert res["items"][0]["placeName"] == "순천 중앙서점"
    assert res["items"][0]["inJeonnam"] is True
    assert res["items"][1]["source"] == "address"
    assert res["items"][2]["placeName"] == "서울 중앙서점"
    assert res["items"][2]["inJeonnam"] is False

    # NoOpGeocoderClient는 available=False 반환
    noop_res = StoreGeocoder(NoOpGeocoderClient()).search_candidates("순천 중앙서점")
    assert noop_res["available"] is False
    assert noop_res["items"] == []


def test_atomic_bundle_concurrent_and_nan_rejection(tmp_path: Path):
    import concurrent.futures
    import math
    import pytest

    stores = [
        NormalizedStore(
            id="s1",
            name="순천 중앙서점",
            category="BOOK_STATIONERY",
            raw_category="서점",
            sigungu="순천시",
            address="전라남도 순천시 중앙로 10",
            support_gwangju=True,
            latitude=34.9506,
            longitude=127.4872,
        )
    ]

    # 멀티스레드 동시 번들 빌드 시 .tmp 파일명 충돌이 발생하지 않아야 함
    out_dir = tmp_path / "public_concurrent"
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        futs = [pool.submit(build_atomic_bundle, stores, out_dir) for _ in range(12)]
        for f in futs:
            art = f.result()
            assert art.manifest["totalCount"] == 1

    # NaN 좌표는 allow_nan=False로 직렬화 단계에서 차단되어야 함
    nan_store = NormalizedStore(
        id="nan1",
        name="비정상 좌표 매장",
        category="OTHER",
        raw_category="",
        sigungu="순천시",
        address="전라남도 순천시 중앙로 10",
        support_gwangju=True,
        latitude=math.nan,
        longitude=127.4872,
    )
    with pytest.raises(ValueError):
        build_atomic_bundle([nan_store], tmp_path / "public_nan")


def test_kakao_client_thread_local_sessions_and_cache_batch(tmp_path: Path):
    import threading

    client = KakaoGeocoderClient("dummy-key", delay_seconds=0.0)
    session_ids: list[int] = []

    def _collect():
        session_ids.append(id(client._get_session()))

    t1 = threading.Thread(target=_collect)
    t2 = threading.Thread(target=_collect)
    t1.start()
    t2.start()
    t1.join()
    t2.join()
    assert len(session_ids) == 2
    assert session_ids[0] != session_ids[1]

    # GeocodeCache.get_many 배치 조회 확인
    cache = GeocodeCache(tmp_path / "batch_cache.db")
    from pipeline.geocoder import GeocodeResult

    cache.put_batch(
        [
            ("k1", GeocodeResult(34.9, 127.4, "stage1_official", "q1")),
            ("k2", GeocodeResult(34.8, 126.4, "stage1_official", "q2")),
        ]
    )
    hits = cache.get_many(["k1", "k2", "missing"])
    assert set(hits.keys()) == {"k1", "k2"}
    assert hits["k1"].from_cache is True

    # close_current_thread_session / close 호출 시 추적 세션 정리 확인
    client._get_session()
    assert len(client._tracked_sessions) >= 1
    client.close_current_thread_session()
    assert getattr(client._thread_local, "session", None) is None
    client.close()
    assert len(client._tracked_sessions) == 0


def test_geocoder_checkpoint_batch_flush(tmp_path: Path):
    cache = GeocodeCache(tmp_path / "cp_cache.db")
    batch_sizes: list[int] = []
    orig_put_batch = cache.put_batch

    def _spy_put_batch(items):
        batch_sizes.append(len(items))
        return orig_put_batch(items)

    cache.put_batch = _spy_put_batch  # type: ignore[method-assign]

    class _OkClient(BaseGeocoderClient):
        def search_address(self, query: str):
            return (34.9506, 127.4872), False

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, False

    geocoder = StoreGeocoder(client=_OkClient(), cache=cache, checkpoint_every=2)
    stores = [
        NormalizedStore(
            id=f"s{i}",
            name=f"매장{i}",
            category="BOOK_STATIONERY",
            raw_category="서점",
            sigungu="순천시",
            address=f"전라남도 순천시 중앙로 {i}",
            support_gwangju=True,
        )
        for i in range(1, 6)
    ]
    _, stats = geocoder.geocode_stores(stores)
    assert stats.geocoded == 5
    # checkpoint_every=2 이므로 2, 2, 1 단위로 총 3회만 배치 저장되어야 함 (매 건 5회 아님)
    assert batch_sizes == [2, 2, 1]


def test_kakao_401_403_treated_as_transient_and_out_of_bounds_classified(tmp_path: Path):
    import threading
    import pytest
    from pipeline.geocoder import (
        FAIL_REASON_AUTH_ERROR,
        FAIL_REASON_OUT_OF_BOUNDS,
        FAIL_REASON_TRANSIENT_ERROR,
        GeocodeAuthError,
    )

    class _StatusResp:
        def __init__(self, status_code: int, payload: Optional[dict] = None) -> None:
            self.status_code = status_code
            self._payload = payload or {}

        def json(self) -> dict:
            return self._payload

    class _AuthErrorSession:
        def __init__(self) -> None:
            self.calls = 0

        def get(self, url: str, *, params: dict, headers: dict, timeout: float):
            self.calls += 1
            return _StatusResp(401)

    cache = GeocodeCache(tmp_path / "auth_err_cache.db")
    auth_sess = _AuthErrorSession()
    auth_client = KakaoGeocoderClient("bad-key", delay_seconds=0.0, session=auth_sess)  # type: ignore[arg-type]
    geocoder = StoreGeocoder(client=auth_client, cache=cache)
    store = NormalizedStore(
        id="s_auth",
        name="순천 중앙서점",
        category="BOOK_STATIONERY",
        raw_category="서점",
        sigungu="순천시",
        address="전라남도 순천시 중앙로 10 2층",
        support_gwangju=True,
    )
    res, api_calls = geocoder.geocode_one(store)
    assert res.ok is False
    assert res.fail_reason_code == FAIL_REASON_AUTH_ERROR
    # 401/403 인증 오류는 나머지 폴백 쿼리를 시도하지 않고 1회 호출에서 즉시 중단되어야 함
    assert api_calls == 1
    assert auth_sess.calls == 1
    # 401/403 오류는 14일 실패 캐시에 오염되어서는 안 됨
    cache_key = geocoder.build_cache_key(store.sigungu, store.address, store.name)
    assert cache.get(cache_key) is None

    # 후보 검색에서도 401/403은 500 대신 transientError 응답으로 안전 반환
    cand_auth = geocoder.search_candidates("순천 중앙서점", sigungu="순천시")
    assert cand_auth["transientError"] is True
    assert cand_auth["items"] == []

    # 배치 geocode_stores에서는 401/403 발생 시 즉시 GeocodeAuthError로 전체 작업 중단
    with pytest.raises(GeocodeAuthError):
        geocoder.geocode_stores([store, store])

    # 연속 일시 오류 시 단건은 최대 2쿼리, 배치는 max_consecutive_transient_errors에서 조기 중단
    class _AlwaysTransientClient(BaseGeocoderClient):
        def __init__(self) -> None:
            self.calls = 0

        def search_address(self, query: str):
            self.calls += 1
            return None, True

        def search_keyword(self, query: str, *, expected_sigungu: str):
            self.calls += 1
            return None, True

    tr_client = _AlwaysTransientClient()
    tr_geocoder = StoreGeocoder(client=tr_client, max_consecutive_transient_errors=3)
    tr_res, tr_calls = tr_geocoder.geocode_one(store)
    assert tr_res.fail_reason_code == FAIL_REASON_TRANSIENT_ERROR
    assert tr_calls == 2
    assert tr_client.calls == 2

    tr_client.calls = 0
    many_stores = [
        NormalizedStore(
            id=f"tr{i}",
            name=f"매장{i}",
            category="OTHER",
            raw_category="",
            sigungu="순천시",
            address=f"전라남도 순천시 중앙로 {i} 2층",
            support_gwangju=True,
        )
        for i in range(1, 10)
    ]
    with pytest.raises(RuntimeError, match="연속 발생"):
        tr_geocoder.geocode_stores(many_stores)
    # 3건 × 최대 2쿼리 = 6회 호출 후 즉시 중단 (9건 전체 호출 금지)
    assert tr_client.calls == 6

    # 전남 좌표 범위 이탈 시 FAIL_REASON_OUT_OF_BOUNDS로 정확히 분류되어야 함
    class _OutOfBoundsClient(BaseGeocoderClient):
        def search_address(self, query: str):
            return (37.5665, 126.9780), False  # 서울 좌표

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, False

    oob_geocoder = StoreGeocoder(client=_OutOfBoundsClient())
    oob_res, _ = oob_geocoder.geocode_one(store)
    assert oob_res.ok is False
    assert oob_res.fail_reason_code == FAIL_REASON_OUT_OF_BOUNDS

    # stop_event 설정 시 배치 지오코딩 조기 중단 및 처리 완료분 캐시 플러시 검증
    stop_ev = threading.Event()
    stop_cache = GeocodeCache(tmp_path / "stop_cache.db")

    class _StopAfterTwoClient(BaseGeocoderClient):
        def __init__(self) -> None:
            self.count = 0

        def search_address(self, query: str):
            self.count += 1
            if self.count >= 2:
                stop_ev.set()
            return (34.9506, 127.4872), False

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, False

    stop_client = _StopAfterTwoClient()
    stop_geocoder = StoreGeocoder(client=stop_client, cache=stop_cache, checkpoint_every=100)
    stores = [
        NormalizedStore(
            id=f"st{i}",
            name=f"매장{i}",
            category="BOOK_STATIONERY",
            raw_category="서점",
            sigungu="순천시",
            address=f"전라남도 순천시 중앙로 {i}",
            support_gwangju=True,
        )
        for i in range(1, 6)
    ]
    results, stats = stop_geocoder.geocode_stores(stores, stop_event=stop_ev)
    assert len(results) == 2
    assert stats.geocoded == 2
    # 체크포인트(100) 미달이어도 finally에서 캐시가 플러시되어야 함
    k1 = stop_geocoder.build_cache_key("순천시", "전라남도 순천시 중앙로 1", "매장1")
    assert stop_cache.get(k1) is not None


def test_geocode_cache_corrupt_recovery_cleans_wal_shm(tmp_path: Path):
    from pipeline.geocoder import GeocodeResult

    db_path = tmp_path / "corrupt_cache.db"
    wal_path = Path(f"{db_path}-wal")
    shm_path = Path(f"{db_path}-shm")
    db_path.write_bytes(b"not a valid sqlite database")
    wal_path.write_bytes(b"corrupt wal bytes")
    shm_path.write_bytes(b"corrupt shm bytes")

    cache = GeocodeCache(db_path)
    assert list(tmp_path.glob("corrupt_cache.corrupt.*"))
    cache.put_batch([("k_ok", GeocodeResult(34.9506, 127.4872, "stage1_official", "q"))])
    hit = cache.get("k_ok")
    assert hit is not None and hit.ok is True


def test_geocode_stores_skips_redundant_cache_get_and_reuses_batch_results(tmp_path: Path):
    cache = GeocodeCache(tmp_path / "prefetch_cache.db")
    single_get_calls = 0
    orig_get = cache.get

    def _spy_get(*args, **kwargs):
        nonlocal single_get_calls
        single_get_calls += 1
        return orig_get(*args, **kwargs)

    cache.get = _spy_get  # type: ignore[method-assign]

    class _CountingClient(BaseGeocoderClient):
        def __init__(self) -> None:
            self.calls = 0

        def search_address(self, query: str):
            self.calls += 1
            return (34.9506, 127.4872), False

        def search_keyword(self, query: str, *, expected_sigungu: str):
            self.calls += 1
            return None, False

    client = _CountingClient()
    geocoder = StoreGeocoder(client=client, cache=cache, checkpoint_every=100)
    stores = [
        NormalizedStore(
            id="s1",
            name="순천 중앙서점",
            category="BOOK_STATIONERY",
            raw_category="서점",
            sigungu="순천시",
            address="전라남도 순천시 중앙로 10",
            support_gwangju=True,
        ),
        # 동일 (sigungu, address, name) 캐시 키를 갖는 두 번째 매장
        NormalizedStore(
            id="s2",
            name="순천 중앙서점",
            category="BOOK_STATIONERY",
            raw_category="서점",
            sigungu="순천시",
            address="전라남도 순천시 중앙로 10",
            support_gwangju=True,
        ),
        NormalizedStore(
            id="s3",
            name="여수 문화서점",
            category="BOOK_STATIONERY",
            raw_category="서점",
            sigungu="여수시",
            address="전라남도 여수시 중앙로 20",
            support_gwangju=True,
        ),
    ]
    results, stats = geocoder.geocode_stores(stores)
    assert stats.geocoded == 3
    # 프리페치 이후 미스 건마다 cache.get() 단건 재조회가 일어나지 않아야 함
    assert single_get_calls == 0
    # s2는 같은 배치에서 방금 지오코딩된 s1 결과를 인메모리 프리페치 캐시에서 재사용해야 함
    assert client.calls == 2
    assert stats.cache_hits == 1
    assert results["s2"].from_cache is True
