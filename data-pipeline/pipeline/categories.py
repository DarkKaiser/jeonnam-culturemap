"""전남청년 문화복지카드 8개 대표 업종 카테고리, 전남 22개 시·군 및 카드사 구분 정의."""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Optional

_ASCII_WORD_RE = re.compile(r"^[A-Za-z0-9]+$")

CARD_GWANGJU_BANK = "GWANGJU_BANK"
CARD_NH_CARD = "NH_CARD"
CARD_BOTH = "BOTH"

VALID_CARD_SCOPES: frozenset[str] = frozenset(
    {CARD_GWANGJU_BANK, CARD_NH_CARD, CARD_BOTH}
)

CARD_LABELS: dict[str, str] = {
    CARD_GWANGJU_BANK: "광주은행 (시 지역)",
    CARD_NH_CARD: "농협카드 (군 지역)",
    CARD_BOTH: "공통 (광주은행·농협카드)",
}


def _keyword_matches(keyword: str, text: str) -> bool:
    """순수 영문/숫자 약어는 단어 경계를 검사해 오분류를 방지한다."""
    if _ASCII_WORD_RE.match(keyword):
        return bool(
            re.search(
                rf"(?<![A-Za-z]){re.escape(keyword)}(?![A-Za-z])",
                text,
                flags=re.IGNORECASE,
            )
        )
    return keyword.lower() in text.lower()


@dataclass(frozen=True)
class CultureCategory:
    code: str
    display_name: str
    keywords: tuple[str, ...]


# 전남청년 문화복지카드 특화 8개 대표 카테고리
CULTURE_CATEGORIES: tuple[CultureCategory, ...] = (
    CultureCategory(
        code="CULTURE_ARTS",
        display_name="문화·공연",
        keywords=(
            "문화·공연",
            "문화공연",
            "영화관",
            "영화",
            "시네마",
            "CGV",
            "메가박스",
            "롯데시네마",
            "공연장",
            "공연",
            "극장",
            "연극",
            "뮤지컬",
            "오페라",
            "콘서트",
            "미술관",
            "박물관",
            "전시관",
            "전시장",
            "갤러리",
            "화랑",
            "사진관",
            "스튜디오",
            "포토",
            "인생네컷",
            "문화예술",
            "문화센터",
            "문화회관",
            "예술회관",
            "만화카페",
            "도서대여",
            "보드게임",
            "방탈출",
        ),
    ),
    CultureCategory(
        code="BOOK_STATIONERY",
        display_name="도서·문구",
        keywords=(
            "도서·문구",
            "도서문구",
            "서점",
            "도서",
            "책방",
            "북카페",
            "문구",
            "문방구",
            "화방",
            "음반",
            "레코드",
            "출판",
            "교재",
            "참고서",
            "완구",
        ),
    ),
    CultureCategory(
        code="ACADEMY_EDU",
        display_name="학원·자기계발",
        keywords=(
            "학원·자기계발",
            "자기계발",
            "학원",
            "어학원",
            "외국어",
            "영어",
            "일본어",
            "중국어",
            "컴퓨터",
            "코딩",
            "자격증",
            "운전학원",
            "자동차학원",
            "직업훈련",
            "기술학원",
            "요리학원",
            "제과제빵",
            "바리스타",
            "미용학원",
            "예체능",
            "피아노",
            "음악",
            "실용음악",
            "보컬",
            "미술",
            "무용",
            "발레",
            "댄스",
            "연기",
            "웅변",
            "스피치",
            "독서실",
            "스터디카페",
            "교습소",
            "공부방",
            "학습지",
            "진로",
            "상담센터",
            "아카데미",
        ),
    ),
    CultureCategory(
        code="SPORTS_FITNESS",
        display_name="체육·피트니스",
        keywords=(
            "체육·피트니스",
            "피트니스",
            "헬스",
            "휘트니스",
            "PT",
            "크로스핏",
            "수영장",
            "수영",
            "볼링",
            "요가",
            "필라테스",
            "골프연습",
            "스크린골프",
            "골프장",
            "파크골프",
            "체육관",
            "체육시설",
            "스포츠센터",
            "레포츠",
            "태권도",
            "합기도",
            "검도",
            "유도",
            "복싱",
            "권투",
            "주짓수",
            "킥복싱",
            "무술",
            "클라이밍",
            "암벽",
            "테니스",
            "배드민턴",
            "탁구",
            "스쿼시",
            "당구",
            "풋살",
            "축구",
            "농구",
            "야구연습",
            "스크린야구",
            "사격",
            "양궁",
            "스케이트",
            "롤러",
        ),
    ),
    CultureCategory(
        code="HOBBY_GOODS",
        display_name="스포츠·취미용품",
        keywords=(
            "스포츠·취미용품",
            "취미용품",
            "스포츠용품",
            "체육용품",
            "운동용품",
            "골프용품",
            "등산용품",
            "등산",
            "아웃도어",
            "레저용품",
            "캠핑용품",
            "자전거",
            "바이크",
            "낚시",
            "악기",
            "피아노판매",
            "기타",
            "음향기기",
            "공방",
            "도예",
            "목공",
            "가죽공예",
            "공예",
            "원예",
            "수공예",
            "취미",
            "화훼",
        ),
    ),
    CultureCategory(
        code="ACCOMMODATION",
        display_name="숙박",
        keywords=(
            "숙박",
            "호텔",
            "모텔",
            "리조트",
            "콘도",
            "펜션",
            "민박",
            "게스트하우스",
            "한옥스테이",
            "여관",
            "여인숙",
            "유스호스텔",
            "캠핑장",
            "글램핑",
            "카라반",
            "오토캠핑",
            "야영장",
            "휴양림",
            "스테이",
        ),
    ),
    CultureCategory(
        code="TOUR_LEISURE",
        display_name="관광·레저",
        keywords=(
            "관광·레저",
            "관광",
            "여행사",
            "여행",
            "테마파크",
            "놀이공원",
            "유원지",
            "워터파크",
            "온천",
            "스파",
            "케이블카",
            "모노레일",
            "짚라인",
            "루지",
            "카트",
            "유람선",
            "요트",
            "수상레저",
            "서핑",
            "카약",
            "수목원",
            "식물원",
            "동물원",
            "아쿠아리움",
            "수족관",
            "승마",
            "체험마을",
            "체험장",
            "체험",
            "관광농원",
            "관광지",
            "레저",
        ),
    ),
    CultureCategory(
        code="OTHER",
        display_name="기타",
        keywords=(),
    ),
)

