package com.darkkaiser.jeonnamculturemap.domain.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CultureCardDeadlineCalculatorTest {
    @Test
    fun `마감 10일 전이면 긴급 배지 D-10 반환`() {
        val info = CultureCardDeadlineCalculator.calculate(
            deadlineDateStr = "2026-12-31",
            today = LocalDate.of(2026, 12, 21),
        )
        assertEquals("D-10", info.badgeText)
        assertTrue(info.isUrgent)
        assertFalse(info.isExpired)
    }

    @Test
    fun `마감 당일이면 D-DAY 반환`() {
        val info = CultureCardDeadlineCalculator.calculate(
            deadlineDateStr = "2026-12-31",
            today = LocalDate.of(2026, 12, 31),
        )
        assertEquals("D-DAY", info.badgeText)
        assertTrue(info.isUrgent)
        assertFalse(info.isExpired)
    }

    @Test
    fun `마감일 경과 시 마감 상태 반환`() {
        val info = CultureCardDeadlineCalculator.calculate(
            deadlineDateStr = "2026-12-31",
            today = LocalDate.of(2027, 1, 2),
        )
        assertEquals("마감", info.badgeText)
        assertTrue(info.isExpired)
    }
}
