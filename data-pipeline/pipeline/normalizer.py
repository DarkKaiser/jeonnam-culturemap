"""전라남도 주소 정규화, 사업자번호 정규화, 안정 해시 ID 생성 및 매장 레코드 모델."""

from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass
from typing import Optional

from pipeline.categories import (
    CARD_GWANGJU_BANK,
    CARD_NH_CARD,
    JEONNAM_22_SIGUNGU,
    JEONNAM_SIGUNGU_ALIAS,
    resolve_category_code,
)

OFFICIAL_METRO_PREFIX = "전라남도"

_PREFIX_PATTERN = re.compile(
    r"^(?:"
    r"전[남감]\s*광주\s*통합\s*특별시|"
    r"전[남감]\s*광주\s*특별\s*통합시|"
    r"전[남감]\s*광주\s*특별시|"
    r"전[남감]\s*광주\s*통합시|"
    r"광주\s*전남\s*통합\s*특별시|"
    r"광주\s*통합\s*특별시|"
    r"광주\s*통합|"
    r"전라남도|"
    r"잔라남도|"
    r"전남(?=\s*(?:목포|여수|순천|나주|광양|담양|곡성|구례|고흥|보성|화순|장흥|강진|해남|영암|무안|함평|영광|장성|완도|진도|신안))|"
    r"전남(?=\s+)|"
    r"광주시(?=\s*(?:목포|여수|순천|나주|광양|담양|곡성|구례|고흥|보성|화순|장흥|강진|해남|영암|무안|함평|영광|장성|완도|진도|신안))|"
    r"광주(?=\s+(?:목포|여수|순천|나주|광양|담양|곡성|구례|고흥|보성|화순|장흥|강진|해남|영암|무안|함평|영광|장성|완도|진도|신안))"
    r")(?:\s+|(?=[가-힣]))"
)

_WHITESPACE_RE = re.compile(r"\s+")
_SIGUNGU_SHORT_TO_FULL = {s[:-1]: s for s in JEONNAM_22_SIGUNGU}
_NON_REGION_BUILDING_PREFIX_RE = re.compile(
    r"^(?:아파트|상가|빌딩|주택|맨션|타운|빌라|프라자|타워|센터|오피스텔|스퀘어|파크|팰리스|몰|마트|식당|학원|서점|문구|상회|병원|약국|교회|성당|호텔|모텔|펜션|리조트|주차장|공원|광장|백화점|아울렛)(?:$|[\s\d가-힣])"
)
_ADMIN_OR_ROAD_TOKEN_RE = re.compile(r"^[가-힣0-9·]+(?:읍|면|동|리|가|대로|로|길)$")
_GWANGJU_5GU_PREFIX_RE = re.compile(r"^(?:동|서|남|북|광산)구(?:\s+|(?=[가-힣]))")
_SIGUNGU_DOT_EUP_RE = re.compile(r"^([가-힣]{2,3})(?:군|시)\s*[.,]\s*읍(?=\s|$)")
_OLD_LOT_UI_RE = re.compile(r"(\d+)\s*의\s*(\d+)")
_POSTAL_PREFIX_RE = re.compile(r"^\s*[\[(]?\d{5}[\])]?\s*")
_OUTSIDE_METRO_PREFIX_RE = re.compile(
    r"^(?:"
    r"서울특별시|서울시|서울(?=\s+[가-힣]+구)|"
    r"부산광역시|부산시|부산(?=\s+[가-힣]+(?:구|군))|"
    r"대구광역시|대구시|대구(?=\s+[가-힣]+(?:구|군))|"
    r"인천광역시|인천시|인천(?=\s+[가-힣]+(?:구|군))|"
    r"광주광역시|광주시(?=\s+(?:동|서|남|북|광산)구)|광주(?=\s+(?:동|서|남|북|광산)구)|"
    r"대전광역시|대전시|대전(?=\s+[가-힣]+구)|"
    r"울산광역시|울산시|울산(?=\s+[가-힣]+(?:구|군))|"
    r"세종특별자치시|세종시|세종(?=\s+[가-힣]+(?:읍|면|동|로|길))|"
    r"경기도|경기(?=\s+[가-힣]+(?:시|군))|"
    r"강원특별자치도|강원도|강원(?=\s+[가-힣]+(?:시|군))|"
    r"충청북도|충북(?=\s+[가-힣]+(?:시|군))|"
    r"충청남도|충남(?=\s+[가-힣]+(?:시|군))|"
    r"전북특별자치도|전라북도|전북(?=\s+[가-힣]+(?:시|군))|"
    r"경상북도|경북(?=\s+[가-힣]+(?:시|군))|"
    r"경상남도|경남(?=\s+[가-힣]+(?:시|군))|"
    r"제주특별자치도|제주도|제주(?=\s+(?:제주시|서귀포시))"
    r")(?:\s+|(?=[가-힣]))"
)
_NAME_CLEAN_RE = re.compile(r"[^0-9A-Za-z가-힣]+")
_ADDR_CORE_ROAD_RE = re.compile(
    r"([가-힣0-9·]+(?:대로|로|길)\s*\d+(?:-\d+)?)"
)
_ADDR_CORE_LOT_RE = re.compile(
    r"([가-힣0-9]+(?:동|리|가)\s*(?:산\s*)?\d+(?:-\d+)?)"
)
_PHONE_DIGITS_RE = re.compile(r"[^0-9]")


