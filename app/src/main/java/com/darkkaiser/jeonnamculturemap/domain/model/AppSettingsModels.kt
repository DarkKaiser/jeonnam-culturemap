package com.darkkaiser.jeonnamculturemap.domain.model

enum class AppThemeMode(
    val code: String,
    val label: String,
) {
    SYSTEM("SYSTEM", "시스템 설정"),
    LIGHT("LIGHT", "라이트 모드"),
    DARK("DARK", "다크 모드");

    companion object {
        fun fromCode(code: String?): AppThemeMode {
            if (code.isNullOrBlank()) return SYSTEM
            return entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: SYSTEM
        }
    }
}

enum class ExternalMapPreference(
    val code: String,
    val label: String,
) {
    BOTH("BOTH", "매번 선택"),
    KAKAO("KAKAO", "카카오맵"),
    NAVER("NAVER", "네이버 지도");

    companion object {
        fun fromCode(code: String?): ExternalMapPreference {
            if (code.isNullOrBlank()) return BOTH
            return entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: BOTH
        }
    }
}

enum class TravelMode(
    val code: String,
    val label: String,
    val naverPath: String,
    val kakaoBy: String,
) {
    CAR("CAR", "자동차", "car", "CAR"),
    PUBLIC_TRANSIT("PUBLIC_TRANSIT", "대중교통", "public", "PUBLICTRANSIT"),
    WALK("WALK", "도보", "walk", "FOOT");

    companion object {
        fun fromCode(code: String?): TravelMode {
            if (code.isNullOrBlank()) return CAR
            return entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) } ?: CAR
        }
    }
}

enum class BookmarkSortOption(val label: String) {
    RECENT("최근 저장순"),
    DISTANCE("가까운 순"),
    NAME("이름 순");

    fun next(): BookmarkSortOption = when (this) {
        RECENT -> DISTANCE
        DISTANCE -> NAME
        NAME -> RECENT
    }
}
