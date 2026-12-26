"""시·군청 공지 엑셀(.xlsx/.xls) 및 CSV 파일 자동 헤더 탐지·컬럼 매핑 파서."""

from __future__ import annotations

import csv
import io
import re
import zipfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Optional

from pipeline.normalizer import RawImportRow, clean_text

SUPPORTED_EXTENSIONS: frozenset[str] = frozenset({".xlsx", ".xls", ".csv"})
MAX_IMPORT_ROWS = 100_000
MAX_IMPORT_COLS = 100
MAX_CONSECUTIVE_EMPTY_ROWS = 500

# 표준 필드명 -> 시·군청/카드사 엑셀에서 흔히 쓰이는 컬럼 헤더 별칭
COLUMN_ALIASES: dict[str, tuple[str, ...]] = {
    "name": (
        "상호명",
        "상호",
        "가맹점명",
        "가맹점",
        "업체명",
        "업소명",
        "매장명",
        "점포명",
        "사업장명",
        "시설명",
        "이용처",
        "사용처",
        "name",
        "store_name",
    ),
    "address": (
        "소재지",
        "주소",
        "도로명주소",
        "소재지도로명주소",
        "사업장소재지",
        "가맹점주소",
        "지번주소",
        "소재지지번주소",
        "상세주소",
        "매장주소",
        "위치",
        "address",
        "addr",
    ),
    "address_detail": (
        "상세주소",
        "세부주소",
        "나머지주소",
        "주소상세",
        "address2",
        "detail_address",
    ),
    "sigungu": (
        "시군",
        "시군구",
        "시군명",
        "시군구명",
        "지역",
        "지역명",
        "관할시군",
        "자치단체",
        "지자체",
        "sigungu",
        "region",
    ),
    "raw_category": (
        "업종",
        "업종명",
        "가맹점업종",
        "대표업종",
        "세부업종",
        "업태",
        "분야",
        "분류",
        "구분",
        "카테고리",
        "category",
        "raw_category",
    ),
    "phone": (
        "전화번호",
        "연락처",
        "전화",
        "대표번호",
        "대표전화",
        "가맹점전화번호",
        "tel",
        "phone",
    ),
    "business_no": (
        "사업자등록번호",
        "사업자번호",
        "사업자",
        "등록번호",
        "bizno",
        "business_no",
    ),
}

_HEADER_NORM_RE = re.compile(r"[\s_\-()\[\]./·]+")
_CSV_ENCODINGS: tuple[str, ...] = ("utf-8-sig", "utf-8", "cp949", "euc-kr")


def _normalize_header_token(text: str) -> str:
    return _HEADER_NORM_RE.sub("", clean_text(text)).lower()


_NORMALIZED_ALIAS_LOOKUP: dict[str, str] = {}
for _field_name, _aliases in COLUMN_ALIASES.items():
    if _field_name == "address_detail":
        continue
    for _alias in _aliases:
        _NORMALIZED_ALIAS_LOOKUP[_normalize_header_token(_alias)] = _field_name


@dataclass(frozen=True)
class ParsedSheetInfo:
    """파싱된 시트/파일의 헤더·매핑·원본 행 결과."""

    sheet_names: tuple[str, ...]
    selected_sheet: str
    header_row_index: int  # 0-based index
    headers: tuple[str, ...]
    column_mapping: dict[str, Optional[int]]  # field -> column index (0-based)
    rows: list[RawImportRow] = field(default_factory=list)
    total_data_rows: int = 0
    empty_name_rows: int = 0
    sample_raw_rows: list[list[str]] = field(default_factory=list)


def _cell_to_str(value: object) -> str:
    if value is None:
        return ""
    if isinstance(value, float):
        if value.is_integer():
            return str(int(value))
        return str(value).strip()
    return clean_text(str(value))


