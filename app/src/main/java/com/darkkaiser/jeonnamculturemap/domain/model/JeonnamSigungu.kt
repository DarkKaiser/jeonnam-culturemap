package com.darkkaiser.jeonnamculturemap.domain.model

data class SigunguRegion(
    val name: String,
    val centerLat: Double?,
    val centerLng: Double?,
    val defaultIssuer: CardIssuerFilter,
    val defaultZoom: Double = 12.5,
)

object JeonnamSigungu {
    const val DEFAULT_LAT = 34.8161
    const val DEFAULT_LNG = 126.4629
    const val DEFAULT_ZOOM = 13.0

    val regions: List<SigunguRegion> = listOf(
        // 시 지역 (광주은행 체크카드 발급)
        SigunguRegion("목포시", 34.8118, 126.3922, CardIssuerFilter.GWANGJU_BANK, 13.0),
        SigunguRegion("여수시", 34.7604, 127.6622, CardIssuerFilter.GWANGJU_BANK, 12.5),
        SigunguRegion("순천시", 34.9506, 127.4872, CardIssuerFilter.GWANGJU_BANK, 12.5),
        SigunguRegion("나주시", 35.0158, 126.7108, CardIssuerFilter.GWANGJU_BANK, 12.5),
        SigunguRegion("광양시", 34.9407, 127.6959, CardIssuerFilter.GWANGJU_BANK, 12.5),
        // 군 지역 (NH농협카드 발급)
        SigunguRegion("담양군", 35.3211, 126.9882, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("곡성군", 35.2820, 127.2919, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("구례군", 35.2025, 127.4626, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("고흥군", 34.6047, 127.2755, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("보성군", 34.7714, 127.0802, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("화순군", 35.0645, 126.9866, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("장흥군", 34.6816, 126.9069, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("강진군", 34.6421, 126.7672, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("해남군", 34.5735, 126.5989, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("영암군", 34.8002, 126.6968, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("무안군", 34.9904, 126.4817, CardIssuerFilter.NH_CARD, 12.2),
        SigunguRegion("함평군", 35.0659, 126.5166, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("영광군", 35.2772, 126.5120, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("장성군", 35.3019, 126.7849, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("완도군", 34.3110, 126.7550, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("진도군", 34.4868, 126.2634, CardIssuerFilter.NH_CARD, 12.0),
        SigunguRegion("신안군", 34.8336, 126.3513, CardIssuerFilter.NH_CARD, 12.0),
    )

    private val byName: Map<String, SigunguRegion> = regions.associateBy { it.name }

    fun findByName(name: String): SigunguRegion? = byName[name]
}
