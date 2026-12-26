package com.darkkaiser.jeonnamculturemap.domain.util

import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class CultureCardDeadlineInfo(
    val badgeText: String,
    val title: String,
    val description: String,
    val isUrgent: Boolean,
    val isExpired: Boolean,
)

/**
 * 전남청년 문화복지카드 연간 포인트 사용 마감일(기본 매년 12월 31일, 원격 PolicyInfo.deadlineDate 반영) D-Day 계산기.
 */
object CultureCardDeadlineCalculator {
    private const val URGENT_THRESHOLD_DAYS = 30L

    fun calculate(
        deadlineDateStr: String? = null,
        today: LocalDate = LocalDate.now(),
    ): CultureCardDeadlineInfo {
        val deadline = parseDeadlineOrDefault(deadlineDateStr, today.year)
        val daysLeft = ChronoUnit.DAYS.between(today, deadline)
        val dateLabel = "${deadline.year}.${"%02d".format(deadline.monthValue)}.${"%02d".format(deadline.dayOfMonth)}"

        return when {
            daysLeft > 0L -> CultureCardDeadlineInfo(
                badgeText = "D-$daysLeft",
                title = "${deadline.year}년 복지비 마감까지 ${daysLeft}일",
                description = "$dateLabel 까지 미사용 문화복지 포인트는 자동 소멸됩니다.",
                isUrgent = daysLeft <= URGENT_THRESHOLD_DAYS,
                isExpired = false,
            )
            daysLeft == 0L -> CultureCardDeadlineInfo(
                badgeText = "D-DAY",
                title = "오늘($dateLabel) 사용 마감일!",
                description = "오늘 자정까지 사용하지 않은 문화복지 포인트는 자동 소멸됩니다.",
                isUrgent = true,
                isExpired = false,
            )
            else -> CultureCardDeadlineInfo(
                badgeText = "마감",
                title = "${deadline.year}년 문화복지비 사용 기간 종료",
                description = "$dateLabel 마감되었습니다. 정부24에서 다음 연도 신청 일정을 확인해 주세요.",
                isUrgent = false,
                isExpired = true,
            )
        }
    }

    private fun parseDeadlineOrDefault(raw: String?, fallbackYear: Int): LocalDate {
        if (!raw.isNullOrBlank()) {
            runCatching { return LocalDate.parse(raw.trim()) }
        }
        return LocalDate.of(fallbackYear, 12, 31)
    }
}