def _read_csv_matrix(raw_bytes: bytes) -> list[list[str]]:
    decoded: Optional[str] = None
    for enc in _CSV_ENCODINGS:
        try:
            decoded = raw_bytes.decode(enc)
            break
        except UnicodeDecodeError:
            continue
    if decoded is None:
        decoded = raw_bytes.decode("utf-8", errors="replace")

    sample = decoded[:4096]
    delimiter = ","
    try:
        dialect = csv.Sniffer().sniff(sample, delimiters=",\t;|")
        delimiter = dialect.delimiter
    except csv.Error:
        if sample.count("\t") > sample.count(","):
            delimiter = "\t"

    reader = csv.reader(io.StringIO(decoded), delimiter=delimiter)
    matrix: list[list[str]] = []
    empty_streak = 0
    try:
        for row in reader:
            cleaned = [_cell_to_str(cell) for cell in row[:MAX_IMPORT_COLS]]
            if any(cleaned):
                empty_streak = 0
                matrix.append(cleaned)
                if len(matrix) > MAX_IMPORT_ROWS:
                    raise ValueError(
                        f"CSV 데이터 행 수가 허용 상한({MAX_IMPORT_ROWS:,}행)을 초과했습니다."
                    )
            else:
                empty_streak += 1
                if matrix and empty_streak >= MAX_CONSECUTIVE_EMPTY_ROWS:
                    break
    except csv.Error as exc:
        raise ValueError(f"CSV 파일 형식을 해석할 수 없습니다: {exc}") from exc
    return matrix


def _read_xlsx_sheets(
    raw_bytes: bytes,
    sheet_name: Optional[str] = None,
) -> tuple[tuple[str, ...], str, list[list[str]]]:
    import openpyxl
    from openpyxl.utils.exceptions import InvalidFileException

    try:
        wb = openpyxl.load_workbook(io.BytesIO(raw_bytes), read_only=True, data_only=True)
    except (zipfile.BadZipFile, InvalidFileException, KeyError, OSError, EOFError) as exc:
        raise ValueError(
            "엑셀(.xlsx) 파일이 손상되었거나 암호화되었거나 실제 형식이 확장자와 다릅니다. "
            "엑셀에서 .xlsx 형식으로 다시 저장 후 업로드해 주세요."
        ) from exc
    try:
        names = tuple(wb.sheetnames)
        if not names:
            raise ValueError("엑셀 파일에 시트가 없습니다.")
        target = sheet_name if (sheet_name and sheet_name in names) else names[0]
        ws = wb[target]
        matrix: list[list[str]] = []
        empty_streak = 0
        for row in ws.iter_rows(max_col=MAX_IMPORT_COLS, values_only=True):
            cleaned = [_cell_to_str(cell) for cell in row]
            if any(cleaned):
                empty_streak = 0
                matrix.append(cleaned)
                if len(matrix) > MAX_IMPORT_ROWS:
                    raise ValueError(
                        f"엑셀 데이터 행 수가 허용 상한({MAX_IMPORT_ROWS:,}행)을 초과했습니다."
                    )
            else:
                empty_streak += 1
                if matrix and empty_streak >= MAX_CONSECUTIVE_EMPTY_ROWS:
                    break
        return names, target, matrix
    except ValueError:
        raise
    except Exception as exc:
        raise ValueError(f"엑셀(.xlsx) 시트를 읽는 중 오류가 발생했습니다: {exc}") from exc
    finally:
        wb.close()


def _read_xls_sheets(
    raw_bytes: bytes,
    sheet_name: Optional[str] = None,
) -> tuple[tuple[str, ...], str, list[list[str]]]:
    import xlrd

    try:
        wb = xlrd.open_workbook(file_contents=raw_bytes)
    except (xlrd.biffh.XLRDError, OSError, EOFError, ValueError) as exc:
        raise ValueError(
            "구버전 엑셀(.xls) 파일이 손상되었거나 실제 형식이 확장자와 다릅니다. "
            "엑셀에서 .xlsx 형식으로 변환 후 업로드해 주세요."
        ) from exc
    names = tuple(wb.sheet_names())
    if not names:
        raise ValueError("엑셀(.xls) 파일에 시트가 없습니다.")
    target = sheet_name if (sheet_name and sheet_name in names) else names[0]
    ws = wb.sheet_by_name(target)
    max_cols = min(ws.ncols, MAX_IMPORT_COLS)
    matrix: list[list[str]] = []
    empty_streak = 0
    for r in range(ws.nrows):
        cleaned = [_cell_to_str(ws.cell_value(r, c)) for c in range(max_cols)]
        if any(cleaned):
            empty_streak = 0
            matrix.append(cleaned)
            if len(matrix) > MAX_IMPORT_ROWS:
                raise ValueError(
                    f"엑셀(.xls) 데이터 행 수가 허용 상한({MAX_IMPORT_ROWS:,}행)을 초과했습니다."
                )
        else:
            empty_streak += 1
            if matrix and empty_streak >= MAX_CONSECUTIVE_EMPTY_ROWS:
                break
    return names, target, matrix