OTHER_CATEGORY = CULTURE_CATEGORIES[-1]

CATEGORY_BY_CODE: dict[str, CultureCategory] = {
    c.code: c for c in CULTURE_CATEGORIES
}

CATEGORY_BY_DISPLAY_NAME: dict[str, CultureCategory] = {
    c.display_name.replace(" ", "").replace("·", ""): c for c in CULTURE_CATEGORIES
}
for _cat in CULTURE_CATEGORIES:
    CATEGORY_BY_DISPLAY_NAME[_cat.display_name.replace(" ", "")] = _cat

# 구체적 키워드가 일반 키워드에 가려지지 않도록 검사 우선순위 지정
_CATEGORY_PRIORITY_ORDER: tuple[str, ...] = (
    "ACCOMMODATION",
    "HOBBY_GOODS",
    "BOOK_STATIONERY",
    "CULTURE_ARTS",
    "SPORTS_FITNESS",
    "TOUR_LEISURE",
    "ACADEMY_EDU",
)

# 전남 22개 시·군 (시 5곳: 광주은행 / 군 17곳: 농협카드)
JEONNAM_CITY_SIGUNGU: tuple[str, ...] = (
    "목포시",
    "여수시",
    "순천시",
    "나주시",
    "광양시",
)

JEONNAM_COUNTY_SIGUNGU: tuple[str, ...] = (
    "담양군",
    "곡성군",
    "구례군",
    "고흥군",
    "보성군",
    "화순군",
    "장흥군",
    "강진군",
    "해남군",
    "영암군",
    "무안군",
    "함평군",
    "영광군",
    "장성군",
    "완도군",
    "진도군",
    "신안군",
)

JEONNAM_22_SIGUNGU: tuple[str, ...] = JEONNAM_CITY_SIGUNGU + JEONNAM_COUNTY_SIGUNGU

JEONNAM_SIGUNGU_ALIAS: dict[str, str] = {}
for _sg in JEONNAM_22_SIGUNGU:
    JEONNAM_SIGUNGU_ALIAS[_sg] = _sg
    JEONNAM_SIGUNGU_ALIAS[_sg[:-1]] = _sg
JEONNAM_SIGUNGU_ALIAS.update(
    {
        "전남 외": "전남 외",
        "전남외": "전남 외",
        "관외": "전남 외",
        "기타": "전남 외",
    }
)


def default_card_issuer_for_sigungu(sigungu: str) -> str:
    """시·군명에 따른 기본 발급 카드사(시=광주은행, 군=농협카드)를 반환한다."""
    if sigungu in JEONNAM_CITY_SIGUNGU:
        return CARD_GWANGJU_BANK
    if sigungu in JEONNAM_COUNTY_SIGUNGU:
        return CARD_NH_CARD
    return CARD_BOTH


def _match_category_keywords(text: str) -> Optional[str]:
    compact = text.replace(" ", "")
    # 복합 예외: '도서대여'는 서점이 아닌 문화·공연으로, '캠핑용품'은 숙박이 아닌 취미용품으로 분류
    if "도서대여" in compact:
        return "CULTURE_ARTS"
    if "캠핑용품" in compact:
        return "HOBBY_GOODS"
    if "문화센터" in compact:
        return "CULTURE_ARTS"
    for code in _CATEGORY_PRIORITY_ORDER:
        category = CATEGORY_BY_CODE[code]
        if any(_keyword_matches(kw, text) for kw in category.keywords):
            return category.code
    return None


def resolve_category_code(
    category_hint: Optional[str] = None,
    raw_category: Optional[str] = None,
    store_name: Optional[str] = None,
) -> str:
    """카테고리 코드/표시명 힌트 -> 원본 업종명 -> 상호명 순으로 8개 대표 카테고리 코드를 판별한다."""
    for candidate in (category_hint, raw_category):
        if not candidate:
            continue
        cleaned = candidate.strip()
        if not cleaned:
            continue
        upper = cleaned.upper()
        if upper in CATEGORY_BY_CODE:
            return upper
        compact = cleaned.replace(" ", "")
        if compact in CATEGORY_BY_DISPLAY_NAME:
            return CATEGORY_BY_DISPLAY_NAME[compact].code
        compact_no_dot = compact.replace("·", "")
        if compact_no_dot in CATEGORY_BY_DISPLAY_NAME:
            return CATEGORY_BY_DISPLAY_NAME[compact_no_dot].code
        matched = _match_category_keywords(cleaned)
        if matched is not None:
            return matched

    if store_name and store_name.strip():
        matched = _match_category_keywords(store_name.strip())
        if matched is not None:
            return matched

    return OTHER_CATEGORY.code
