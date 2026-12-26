"""카드사 중복 병합, 선택 범위 동기화, 수동편집 보호, CRUD 및 내보내기 테스트."""

from pathlib import Path

from pipeline.categories import CARD_GWANGJU_BANK, CARD_NH_CARD
from pipeline.geocoder import NoOpGeocoderClient, StoreGeocoder
from pipeline.merger import (
    ImportOptions,
    MERGE_MODE_SCOPED_SYNC,
    MERGE_MODE_UPSERT,
    SIGUNGU_SCOPE_FILE,
    build_import_plan,
    commit_import_plan,
)
from pipeline.normalizer import RawImportRow
from pipeline.store_db import CultureStoreDB


def test_card_merge_and_scoped_sync_preserves_other_card_and_manual_lock(tmp_path: Path):
    db = CultureStoreDB(tmp_path / "culturemap.db")
    geocoder = StoreGeocoder(NoOpGeocoderClient())

    # 1. 광주은행 파일 업로드 (순천 2곳)
    gj_rows = [
        RawImportRow(2, "순천 CGV", "전남 순천시 장명로 30", "순천시", "영화관", "1544-1122", "416-81-10001"),
        RawImportRow(3, "순천 독서실", "전남 순천시 왕지로 15", "순천시", "독서실", "", "416-81-10002"),
    ]
    plan1 = build_import_plan(
        db, gj_rows, ImportOptions(card_scope=CARD_GWANGJU_BANK, merge_mode=MERGE_MODE_UPSERT)
    )
    assert plan1.summary_dict()["addedCount"] == 2
    commit_import_plan(db, plan1, filename="gj_v1.xlsx", geocoder=geocoder)

    # 2. 농협카드 파일 업로드 (순천 CGV 중복 + 해남 서점 신규) -> 순천 CGV는 공통(광주+농협)으로 병합
    nh_rows = [
        RawImportRow(2, "순천 CGV", "전라남도 순천시 장명로 30 3층", "순천", "영화관", "", "416-81-10001"),
        RawImportRow(3, "해남 책방", "전남 해남군 해남읍 중앙1로 10", "해남군", "서점", "", "415-11-20001"),
    ]
    plan2 = build_import_plan(
        db, nh_rows, ImportOptions(card_scope=CARD_NH_CARD, merge_mode=MERGE_MODE_UPSERT)
    )
    s2 = plan2.summary_dict()
    assert s2["addedCount"] == 1
    assert s2["mergedCardCount"] == 1
    commit_import_plan(db, plan2, filename="nh_v1.xlsx", geocoder=geocoder)

    stats = db.get_summary_stats()
    assert stats["activeCount"] == 3
    assert stats["cardCounts"]["BOTH"] == 1
    assert stats["cardCounts"]["GWANGJU_BANK"] == 2
    assert stats["cardCounts"]["NH_CARD"] == 2

    # 3. 수동 등록 매장 추가 (is_manual_locked=True)
    manual = db.create_manual_store(
        name="순천 수동 공방",
        category="HOBBY_GOODS",
        sigungu="순천시",
        address="전남 순천시 중앙로 99",
        support_gwangju=True,
        support_nh=False,
        is_manual_locked=True,
    )

    # 4. 광주은행 순천시 최신 파일로 scoped_sync 실행 (순천 CGV와 순천 독서실 모두 빠지고 신규 1곳만 있음)
    #    - 순천 CGV: 광주은행 플래그만 해제되고 농협카드 전용으로 생존!
    #    - 순천 독서실: 광주은행 전용이었으므로 삭제(deleted) 처리!
    #    - 순천 수동 공방: is_manual_locked=1 이므로 삭제 보호!
    #    - 해남 책방: 파일 시·군(순천시) 범위 밖이므로 무영향!
    gj_v2_rows = [
        RawImportRow(2, "순천 신규 헬스장", "전남 순천시 연향로 50", "순천시", "헬스장"),
    ]
    plan3 = build_import_plan(
        db,
        gj_v2_rows,
        ImportOptions(
            card_scope=CARD_GWANGJU_BANK,
            merge_mode=MERGE_MODE_SCOPED_SYNC,
            sigungu_scope=SIGUNGU_SCOPE_FILE,
        ),
    )
    s3 = plan3.summary_dict()
    assert s3["addedCount"] == 1
    assert s3["removedCount"] == 1
    assert s3["cardStrippedCount"] == 1
    assert s3["lockedProtectedCount"] >= 1
    commit_import_plan(db, plan3, filename="gj_v2.xlsx", geocoder=geocoder)

    all_active = db.list_stores(status="active", page_size=50)["items"]
    by_name = {item["name"]: item for item in all_active}
    assert "순천 CGV" in by_name
    assert by_name["순천 CGV"]["supportGwangju"] is False
    assert by_name["순천 CGV"]["supportNh"] is True
    assert "순천 독서실" not in by_name
    assert "순천 수동 공방" in by_name
    assert "해남 책방" in by_name
    assert "순천 신규 헬스장" in by_name

    # 5. CSV / XLSX 내보내기 및 수식 인젝션 방어 검증
    db.update_store(manual["id"], {"name": "=HYPERLINK(\"bad\")"})
    csv_bytes = db.export_stores_csv(status="active")
    assert b"'=HYPERLINK" in csv_bytes
    xlsx_bytes = db.export_stores_xlsx(status="active")
    assert len(xlsx_bytes) > 1000


