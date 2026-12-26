package com.darkkaiser.jeonnamculturemap.domain.model

import kotlinx.serialization.Serializable

/**
 * 전남청년 문화복지카드 특화 8개 대표 업종 카테고리.
 */
enum class StoreCategory(
    val code: String,
    val displayName: String,
    val shortLabel: String,
    val colorArgb: Long,
    val darkColorArgb: Long,
) {
    CULTURE_ARTS(
        code = "CULTURE_ARTS",
        displayName = "문화·공연",
        shortLabel = "문화·공연",
        colorArgb = 0xFF7E22CE,
        darkColorArgb = 0xFFD8B4FE,
    ),
    BOOK_STATIONERY(
        code = "BOOK_STATIONERY",
        displayName = "도서·문구",
        shortLabel = "도서·문구",
        colorArgb = 0xFF1D4ED8,
        darkColorArgb = 0xFF93C5FD,
    ),
    ACADEMY_EDU(
        code = "ACADEMY_EDU",
        displayName = "학원·자기계발",
        shortLabel = "자기계발",
        colorArgb = 0xFF4338CA,
        darkColorArgb = 0xFFA5B4FC,
    ),
    SPORTS_FITNESS(
        code = "SPORTS_FITNESS",
        displayName = "체육·피트니스",
        shortLabel = "체육·헬스",
        colorArgb = 0xFF0F766E,
        darkColorArgb = 0xFF5EEAD4,
    ),
    HOBBY_GOODS(
        code = "HOBBY_GOODS",
        displayName = "스포츠·취미용품",
        shortLabel = "취미용품",
        colorArgb = 0xFF0369A1,
        darkColorArgb = 0xFF7DD3FC,
    ),
    ACCOMMODATION(
        code = "ACCOMMODATION",
        displayName = "숙박",
        shortLabel = "숙박",
        colorArgb = 0xFFB45309,
        darkColorArgb = 0xFFFCD34D,
    ),
    TOUR_LEISURE(
        code = "TOUR_LEISURE",
        displayName = "관광·레저",
        shortLabel = "관광·레저",
        colorArgb = 0xFF047857,
        darkColorArgb = 0xFF6EE7B7,
    ),
    OTHER(
        code = "OTHER",
        displayName = "기타",
        shortLabel = "기타",
        colorArgb = 0xFF475569,
        darkColorArgb = 0xFFCBD5E1,
    );

    companion object {
        val mainCategories: List<StoreCategory> = entries.filter { it != OTHER }

        fun fromCode(code: String?): StoreCategory {
            if (code.isNullOrBlank()) return OTHER
            return entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: OTHER
        }
    }
}

/**
 * 발급 카드사 필터 (전남 시 지역: 광주은행 / 군 지역: 농협카드).
 */
enum class CardIssuerFilter(
    val code: String,
    val label: String,
    val shortLabel: String,
) {
    ALL("ALL", "전체 카드", "전체"),
    GWANGJU_BANK("GWANGJU_BANK", "광주은행 (시 지역)", "광주은행"),
    NH_CARD("NH_CARD", "농협카드 (군 지역)", "농협카드");

    companion object {
        fun fromCode(code: String?): CardIssuerFilter {
            if (code.isNullOrBlank()) return ALL
            return entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: ALL
        }
    }
}

@Serializable
data class PolicyInfo(
    val programYear: Int = 2026,
    val annualAmountText: String = "연간 25만 원",
    val deadlineDate: String = "2026-12-31",
    val applicationPeriodText: String = "시·군별 상반기/하반기 공고 기간 확인",
    val noticeBanner: String = "",
    val gov24Url: String = DEFAULT_GOV24_URL,
    val gwangjuBankUrl: String = DEFAULT_GWANGJU_BANK_URL,
    val gwangjuBankPhone: String = DEFAULT_GWANGJU_BANK_PHONE,
    val nhCardUrl: String = DEFAULT_NH_CARD_URL,
    val nhCardPhone: String = DEFAULT_NH_CARD_PHONE,
) {
    companion object {
        const val DEFAULT_GOV24_URL = "https://www.gov.kr/portal/rcvfvrSvc/dtlEx/646000000202"
        const val DEFAULT_GWANGJU_BANK_URL = "https://www.kjbank.com"
        const val DEFAULT_GWANGJU_BANK_PHONE = "1588-3388"
        const val DEFAULT_NH_CARD_URL = "https://card.nonghyup.com"
        const val DEFAULT_NH_CARD_PHONE = "1644-4000"
    }
}

data class Store(
    val id: String,
    val name: String,
    val category: StoreCategory,
    val rawCategory: String,
    val sigungu: String,
    val address: String,
    val phone: String?,
    val supportGwangju: Boolean,
    val supportNh: Boolean,
    val latitude: Double?,
    val longitude: Double?,
    val isBookmarked: Boolean = false,
    val distanceMeters: Double? = null,
) {
    val hasLocation: Boolean
        get() = latitude != null && longitude != null

    val cardBadgeLabel: String
        get() = when {
            supportGwangju && supportNh -> "광주·농협 공통"
            supportGwangju -> "광주은행"
            supportNh -> "농협카드"
            else -> "확인 필요"
        }
}

data class SigunguAggregate(
    val sigungu: String,
    val count: Int,
    val centerLat: Double,
    val centerLng: Double,
)

data class GeoBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
) {
    companion object {
        val JEONNAM_DEFAULT = GeoBounds(
            minLat = 33.8,
            maxLat = 35.6,
            minLng = 125.0,
            maxLng = 128.0,
        )
    }
}

enum class SortOption(val label: String) {
    DISTANCE("가까운 순"),
    NAME("이름 순"),
}

enum class MapDisplayMode(val badgeLabel: String) {
    SIGUNGU_BADGE("시·군별 보기"),
    CLUSTER("클러스터 보기"),
    INDIVIDUAL_PIN("상세 핀 보기"),
}

enum class MapVisualStyle(
    val code: String,
    val label: String,
) {
    NORMAL("NORMAL", "지도뷰"),
    SKYVIEW("SKYVIEW", "스카이뷰");

    companion object {
        fun fromCode(code: String?): MapVisualStyle {
            if (code.isNullOrBlank()) return NORMAL
            return entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: NORMAL
        }
    }
}

data class SameLocationGroup(
    val key: String,
    val latitude: Double,
    val longitude: Double,
    val stores: List<Store>,
) {
    val isMultiStore: Boolean
        get() = stores.size > 1

    val primaryStore: Store
        get() = stores.first()
}

data class DatasetStats(
    val totalCount: Int = 0,
    val geocodedCount: Int = 0,
    val ungeocodedCount: Int = 0,
)

data class LatLngPoint(
    val latitude: Double,
    val longitude: Double,
)
