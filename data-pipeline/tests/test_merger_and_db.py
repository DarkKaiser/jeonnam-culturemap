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