def detect_header_row_and_mapping(
    matrix: list[list[str]],
    *,
    header_row_override: Optional[int] = None,
) -> tuple[int, tuple[str, ...], dict[str, Optional[int]]]:
    """상위 15행 중 컬럼 별칭 매칭 점수가 가장 높은 헤더 행과 컬럼 매핑을 자동 탐지한다."""
    if not matrix:
        return 0, (), {
            "name": None,
            "address": None,
            "address_detail": None,
            "sigungu": None,
            "raw_category": None,
            "phone": None,
            "business_no": None,
        }

    scan_limit = min(len(matrix), 15)

    def _infer_mapping(header_cells: list[str]) -> tuple[int, dict[str, Optional[int]]]:
        mapping: dict[str, Optional[int]] = {
            "name": None,
            "address": None,
            "address_detail": None,
            "sigungu": None,
            "raw_category": None,
            "phone": None,
            "business_no": None,
        }
        score = 0
        detail_aliases = {_normalize_header_token(a) for a in COLUMN_ALIASES["address_detail"]}

        for idx, raw_cell in enumerate(header_cells):
            token = _normalize_header_token(raw_cell)
            if not token:
                continue

            # 상세주소 별도 컬럼 처리 (기본 주소 컬럼이 이미 있거나 정확히 상세주소인 경우)
            if token in detail_aliases and mapping["address"] is not None and mapping["address_detail"] is None:
                mapping["address_detail"] = idx
                score += 1
                continue

            matched_field = _NORMALIZED_ALIAS_LOOKUP.get(token)
            if matched_field is None:
                # 부분 문자열 포함 보조 매칭 (예: '가맹점상호명', '소재지(도로명)')
                for field_name, aliases in COLUMN_ALIASES.items():
                    if field_name == "address_detail":
                        continue
                    if any(_normalize_header_token(a) in token for a in aliases if len(_normalize_header_token(a)) >= 2):
                        matched_field = field_name
                        break

            if matched_field is not None:
                # 도로명주소 컬럼이 지번주소보다 우선
                if matched_field == "address" and mapping["address"] is not None:
                    prev_token = _normalize_header_token(header_cells[mapping["address"]])
                    if "도로명" in token and "도로명" not in prev_token:
                        mapping["address"] = idx
                    elif token in detail_aliases and mapping["address_detail"] is None:
                        mapping["address_detail"] = idx
                    continue
                if mapping[matched_field] is None:
                    mapping[matched_field] = idx
                    # 핵심 필드(name, address)에 가중치 부여
                    score += 3 if matched_field in ("name", "address") else 2

        return score, mapping

    if header_row_override is not None and 0 <= header_row_override < len(matrix):
        chosen_idx = header_row_override
        _, chosen_mapping = _infer_mapping(matrix[chosen_idx])
    else:
        best_idx = 0
        best_score = -1
        best_mapping: dict[str, Optional[int]] = {}
        for idx in range(scan_limit):
            sc, mp = _infer_mapping(matrix[idx])
            if sc > best_score:
                best_score = sc
                best_idx = idx
                best_mapping = mp
        chosen_idx = best_idx
        chosen_mapping = best_mapping

    raw_headers = matrix[chosen_idx]
    headers = tuple(h if h else f"컬럼 {i + 1}" for i, h in enumerate(raw_headers))
    return chosen_idx, headers, chosen_mapping