@dataclass
class RawImportRow:
    """엑셀/CSV 한 행에서 추출한 원본 매장 데이터."""

    row_index: int
    name: str
    address: str
    sigungu: str = ""
    raw_category: str = ""
    category_hint: str = ""
    phone: str = ""
    business_no: str = ""


@dataclass
class NormalizedStore:
    """정규화된 전남청년 문화복지카드 사용처 레코드."""

    id: str
    name: str
    category: str
    raw_category: str
    sigungu: str
    address: str
    phone: Optional[str] = None
    business_no: Optional[str] = None
    support_gwangju: bool = False
    support_nh: bool = False
    latitude: Optional[float] = None
    longitude: Optional[float] = None
    is_outside_jeonnam: bool = False

    @property
    def card_types(self) -> list[str]:
        types: list[str] = []
        if self.support_gwangju:
            types.append(CARD_GWANGJU_BANK)
        if self.support_nh:
            types.append(CARD_NH_CARD)
        return types

    def to_bundle_dict(self) -> dict:
        """안드로이드 앱 배포 번들(stores.json.gz)용 직렬화 딕셔너리 (사업자번호 비노출)."""
        return {
            "id": self.id,
            "name": self.name,
            "category": self.category,
            "rawCategory": self.raw_category,
            "sigungu": self.sigungu,
            "address": self.address,
            "phone": self.phone,
            "cardTypes": self.card_types,
            "latitude": self.latitude,
            "longitude": self.longitude,
        }

    @classmethod
    def from_bundle_dict(cls, data: dict) -> "NormalizedStore":
        raw_cards = data.get("cardTypes") or []
        card_set = {str(c).strip().upper() for c in raw_cards}
        return cls(
            id=str(data["id"]),
            name=str(data["name"]),
            category=str(data["category"]),
            raw_category=str(data.get("rawCategory", "")),
            sigungu=str(data["sigungu"]),
            address=str(data["address"]),
            phone=data.get("phone"),
            support_gwangju=CARD_GWANGJU_BANK in card_set,
            support_nh=CARD_NH_CARD in card_set,
            latitude=data.get("latitude"),
            longitude=data.get("longitude"),
        )


def clean_text(value: Optional[str]) -> str:
    if value is None:
        return ""
    return _WHITESPACE_RE.sub(" ", str(value)).strip()


def normalize_business_no(raw: Optional[str]) -> Optional[str]:
    """마스킹('*') 없는 유효한 10자리 사업자등록번호만 '000-00-00000' 형식으로 정규화한다."""
    text = clean_text(raw)
    if not text or "*" in text:
        return None
    digits = re.sub(r"[^0-9]", "", text)
    if len(digits) != 10:
        return None
    if digits == "0000000000":
        return None
    return f"{digits[:3]}-{digits[3:5]}-{digits[5:]}"