def test_filters_sorting_bulk_and_destructive_preview(tmp_path: Path):
    db = CultureStoreDB(tmp_path / "culturemap.db")
    geocoder = StoreGeocoder(NoOpGeocoderClient())

    # 수동 등록 2곳(1곳 보호, 1곳 일반) — 좌표 미지정(pending)
    s_locked = db.create_manual_store(
        name="가나다 서점",
        category="BOOK_STATIONERY",
        sigungu="순천시",
        address="전남 순천시 중앙로 1",
        is_manual_locked=True,
    )
    s_normal = db.create_manual_store(
        name="하하하 공방",
        category="OTHER",
        sigungu="여수시",
        address="전남 여수시 중앙로 2",
        is_manual_locked=False,
    )

    # 1. manual_locked 필터("true"/"1"/"false"/"0") 모두 동일 동작
    assert db.list_stores(manual_locked="true")["total"] == 1
    assert db.list_stores(manual_locked="1")["total"] == 1
    assert db.list_stores(manual_locked="false")["total"] == 1
    assert db.list_stores(manual_locked="0")["total"] == 1

    # 2. 지오코딩 실패 탭 "pending"(대기 중) 사유 필터 일치 검증
    fl_all = db.list_geocode_failures()
    assert any(r["code"] == "pending" and r["count"] == 2 for r in fl_all["reasonSummary"])
    fl_pending = db.list_geocode_failures(reason_code="pending")
    assert fl_pending["total"] == 2

    # 3. 정렬 검증 (name asc / desc)
    asc_names = [x["name"] for x in db.list_stores(sort_by="name", sort_dir="asc")["items"]]
    desc_names = [x["name"] for x in db.list_stores(sort_by="name", sort_dir="desc")["items"]]
    assert asc_names == ["가나다 서점", "하하하 공방"]
    assert desc_names == ["하하하 공방", "가나다 서점"]

    # 4. 일괄 처리(bulk_update_stores) 및 실패 건 분리 검증
    bulk_cat = db.bulk_update_stores(
        [s_normal["id"], "non-existent-id"],
        action="set_category",
        value="HOBBY_GOODS",
    )
    assert bulk_cat["succeeded"] == 1
    assert bulk_cat["failed"] == 1
    assert db.get_store(s_normal["id"])["category"] == "HOBBY_GOODS"

    bulk_del = db.bulk_update_stores([s_normal["id"]], action="delete")
    assert bulk_del["succeeded"] == 1
    assert db.get_store(s_normal["id"])["status"] == "deleted"

    bulk_restore = db.bulk_update_stores([s_normal["id"]], action="restore")
    assert bulk_restore["succeeded"] == 1
    assert db.get_store(s_normal["id"])["status"] == "active"

    # 지원 카드사 일괄 변경(set_cards) 검증
    bulk_cards_gj = db.bulk_update_stores([s_normal["id"]], action="set_cards", value="GWANGJU_BANK")
    assert bulk_cards_gj["succeeded"] == 1
    st_after_gj = db.get_store(s_normal["id"])
    assert st_after_gj["supportGwangju"] is True and st_after_gj["supportNh"] is False

    bulk_cards_both = db.bulk_update_stores([s_normal["id"]], action="set_cards", value="BOTH")
    assert bulk_cards_both["succeeded"] == 1
    st_after_both = db.get_store(s_normal["id"])
    assert st_after_both["supportGwangju"] is True and st_after_both["supportNh"] is True

    # 5. Dry-Run 미리보기에서 신규 25건 + 삭제 1건일 때 삭제 항목이 sampleChanges/destructiveSamples에 우선 포함
    many_rows = [
        RawImportRow(i + 2, f"여수 신규매장 {i:02d}", f"전남 여수시 진남로 {i + 1}", "여수시", "서점")
        for i in range(25)
    ]
    plan = build_import_plan(
        db,
        many_rows,
        ImportOptions(
            card_scope="BOTH",
            merge_mode=MERGE_MODE_SCOPED_SYNC,
            sigungu_scope=SIGUNGU_SCOPE_FILE,
        ),
    )
    summary = plan.summary_dict()
    assert summary["addedCount"] == 25
    assert summary["removedCount"] == 1
    assert summary["totalChangeCount"] == 26
    assert any(c["action"] == "remove" for c in summary["sampleChanges"])
    assert len(summary["destructiveSamples"]) == 1
    assert summary["destructiveSamples"][0]["cardLabel"]
    assert s_locked["id"]  # 보호 매장 존재 유지 확인
    commit_res = commit_import_plan(db, plan, filename="yeosu_bulk.xlsx", geocoder=geocoder)
    assert commit_res["geocodeFailedInRun"] == 25
    assert len(commit_res["failedItems"]) == 25
    assert commit_res["failedItemsTruncated"] is False
    assert commit_res["failedItems"][0]["storeId"]
    assert commit_res["failedItems"][0]["reasonLabel"]

    # 6. 수동 좌표 미지정 매장에 clear_manual_coordinate 호출 시 ValueError 방어 검증
    try:
        db.clear_manual_coordinate(s_locked["id"])
        assert False, "수동 좌표 없는 매장 해제 시 예외가 발생해야 합니다."
    except ValueError:
        pass

    # 수동 좌표 등록 후 해제는 정상 동작
    db.set_manual_coordinate(s_locked["id"], 34.9506, 127.4872, memo="테스트 좌표")
    cleared = db.clear_manual_coordinate(s_locked["id"])
    assert cleared is not None
    assert cleared["isManualCoord"] is False
    assert cleared["latitude"] is None

    # 7. 지오코딩 실패 전용 CSV/XLSX 내보내기(실패 사유·시도 쿼리 포함) 검증
    fl_csv = db.export_geocode_failures_csv()
    assert "실패사유".encode("utf-8") in fl_csv
    assert "시도쿼리".encode("utf-8") in fl_csv
    fl_xlsx = db.export_geocode_failures_xlsx()
    assert len(fl_xlsx) > 1000