def parse_spreadsheet_bytes(
    filename: str,
    raw_bytes: bytes,
    *,
    sheet_name: Optional[str] = None,
    header_row_override: Optional[int] = None,
    column_mapping_override: Optional[dict[str, Optional[int]]] = None,
) -> ParsedSheetInfo:
    """엑셀(.xlsx/.xls) 또는 CSV 바이트를 파싱해 RawImportRow 목록과 메타데이터를 반환한다."""
    ext = Path(filename or "").suffix.lower()
    if ext not in SUPPORTED_EXTENSIONS:
        raise ValueError(
            f"지원하지 않는 파일 형식입니다({ext or '확장자 없음'}). .xlsx, .xls, .csv 파일만 업로드할 수 있습니다."
        )
    if not raw_bytes:
        raise ValueError("업로드된 파일이 비어 있습니다.")

    if ext == ".csv":
        sheet_names = ("CSV",)
        selected_sheet = "CSV"
        matrix = _read_csv_matrix(raw_bytes)
    elif ext == ".xlsx":
        sheet_names, selected_sheet, matrix = _read_xlsx_sheets(raw_bytes, sheet_name)
    else:
        sheet_names, selected_sheet, matrix = _read_xls_sheets(raw_bytes, sheet_name)

    if not matrix:
        raise ValueError("시트에 데이터가 없습니다.")

    header_idx, headers, auto_mapping = detect_header_row_and_mapping(
        matrix, header_row_override=header_row_override
    )

    effective_mapping = dict(auto_mapping)
    if column_mapping_override is not None:
        if not isinstance(column_mapping_override, dict):
            raise ValueError("columnMapping은 객체 형식이어야 합니다.")
        for key in effective_mapping:
            if key in column_mapping_override:
                val = column_mapping_override[key]
                if val is None or val == "":
                    effective_mapping[key] = None
                elif isinstance(val, bool):
                    raise ValueError(f"유효하지 않은 컬럼 매핑 인덱스입니다 ({key}).")
                else:
                    try:
                        idx = int(val)
                    except (TypeError, ValueError) as exc:
                        raise ValueError(f"유효하지 않은 컬럼 매핑 인덱스입니다 ({key}).") from exc
                    effective_mapping[key] = idx if idx >= 0 else None

    def _get(row: list[str], col_idx: Optional[int]) -> str:
        if col_idx is None or col_idx < 0 or col_idx >= len(row):
            return ""
        return row[col_idx]

    data_rows = matrix[header_idx + 1 :]
    parsed_rows: list[RawImportRow] = []
    empty_name_rows = 0

    for offset, cells in enumerate(data_rows):
        if not any(cells):
            continue
        name = _get(cells, effective_mapping.get("name"))
        if not name:
            empty_name_rows += 1
            continue
        base_addr = _get(cells, effective_mapping.get("address"))
        detail_addr = _get(cells, effective_mapping.get("address_detail"))
        full_addr = f"{base_addr} {detail_addr}".strip() if detail_addr and detail_addr not in base_addr else base_addr

        parsed_rows.append(
            RawImportRow(
                row_index=header_idx + 2 + offset,  # 1-based Excel row number
                name=name,
                address=full_addr,
                sigungu=_get(cells, effective_mapping.get("sigungu")),
                raw_category=_get(cells, effective_mapping.get("raw_category")),
                phone=_get(cells, effective_mapping.get("phone")),
                business_no=_get(cells, effective_mapping.get("business_no")),
            )
        )

    sample_raw = data_rows[:10]
    return ParsedSheetInfo(
        sheet_names=sheet_names,
        selected_sheet=selected_sheet,
        header_row_index=header_idx,
        headers=headers,
        column_mapping=effective_mapping,
        rows=parsed_rows,
        total_data_rows=len(data_rows),
        empty_name_rows=empty_name_rows,
        sample_raw_rows=sample_raw,
    )