def normalize_phone(raw: Optional[str]) -> Optional[str]:
    text = clean_text(raw)
    if not text:
        return None
    if text in ("-", "--", "없음", "미등록", "N/A", "null", "None"):
        return None
    digits = _PHONE_DIGITS_RE.sub("", text)
    if len(digits) < 7 or len(digits) > 12:
        return text if any(ch.isdigit() for ch in text) else None
    if digits.startswith("02"):
        if len(digits) == 9:
            return f"02-{digits[2:5]}-{digits[5:]}"
        if len(digits) == 10:
            return f"02-{digits[2:6]}-{digits[6:]}"
    elif len(digits) == 8 and digits[:2] in ("15", "16", "18"):
        return f"{digits[:4]}-{digits[4:]}"
    elif len(digits) == 10:
        return f"{digits[:3]}-{digits[3:6]}-{digits[6:]}"
    elif len(digits) == 11:
        return f"{digits[:3]}-{digits[3:7]}-{digits[7:]}"
    return text


def _strip_metro_prefixes(text: str) -> str:
    body = text
    for _ in range(2):
        stripped = _PREFIX_PATTERN.sub("", body).strip()
        if stripped == body:
            break
        body = stripped
    return body


def is_outside_metro_address(addr: str) -> bool:
    if not addr:
        return False
    if _OUTSIDE_METRO_PREFIX_RE.match(addr):
        return True
    body = _strip_metro_prefixes(addr)
    if body != addr and (
        _OUTSIDE_METRO_PREFIX_RE.match(body) or _GWANGJU_5GU_PREFIX_RE.match(body)
    ):
        return True
    return False


def _detect_leading_sigungu(
    body: str,
    *,
    hint_sigungu: Optional[str] = None,
) -> tuple[Optional[str], str]:
    if not body:
        return None, body

    dot_eup_match = _SIGUNGU_DOT_EUP_RE.match(body)
    if dot_eup_match:
        short_name = dot_eup_match.group(1)
        if short_name in _SIGUNGU_SHORT_TO_FULL:
            return (
                _SIGUNGU_SHORT_TO_FULL[short_name],
                f"{short_name}읍{body[dot_eup_match.end():]}".strip(),
            )

    for full_name in JEONNAM_22_SIGUNGU:
        if body.startswith(full_name):
            rest = body[len(full_name) :]
            if not rest or rest[0].isspace():
                return full_name, rest.strip()
            if re.match(r"^[가-힣0-9]", rest) and not re.match(
                r"^(?:청(?:\s|로|길|앞|별관|광장|서|사|\d|$)|외(?:버스|터미널|곽|국|부)|민(?:로|길|회관|광장|공원|문화|운동장|체육|복지)|립|장(?:\s|로|길))",
                rest,
            ):
                return full_name, rest.strip()

    parts = body.split(" ", 1)
    first_token = parts[0]
    if first_token in _SIGUNGU_SHORT_TO_FULL and len(parts) == 2:
        rest = parts[1].strip()
        if rest and not _NON_REGION_BUILDING_PREFIX_RE.match(rest):
            candidate = _SIGUNGU_SHORT_TO_FULL[first_token]
            rest_first = rest.split(" ", 1)[0]
            if hint_sigungu == candidate or _ADMIN_OR_ROAD_TOKEN_RE.match(rest_first):
                return candidate, rest

    return None, body


def normalize_sigungu(raw_sigungu: Optional[str], address: str = "") -> str:
    """원본 시·군명과 주소에서 표준 전남 22개 시·군명(또는 '전남 외')을 판별한다."""
    addr_clean = clean_text(_POSTAL_PREFIX_RE.sub("", address or ""))
    if is_outside_metro_address(addr_clean):
        return "전남 외"

    cleaned_raw = clean_text(raw_sigungu)
    hint: Optional[str] = None
    if cleaned_raw:
        # '전라남도 순천시', '전남 순천' 형태 처리
        stripped_raw = _strip_metro_prefixes(cleaned_raw)
        if stripped_raw in JEONNAM_SIGUNGU_ALIAS:
            hint = JEONNAM_SIGUNGU_ALIAS[stripped_raw]
        elif cleaned_raw in JEONNAM_SIGUNGU_ALIAS:
            hint = JEONNAM_SIGUNGU_ALIAS[cleaned_raw]
        else:
            for full_name in JEONNAM_22_SIGUNGU:
                if full_name in cleaned_raw:
                    hint = full_name
                    break

    body = _strip_metro_prefixes(addr_clean)
    detected, _ = _detect_leading_sigungu(body, hint_sigungu=hint)
    if detected:
        return detected
    if hint:
        return hint
    return "전남 외"