def test_audit_regressions_manual_coords_concurrency_and_validation(tmp_path: Path):
    import math
    import pytest

    from pipeline.geocoder import BaseGeocoderClient, GeocodeResult

    db = CultureStoreDB(tmp_path / "culturemap.db")

    # 1. 수동 좌표 매장에 자동 지오코딩 결과 적용 시 manual_coordinates 정합성 동기화 및 불필요 pending 증가 방지
    store = db.create_manual_store(
        name="순천 수동좌표 매장",
        category="BOOK_STATIONERY",
        sigungu="순천시",
        address="전남 순천시 중앙로 12",
        latitude=34.9506,
        longitude=127.4872,
    )
    assert store["isManualCoord"] is True
    fail_res = GeocodeResult(
        latitude=None,
        longitude=None,
        stage="failed",
        fail_reason_code="no_result",
        fail_reason_detail="검색 실패",
    )
    after_fail = db.apply_geocode_result(store["id"], fail_res)
    assert after_fail is not None
    assert after_fail["latitude"] is None
    assert after_fail["isManualCoord"] is False
    assert db.list_stores(geocode_status="manual")["total"] == 0

    pending_before = db.get_publish_state()["pendingChangesCount"]
    db.apply_geocode_result(store["id"], fail_res)
    assert db.get_publish_state()["pendingChangesCount"] == pending_before

    # 2. 삭제 + 수동편집 보호 매장은 다른 카드사 엑셀 업로드 시 자동 부활하지 않아야 함
    locked_del = db.create_manual_store(
        name="순천 삭제보호 매장",
        category="CULTURE_ARTS",
        sigungu="순천시",
        address="전남 순천시 장명로 77",
        support_gwangju=True,
        support_nh=False,
        is_manual_locked=True,
    )
    db.delete_store(locked_del["id"])
    plan_del = build_import_plan(
        db,
        [RawImportRow(2, "순천 삭제보호 매장", "전남 순천시 장명로 77", "순천시", "영화관")],
        ImportOptions(card_scope=CARD_NH_CARD, merge_mode=MERGE_MODE_UPSERT),
    )
    assert plan_del.summary_dict()["mergedCardCount"] == 0
    commit_import_plan(
        db, plan_del, filename="nh_no_revive.xlsx", geocoder=StoreGeocoder(NoOpGeocoderClient())
    )
    assert db.get_store(locked_del["id"])["status"] == "deleted"

    # 3. 지오코딩 도중 동일 매장 수동 추가(동시 편집) 시 IntegrityError 대신 안전 병합 + skip 재지오코딩 시 pending 증가
    class _MutatingGeocoderClient(BaseGeocoderClient):
        def __init__(self) -> None:
            self.injected = False

        def search_address(self, query: str):
            if not self.injected and "동시매장로" in query:
                self.injected = True
                db.create_manual_store(
                    name="순천 동시추가 매장",
                    category="BOOK_STATIONERY",
                    sigungu="순천시",
                    address="전남 순천시 동시매장로 5",
                    support_gwangju=True,
                    support_nh=False,
                    is_manual_locked=False,
                )
            return (34.9510, 127.4880), False

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, False

    plan_race = build_import_plan(
        db,
        [
            RawImportRow(2, "순천 동시추가 매장", "전남 순천시 동시매장로 5", "순천시", "서점"),
            RawImportRow(3, "순천 수동좌표 매장", "전남 순천시 중앙로 12", "순천시", "서점"),
        ],
        ImportOptions(card_scope=CARD_NH_CARD, merge_mode=MERGE_MODE_UPSERT),
    )
    res_race = commit_import_plan(
        db,
        plan_race,
        filename="race.xlsx",
        geocoder=StoreGeocoder(_MutatingGeocoderClient()),
    )
    assert res_race["status"] == "success"
    merged_race = db.list_stores(q="순천 동시추가 매장")["items"][0]
    assert merged_race["supportGwangju"] is True and merged_race["supportNh"] is True

    # 4. 지오코딩 중 예외 발생 시 import_runs에 status='failed' 및 error_message 보존
    class _BoomGeocoderClient(BaseGeocoderClient):
        def search_address(self, query: str):
            raise RuntimeError("boom_geocode")

        def search_keyword(self, query: str, *, expected_sigungu: str):
            raise RuntimeError("boom_geocode")

    plan_fail = build_import_plan(
        db,
        [RawImportRow(2, "여수 실패테스트 매장", "전남 여수시 중앙로 88", "여수시", "서점")],
        ImportOptions(card_scope=CARD_GWANGJU_BANK, merge_mode=MERGE_MODE_UPSERT),
    )
    with pytest.raises(RuntimeError, match="boom_geocode"):
        commit_import_plan(
            db, plan_fail, filename="boom.xlsx", geocoder=StoreGeocoder(_BoomGeocoderClient())
        )
    latest_run = db.list_runs(page=1, page_size=5)["items"][0]
    assert latest_run["status"] == "failed"
    assert "boom_geocode" in (latest_run["error_message"] or "")

    # 5. 좌표 NaN/범위/반쪽 입력 및 정책 타입 검증 + 배포 중 신규 변경 카운트 보존
    with pytest.raises(ValueError):
        db.create_manual_store(
            name="NaN 매장", category="OTHER", sigungu="순천시", address="전남 순천시 중앙로 1",
            latitude=math.nan, longitude=127.0,
        )
    with pytest.raises(ValueError):
        db.create_manual_store(
            name="반쪽좌표 매장", category="OTHER", sigungu="순천시", address="전남 순천시 중앙로 1",
            latitude=34.9, longitude=None,
        )
    with pytest.raises(ValueError):
        db.save_policy_info({"programYear": "not-a-year"})
    with pytest.raises(ValueError):
        db.save_policy_info({"gov24Url": "javascript:alert(1)"})

    snap = db.get_publish_state()["pendingChangesCount"]
    db.increment_pending_changes(2)
    db.mark_published(
        version="20261226-000001-1",
        total_active=1,
        geocoded_count=1,
        geocode_failed_count=0,
        snapshot_pending_count=snap,
    )
    assert db.get_publish_state()["pendingChangesCount"] == 2


