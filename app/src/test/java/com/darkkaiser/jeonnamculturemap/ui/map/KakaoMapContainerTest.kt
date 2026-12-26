package com.darkkaiser.jeonnamculturemap.ui.map

import com.darkkaiser.jeonnamculturemap.domain.model.LatLngPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KakaoMapContainerTest {

    @Test
    fun `지도가 45도 회전해 좌상단과 우하단 경도가 같아도 4개 꼭짓점으로 전체 바운딩 박스를 계산한다`() {
        val rotatedCorners = listOf(
            LatLngPoint(35.00, 127.00), // 좌상단 (북)
            LatLngPoint(34.95, 127.05), // 우상단 (동)
            LatLngPoint(34.95, 126.95), // 좌하단 (서)
            LatLngPoint(34.90, 127.00), // 우하단 (남)
        )

        val bounds = computeBoundsFromCorners(rotatedCorners)
        assertNotNull(bounds)
        assertEquals(34.90, bounds!!.minLat, 1e-6)
        assertEquals(35.00, bounds.maxLat, 1e-6)
        assertEquals(126.95, bounds.minLng, 1e-6)
        assertEquals(127.05, bounds.maxLng, 1e-6)
    }

    @Test
    fun `꼭짓점 목록이 비어 있으면 null을 반환한다`() {
        assertNull(computeBoundsFromCorners(emptyList()))
    }
}
