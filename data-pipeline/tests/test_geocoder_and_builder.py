"""다단계 폴백 지오코더 및 원자적 번들 빌더 테스트."""

import gzip
import json
from pathlib import Path
from typing import Optional

from pipeline.builder import build_atomic_bundle, compute_sha256, load_existing_manifest
from pipeline.geocoder import BaseGeocoderClient, GeocodeCache, StoreGeocoder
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