def test_audit_round2_coordinate_preservation_address_reset_and_lost_update(tmp_path: Path):
    import sqlite3
    import time
    import pytest

    from pipeline.geocoder import (
        BaseGeocoderClient,
        FAIL_REASON_NOOP_GEOCODER,
        FAIL_REASON_TRANSIENT_ERROR,
        GeocodeResult,
    )
    from pipeline.merger import SIGUNGU_SCOPE_SELECTED

    db_path = tmp_path / "culturemap_r2.db"
    db = CultureStoreDB(db_path)

    # 1. 일시 API 오류/NoOp 지오코딩 실패 시 기존 정상·수동 좌표 보존 검증
    manual_store = db.create_manual_store(
        name="순천 보존테스트 서점",
        category="BOOK_STATIONERY",
        sigungu="순천시",
        address="전남 순천시 중앙로 55",
        latitude=34.9506,
        longitude=127.4872,
    )
    transient_fail = GeocodeResult(
        latitude=None,
        longitude=None,
        stage="transient_error",
        fail_reason_code=FAIL_REASON_TRANSIENT_ERROR,
        fail_reason_detail="일시 오류",
    )
    noop_fail = GeocodeResult(
        latitude=None,
        longitude=None,
        stage="noop",
        fail_reason_code=FAIL_REASON_NOOP_GEOCODER,
        fail_reason_detail="키 미설정",
    )
    after_transient = db.apply_geocode_result(manual_store["id"], transient_fail)
    assert after_transient is not None
    assert after_transient["latitude"] == 34.9506
    assert after_transient["isManualCoord"] is True

    after_noop = db.apply_geocode_result(manual_store["id"], noop_fail)
    assert after_noop is not None
    assert after_noop["latitude"] == 34.9506
    assert after_noop["isManualCoord"] is True

    # 2. 주소 수정 시 이전 지오코딩 실패 메타데이터 및 geocode_failures 초기화 검증
    fail_store = db.create_manual_store(
        name="여수 주소수정 테스트",
        category="OTHER",
        sigungu="여수시",
        address="전남 여수시 잘못된길 1",
        is_manual_locked=False,
    )
    db.apply_geocode_result(
        fail_store["id"],
        GeocodeResult(
            latitude=None,
            longitude=None,
            stage="failed",
            fail_reason_code="no_result",
            fail_reason_detail="검색 결과 없음",
            attempted_queries=("전라남도 여수시 잘못된길 1",),
        ),
    )
    assert db.get_store(fail_store["id"])["geocodeFailReasonCode"] == "no_result"
    assert db.get_store(fail_store["id"])["attemptedQueries"] == ["전라남도 여수시 잘못된길 1"]

    updated = db.update_store(fail_store["id"], {"address": "전남 여수시 진남로 10"})
    assert updated is not None
    assert updated["geocodeStatus"] == "pending"
    assert updated["geocodeFailReasonCode"] == ""
    assert updated["geocodeFailReasonDetail"] == ""
    assert updated["attemptedQueries"] == []

    # 3. scoped_sync + SELECTED_SIGUNGU 빈 목록 / 잘못된 시·군명 검증
    with pytest.raises(ValueError, match="1개 이상"):
        ImportOptions(
            card_scope=CARD_GWANGJU_BANK,
            merge_mode=MERGE_MODE_SCOPED_SYNC,
            sigungu_scope=SIGUNGU_SCOPE_SELECTED,
            selected_sigungu=(),
        ).validate()
    with pytest.raises(ValueError, match="유효하지 않은 시·군명"):
        ImportOptions(
            card_scope=CARD_GWANGJU_BANK,
            merge_mode=MERGE_MODE_SCOPED_SYNC,
            sigungu_scope=SIGUNGU_SCOPE_SELECTED,
            selected_sigungu=("없는시",),
        ).validate()

    # 4. 지오코딩 진행 중 수동 삭제된 매장에 대한 Lost Update 방어 검증
    race_store = db.create_manual_store(
        name="목포 동시삭제 서점",
        category="BOOK_STATIONERY",
        sigungu="목포시",
        address="전남 목포시 영산로 10",
        support_gwangju=True,
        support_nh=False,
        is_manual_locked=False,
    )

    class _DeleteDuringGeocodeClient(BaseGeocoderClient):
        def __init__(self) -> None:
            self.deleted = False

        def search_address(self, query: str):
            if not self.deleted:
                self.deleted = True
                time.sleep(1.1)  # started_at(초 단위) 이후로 확실히 진행
                db.delete_store(race_store["id"])
            return (34.8118, 126.3922), False

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, False

    plan_lu = build_import_plan(
        db,
        [RawImportRow(2, "목포 동시삭제 서점", "전남 목포시 영산로 10", "목포시", "서점", "061-244-0000")],
        ImportOptions(card_scope=CARD_GWANGJU_BANK, merge_mode=MERGE_MODE_UPSERT),
    )
    commit_import_plan(
        db,
        plan_lu,
        filename="lost_update.xlsx",
        geocoder=StoreGeocoder(_DeleteDuringGeocodeClient()),
    )
    assert db.get_store(race_store["id"])["status"] == "deleted"

    # 5. 서버 비정상 종료로 고착된 import_runs(status='running') 재기동 시 자동 failed 복구 검증
    raw_conn = sqlite3.connect(str(db_path))
    try:
        with raw_conn:
            raw_conn.execute(
                """
                INSERT INTO import_runs (run_type, started_at, status, filename)
                VALUES ('upload', '2026-12-26T10:00:00+09:00', 'running', 'crashed.xlsx')
                """
            )
    finally:
        raw_conn.close()
    db_reopened = CultureStoreDB(db_path)
    runs = db_reopened.list_runs(page=1, page_size=5)["items"]
    crashed = [r for r in runs if r["filename"] == "crashed.xlsx"][0]
    assert crashed["status"] == "failed"
    assert "재시작" in (crashed["error_message"] or "")

    # 6. get_summary_stats 캐시 적중 및 변경 시 무효화 검증
    s_before = db_reopened.get_summary_stats()
    assert db_reopened._stats_cache is not None
    s_cached = db_reopened.get_summary_stats()
    assert s_cached == s_before
    db_reopened.increment_pending_changes(1)
    assert db_reopened._stats_cache is None
    assert db_reopened.get_summary_stats()["pendingChangesCount"] == s_before["pendingChangesCount"] + 1


