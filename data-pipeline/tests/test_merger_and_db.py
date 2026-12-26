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
