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

    @Test
    fun `MapLifecycleGate는 resume 중복 호출을 막고 pause와 finish를 1대1로 호출한다`() {
        val gate = MapLifecycleGate()
        var resumeCount = 0
        var pauseCount = 0
        var finishCount = 0

        // start 이전 호출은 무시
        gate.resumeIfNeeded { resumeCount++ }
        gate.pauseIfNeeded { pauseCount++ }
        assertEquals(0, resumeCount)
        assertEquals(0, pauseCount)

        // factory에서 start + resume 직후 Lifecycle ON_RESUME이 재전달돼도 1회만 resume
        gate.markStarted()
        gate.resumeIfNeeded { resumeCount++ }
        gate.resumeIfNeeded { resumeCount++ }
        assertEquals(1, resumeCount)

        // pause 후 다시 resume하면 1회 추가
        gate.pauseIfNeeded { pauseCount++ }
        gate.pauseIfNeeded { pauseCount++ }
        assertEquals(1, pauseCount)

        gate.resumeIfNeeded { resumeCount++ }
        assertEquals(2, resumeCount)

        // dispose 시 resumed 상태이면 pause 후 finish 각 1회 호출, 재호출 시 무시
        gate.finishIfStarted(
            onPause = { pauseCount++ },
            onFinish = { finishCount++ },
        )
        gate.finishIfStarted(
            onPause = { pauseCount++ },
            onFinish = { finishCount++ },
        )
        assertEquals(2, pauseCount)
        assertEquals(1, finishCount)
    }
}