def test_audit_round3_skip_coord_preservation_and_stop_event(tmp_path: Path):
    import threading
    import pytest

    from pipeline.geocoder import BaseGeocoderClient, GeocodeResult

    db = CultureStoreDB(tmp_path / "culturemap_r3.db")

    # 1. skip 액션 재지오코딩 도중 다른 관리자가 좌표를 채운 경우 실패 결과로 좌표를 삭제하지 않아야 함
    s_skip = db.create_manual_store(
        name="순천 스킵보존 서점",
        category="BOOK_STATIONERY",
        raw_category="서점",
        sigungu="순천시",
        address="전남 순천시 중앙로 30",
        support_gwangju=True,
        support_nh=False,
        is_manual_locked=False,
    )

    class _RaceFixDuringSkipClient(BaseGeocoderClient):
        def __init__(self) -> None:
            self.fixed = False

        def search_address(self, query: str):
            if not self.fixed:
                self.fixed = True
                # 배치 지오코딩 도중 단건 지오코딩으로 좌표 확보
                db.apply_geocode_result(
                    s_skip["id"],
                    GeocodeResult(34.9506, 127.4872, "stage1_official", "전라남도 순천시 중앙로 30"),
                )
            return None, False

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, False

    plan_skip = build_import_plan(
        db,
        [RawImportRow(2, "순천 스킵보존 서점", "전남 순천시 중앙로 30", "순천시", "서점")],
        ImportOptions(card_scope=CARD_GWANGJU_BANK, merge_mode=MERGE_MODE_UPSERT),
    )
    commit_import_plan(
        db,
        plan_skip,
        filename="skip_race.xlsx",
        geocoder=StoreGeocoder(_RaceFixDuringSkipClient()),
    )
    after_skip = db.get_store(s_skip["id"])
    assert after_skip is not None
    assert after_skip["latitude"] == 34.9506
    assert after_skip["longitude"] == 127.4872

    # 2. update 시 일시 API 오류(transient_error)가 발생하면 기존 정상 좌표를 보존해야 함
    class _TransientErrClient(BaseGeocoderClient):
        def search_address(self, query: str):
            return None, True

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, True

    plan_upd = build_import_plan(
        db,
        [RawImportRow(2, "순천 스킵보존 서점", "전남 순천시 중앙로 30 2층", "순천시", "서점", "061-744-9999")],
        ImportOptions(card_scope=CARD_GWANGJU_BANK, merge_mode=MERGE_MODE_UPSERT),
    )
    commit_import_plan(
        db,
        plan_upd,
        filename="transient_upd.xlsx",
        geocoder=StoreGeocoder(_TransientErrClient()),
    )
    after_upd = db.get_store(s_skip["id"])
    assert after_upd is not None
    assert after_upd["latitude"] == 34.9506
    assert after_upd["longitude"] == 127.4872

    # 3. stop_event 설정 시 commit_import_plan이 안전 중단되고 import_runs에 failed 기록
    stop_ev = threading.Event()
    stop_ev.set()
    plan_stop = build_import_plan(
        db,
        [RawImportRow(2, "여수 중단테스트 서점", "전남 여수시 중앙로 99", "여수시", "서점")],
        ImportOptions(card_scope=CARD_GWANGJU_BANK, merge_mode=MERGE_MODE_UPSERT),
    )
    with pytest.raises(RuntimeError, match="중단"):
        commit_import_plan(
            db,
            plan_stop,
            filename="stopped.xlsx",
            geocoder=StoreGeocoder(NoOpGeocoderClient()),
            stop_event=stop_ev,
        )
    latest = db.list_runs(page=1, page_size=5)["items"][0]
    assert latest["filename"] == "stopped.xlsx"
    assert latest["status"] == "failed"