def normalize_address(raw_address: Optional[str], sigungu: str) -> tuple[str, bool]:
    """주소를 표준화하고 (정규화 주소, 전남 관외 여부)를 반환한다."""
    cleaned = clean_text(_POSTAL_PREFIX_RE.sub("", raw_address or ""))
    if not cleaned:
        return "", (sigungu == "전남 외")

    # 구 지번 '1050의 1' -> '1050-1'
    cleaned = _OLD_LOT_UI_RE.sub(r"\1-\2", cleaned)

    if is_outside_metro_address(cleaned):
        return cleaned, True

    body = _strip_metro_prefixes(cleaned)
    detected, rest = _detect_leading_sigungu(
        body, hint_sigungu=sigungu if sigungu in JEONNAM_22_SIGUNGU else None
    )
    effective_sigungu = detected or (sigungu if sigungu in JEONNAM_22_SIGUNGU else None)

    if effective_sigungu:
        if detected:
            normalized = (
                f"{OFFICIAL_METRO_PREFIX} {effective_sigungu} {rest}".strip()
                if rest
                else f"{OFFICIAL_METRO_PREFIX} {effective_sigungu}"
            )
        else:
            normalized = (
                f"{OFFICIAL_METRO_PREFIX} {effective_sigungu} {body}".strip()
                if body
                else f"{OFFICIAL_METRO_PREFIX} {effective_sigungu}"
            )
        return _WHITESPACE_RE.sub(" ", normalized).strip(), False

    return cleaned, True


def _extract_address_fingerprint(address: str) -> str:
    """상세 층·호수 차이로 동일 매장이 중복 생성되지 않도록 핵심 도로명/지번 지문을 추출한다."""
    cleaned = clean_text(address)
    if not cleaned:
        return ""
    m_road = _ADDR_CORE_ROAD_RE.search(cleaned)
    if m_road:
        return _NAME_CLEAN_RE.sub("", m_road.group(1)).lower()
    m_lot = _ADDR_CORE_LOT_RE.search(cleaned)
    if m_lot:
        return _NAME_CLEAN_RE.sub("", m_lot.group(1)).lower()
    return _NAME_CLEAN_RE.sub("", cleaned).lower()[:48]


def generate_stable_store_id(sigungu: str, name: str, address: str) -> str:
    """정규화된 시·군 + 상호명 + 핵심 주소 기반의 12자리 안정 해시 ID를 생성한다."""
    norm_sg = clean_text(sigungu)
    norm_name = _NAME_CLEAN_RE.sub("", clean_text(name)).lower()
    addr_fp = _extract_address_fingerprint(address)
    key = f"{norm_sg}|{norm_name}|{addr_fp}"
    return hashlib.sha1(key.encode("utf-8")).hexdigest()[:12]


def normalize_import_row(
    row: RawImportRow,
    *,
    support_gwangju: bool = False,
    support_nh: bool = False,
    default_sigungu: str = "",
) -> Optional[NormalizedStore]:
    """엑셀/CSV 원본 행을 정규화된 NormalizedStore로 변환한다. 상호명이 비어 있으면 None 반환."""
    name = clean_text(row.name)
    if not name:
        return None

    sigungu = normalize_sigungu(row.sigungu or default_sigungu, row.address)
    address, is_outside = normalize_address(row.address, sigungu)
    if is_outside:
        sigungu = "전남 외"

    raw_category = clean_text(row.raw_category)
    category = resolve_category_code(
        category_hint=row.category_hint,
        raw_category=raw_category,
        store_name=name,
    )
    phone = normalize_phone(row.phone)
    business_no = normalize_business_no(row.business_no)
    store_id = generate_stable_store_id(sigungu, name, address)

    return NormalizedStore(
        id=store_id,
        name=name,
        category=category,
        raw_category=raw_category,
        sigungu=sigungu,
        address=address,
        phone=phone,
        business_no=business_no,
        support_gwangju=support_gwangju,
        support_nh=support_nh,
        is_outside_jeonnam=is_outside,
    )
