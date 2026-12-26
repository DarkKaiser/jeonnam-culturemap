"""엑셀(.xlsx) 및 CSV 자동 헤더 탐지·컬럼 매핑 파서 테스트."""

import io

import openpyxl
import pytest

from pipeline.excel_importer import parse_spreadsheet_bytes


def _make_xlsx_bytes() -> bytes:
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "가맹점목록"
    ws.append(["2026년 전남청년 문화복지카드 가맹점 안내"])
    ws.append(["기준일: 2026-03-01"])
    ws.append(["연번", "시군구", "가맹점명", "업종명", "도로명주소", "연락처", "사업자등록번호"])
    ws.append([1, "순천시", "순천 중앙서점", "서점", "전남 순천시 중앙로 10", "061-744-1111", "416-11-12345"])
    ws.append([2, "여수시", "여수 헬스장", "헬스클럽", "전라남도 여수시 시청로 20", "061-655-2222", ""])
    buf = io.BytesIO()
    wb.save(buf)
    wb.close()
    return buf.getvalue()


def test_parse_xlsx_auto_header_detection():
    parsed = parse_spreadsheet_bytes("순천_광주은행.xlsx", _make_xlsx_bytes())
    assert parsed.selected_sheet == "가맹점목록"
    assert parsed.header_row_index == 2
    assert parsed.column_mapping["sigungu"] == 1
    assert parsed.column_mapping["name"] == 2
    assert parsed.column_mapping["raw_category"] == 3
    assert parsed.column_mapping["address"] == 4
    assert len(parsed.rows) == 2
    assert parsed.rows[0].name == "순천 중앙서점"
    assert parsed.rows[1].sigungu == "여수시"


def test_parse_cp949_csv_and_mapping_override():
    csv_text = "지역,업체명,분류,소재지\n해남군,해남시네마,영화관,전남 해남군 해남읍 중앙1로 50\n"
    raw = csv_text.encode("cp949")
    parsed = parse_spreadsheet_bytes("해남_농협.csv", raw)
    assert len(parsed.rows) == 1
    assert parsed.rows[0].name == "해남시네마"
    assert parsed.rows[0].sigungu == "해남군"

    # 매핑 오버라이드 테스트
    overridden = parse_spreadsheet_bytes(
        "해남_농협.csv",
        raw,
        column_mapping_override={"name": 1, "address": 3, "sigungu": 0, "raw_category": None},
    )
    assert overridden.rows[0].raw_category == ""


def test_unsupported_extension_raises():
    with pytest.raises(ValueError):
        parse_spreadsheet_bytes("stores.pdf", b"dummy")


def test_corrupted_excel_and_invalid_mapping_raise_value_error():
    with pytest.raises(ValueError, match="손상되었거나"):
        parse_spreadsheet_bytes("broken.xlsx", b"not-a-valid-zip-content")
    with pytest.raises(ValueError, match="손상되었거나"):
        parse_spreadsheet_bytes("broken.xls", b"<html>not-an-xls</html>")

    raw_xlsx = _make_xlsx_bytes()
    with pytest.raises(ValueError, match="columnMapping"):
        parse_spreadsheet_bytes("ok.xlsx", raw_xlsx, column_mapping_override=["bad"])  # type: ignore[arg-type]
    with pytest.raises(ValueError, match="컬럼 매핑 인덱스"):
        parse_spreadsheet_bytes("ok.xlsx", raw_xlsx, column_mapping_override={"name": True})


def test_excel_consecutive_empty_rows_stop_and_row_limit(monkeypatch):
    import pipeline.excel_importer as ei

    wb = openpyxl.Workbook()
    ws = wb.active
    ws.append(["시군", "상호명", "소재지"])
    ws.append(["순천시", "첫번째 서점", "전남 순천시 중앙로 1"])
    for _ in range(10):
        ws.append([None, None, None])
    ws.append(["순천시", "뒤쪽 고아 행", "전남 순천시 중앙로 99"])
    buf = io.BytesIO()
    wb.save(buf)
    wb.close()

    monkeypatch.setattr(ei, "MAX_CONSECUTIVE_EMPTY_ROWS", 5)
    parsed = parse_spreadsheet_bytes("trailing_empty.xlsx", buf.getvalue())
    assert [r.name for r in parsed.rows] == ["첫번째 서점"]

    monkeypatch.setattr(ei, "MAX_IMPORT_ROWS", 1)
    with pytest.raises(ValueError, match="허용 상한"):
        parse_spreadsheet_bytes("too_many.xlsx", _make_xlsx_bytes())