def test_audit_round4_relocated_address_clears_stale_coord_and_auth_error_preserves_existing(
    tmp_path: Path,
):
    from pipeline.geocoder import (
        BaseGeocoderClient,
        FAIL_REASON_AUTH_ERROR,
        GeocodeResult,
    )

    db = CultureStoreDB(tmp_path / "culturemap_r4.db")

    # 기존 매장 등록 (사업자번호 포함 + 기존 주소 좌표 보유)
    store = db.create_manual_store(
        name="순천 이전테스트 서점",
        category="BOOK_STATIONERY",
        raw_category="서점",
        sigungu="순천시",
        address="전라남도 순천시 중앙로 10",
        business_no="416-81-55555",
        support_gwangju=True,
        support_nh=False,
        is_manual_locked=False,
    )
    db.apply_geocode_result(
        store["id"],
        GeocodeResult(34.9506, 127.4872, "stage1_official", "전라남도 순천시 중앙로 10"),
    )
    assert db.get_store(store["id"])["latitude"] == 34.9506

    # 단건 인증 오류(auth_error) 시 기존 정상 좌표는 보존되어야 함
    after_auth_err = db.apply_geocode_result(
        store["id"],
        GeocodeResult(
            latitude=None,
            longitude=None,
            stage="auth_error",
            fail_reason_code=FAIL_REASON_AUTH_ERROR,
            fail_reason_detail="HTTP 401",
        ),
    )
    assert after_auth_err is not None
    assert after_auth_err["latitude"] == 34.9506

    # 동일 사업자번호로 다른 건물/도로(팔마로 200)로 이전된 엑셀 업로드 중 일시 API 오류가 발생하면
    # 옛 좌표가 새 주소에 고착되지 않고 NULL + geocode_failures로 전환되어야 함
    class _TransientErrClient(BaseGeocoderClient):
        def search_address(self, query: str):
            return None, True

        def search_keyword(self, query: str, *, expected_sigungu: str):
            return None, True

    plan_reloc = build_import_plan(
        db,
        [
            RawImportRow(
                row_index=2,
                name="순천 이전테스트 서점",
                address="전라남도 순천시 팔마로 200",
                sigungu="순천시",
                raw_category="서점",
                business_no="416-81-55555",
            )
        ],
        ImportOptions(card_scope=CARD_GWANGJU_BANK, merge_mode=MERGE_MODE_UPSERT),
    )
    assert any(a.location_changed for a in plan_reloc.actions)
    commit_import_plan(
        db,
        plan_reloc,
        filename="relocated.xlsx",
        geocoder=StoreGeocoder(_TransientErrClient()),
    )
    relocated = db.get_store(store["id"])
    assert relocated is not None
    assert "팔마로 200" in relocated["address"]
    assert relocated["latitude"] is None
    assert relocated["longitude"] is None
    assert relocated["geocodeStatus"] == "failed"
    assert db.list_geocode_failures()["total"] == 1


