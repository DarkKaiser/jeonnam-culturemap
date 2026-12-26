package com.darkkaiser.jeonnamculturemap.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationHelperTest {

    @Test
    fun `elapsedRealtimeNanos 기준 유효 시간 이내의 위치는 신선한 것으로 판정한다`() {
        val nowNanos = 1_000_000_000_000L
        val twoMinutesAgoNanos = nowNanos - 2L * 60L * 1_000_000_000L

        assertTrue(
            isLocationFresh(
                elapsedRealtimeNanos = twoMinutesAgoNanos,
                timeMillis = 0L,
                maxAgeMillis = 5L * 60L * 1000L,
                nowElapsedNanos = nowNanos,
                nowWallMillis = 0L,
            ),
        )
    }

    @Test
    fun `elapsedRealtimeNanos 기준 유효 시간을 초과한 오래된 위치는 만료로 판정한다`() {
        val nowNanos = 1_000_000_000_000L
        val tenMinutesAgoNanos = nowNanos - 10L * 60L * 1_000_000_000L

        assertFalse(
            isLocationFresh(
                elapsedRealtimeNanos = tenMinutesAgoNanos,
                timeMillis = 0L,
                maxAgeMillis = 5L * 60L * 1000L,
                nowElapsedNanos = nowNanos,
                nowWallMillis = 0L,
            ),
        )
    }

    @Test
    fun `elapsedRealtimeNanos가 없으면 wall clock timeMillis 기준으로 신선도를 판정한다`() {
        val nowMillis = 1_700_000_000_000L
        val oneMinuteAgo = nowMillis - 60_000L
        val twentyMinutesAgo = nowMillis - 20L * 60_000L

        assertTrue(
            isLocationFresh(
                elapsedRealtimeNanos = 0L,
                timeMillis = oneMinuteAgo,
                maxAgeMillis = 5L * 60_000L,
                nowElapsedNanos = 0L,
                nowWallMillis = nowMillis,
            ),
        )
        assertFalse(
            isLocationFresh(
                elapsedRealtimeNanos = 0L,
                timeMillis = twentyMinutesAgo,
                maxAgeMillis = 5L * 60_000L,
                nowElapsedNanos = 0L,
                nowWallMillis = nowMillis,
            ),
        )
    }

    @Test
    fun `미래 타임스탬프나 타임스탬프 미기재 위치는 신선하지 않은 것으로 판정한다`() {
        val nowNanos = 1_000_000_000_000L

        assertFalse(
            isLocationFresh(
                elapsedRealtimeNanos = nowNanos + 1_000_000_000L,
                timeMillis = 0L,
                maxAgeMillis = 5L * 60_000L,
                nowElapsedNanos = nowNanos,
                nowWallMillis = 0L,
            ),
        )
        assertFalse(
            isLocationFresh(
                elapsedRealtimeNanos = 0L,
                timeMillis = 0L,
                maxAgeMillis = 5L * 60_000L,
                nowElapsedNanos = nowNanos,
                nowWallMillis = 1_700_000_000_000L,
            ),
        )
    }
}
