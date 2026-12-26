"""카테고리 분류 및 주소·사업자번호 정규화 단위 테스트."""

from pipeline.categories import (
    CARD_GWANGJU_BANK,
    CARD_NH_CARD,
    default_card_issuer_for_sigungu,
    resolve_category_code,
)
from pipeline.normalizer import (
    RawImportRow,
    generate_stable_store_id,
    normalize_address,
    normalize_business_no,
    normalize_import_row,
    normalize_phone,
    normalize_sigungu,
)


def test_resolve_8_categories_and_exceptions():
    assert resolve_category_code(raw_category="영화관") == "CULTURE_ARTS"
    assert resolve_category_code(raw_category="도서대여점") == "CULTURE_ARTS"
    assert resolve_category_code(raw_category="서점") == "BOOK_STATIONERY"
    assert resolve_category_code(raw_category="외국어학원") == "ACADEMY_EDU"
    assert resolve_category_code(raw_category="헬스클럽") == "SPORTS_FITNESS"
    assert resolve_category_code(raw_category="캠핑용품 판매") == "HOBBY_GOODS"
    assert resolve_category_code(raw_category="펜션/민박") == "ACCOMMODATION"
    assert resolve_category_code(raw_category="해상케이블카") == "TOUR_LEISURE"
    assert resolve_category_code(raw_category="알수없는업종", store_name="순천피아노학원") == "ACADEMY_EDU"
    assert resolve_category_code(raw_category="미분류", store_name="일반상점") == "OTHER"


def test_sigungu_card_issuer_defaults():
    assert default_card_issuer_for_sigungu("순천시") == CARD_GWANGJU_BANK
    assert default_card_issuer_for_sigungu("여수시") == CARD_GWANGJU_BANK
    assert default_card_issuer_for_sigungu("해남군") == CARD_NH_CARD
    assert default_card_issuer_for_sigungu("무안군") == CARD_NH_CARD


def test_normalize_address_and_outside_detection():
    sg = normalize_sigungu("순천", "전남 순천시 장명로 30")
    assert sg == "순천시"
    addr, outside = normalize_address("전남광주통합특별시 순천시 장명로 30", sg)
    assert addr == "전라남도 순천시 장명로 30"
    assert outside is False

    # 도로명에 시 이름이 포함된 경우 보호
    addr2, outside2 = normalize_address("광양시 광양시청로 10", "광양시")
    assert addr2 == "전라남도 광양시 광양시청로 10"
    assert outside2 is False

    # 관외(광주광역시) 판별
    assert normalize_sigungu("순천시", "광주광역시 서구 상무중앙로 10") == "전남 외"
    _, outside3 = normalize_address("광주광역시 북구 용봉로 77", "전남 외")
    assert outside3 is True

    # 시·군 미식별('전남 외') + 빈 주소는 관외로 일관되게 판별, 전남 시·군 명시 + 빈 주소는 관내 유지
    assert normalize_address("", "전남 외") == ("", True)
    assert normalize_address("", "순천시") == ("", False)
    row_unknown = normalize_import_row(
        RawImportRow(row_index=3, name="합계", address="", sigungu=""),
        support_gwangju=True,
    )
    assert row_unknown is not None
    assert row_unknown.sigungu == "전남 외"
    assert row_unknown.is_outside_jeonnam is True

    row_jn_empty = normalize_import_row(
        RawImportRow(row_index=4, name="순천 빈주소 매장", address="", sigungu="순천시"),
        support_gwangju=True,
    )
    assert row_jn_empty is not None
    assert row_jn_empty.sigungu == "순천시"
    assert row_jn_empty.is_outside_jeonnam is False


def test_business_no_phone_and_stable_id():
    assert normalize_business_no("416-81-12345") == "416-81-12345"
    assert normalize_business_no("4168112345") == "416-81-12345"
    assert normalize_business_no("416-81-*****") is None
    assert normalize_phone("0617441234") == "061-744-1234"
    assert normalize_phone("15441122") == "1544-1122"

    # 상세 층수 표기만 달라도 동일 매장으로 안정 ID 일치
    id1 = generate_stable_store_id("순천시", "순천 CGV", "전라남도 순천시 장명로 30 3층")
    id2 = generate_stable_store_id("순천시", "순천CGV", "전라남도 순천시 장명로 30")
    assert id1 == id2

    store = normalize_import_row(
        RawImportRow(
            row_index=2,
            name="순천 CGV",
            address="전남 순천시 장명로 30",
            sigungu="순천",
            raw_category="영화관",
            phone="15441122",
            business_no="4168112345",
        ),
        support_gwangju=True,
    )
    assert store is not None
    assert store.category == "CULTURE_ARTS"
    assert store.card_types == ["GWANGJU_BANK"]