def test_run_changes_store_index_and_outside_jeonnam_filter(tmp_path: Path):
    import sqlite3

    db_path = tmp_path / "index_check.db"
    db = CultureStoreDB(db_path)

    with sqlite3.connect(str(db_path)) as conn:
        indexes = {
            row[0]
            for row in conn.execute(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'import_run_changes'"
            ).fetchall()
        }
        assert "idx_run_changes_store" in indexes

        plan_rows = conn.execute(
            """
            EXPLAIN QUERY PLAN
            SELECT c.run_id, c.change_type, c.card_summary, c.detail,
                   r.filename, r.finished_at, r.started_at
            FROM import_run_changes c
            LEFT JOIN import_runs r ON r.id = c.run_id
            WHERE c.store_id = ?
            ORDER BY c.id DESC
            LIMIT 10
            """,
            ("dummy-id",),
        ).fetchall()
        plan_text = " ".join(str(r[-1]) for r in plan_rows)
        assert "idx_run_changes_store" in plan_text

    # 시·군 미지정(자동 판별)으로 관외 주소 등록 시 '전남 외'로 분류 및 필터 조회 가능 검증
    outside = db.create_manual_store(
        name="광주 관외 테스트 서점",
        category="BOOK_STATIONERY",
        sigungu="",
        address="광주광역시 동구 충장로 10",
    )
    assert outside["sigungu"] == "전남 외"
    filtered = db.list_stores(sigungu="전남 외")
    assert filtered["total"] == 1
    assert filtered["items"][0]["id"] == outside["id"]
