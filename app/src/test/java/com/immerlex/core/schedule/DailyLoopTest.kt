package com.immerlex.core.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 连续天数与补签的规则（docs/adr/0048）。用例固定落在 2026-10-28：
 * 完成 = 当天到期词清零；自动补签往回看 7 天、一天只补一天；每连续 14 天送一张卡、最多 3 张。
 */
class DailyLoopTest {

    private val today = LocalDate.of(2026, 10, 28)

    /** 相对今天的天数偏移，负数表示过去。 */
    private fun day(offset: Long): Long = today.plusDays(offset).toEpochDay()

    private fun daySetOf(vararg offsets: Long): Set<Long> = offsets.map { day(it) }.toSet()

    private fun runOf(offsets: IntProgression): Set<Long> = offsets.map { day(it.toLong()) }.toSet()

    private fun info(
        cleared: Set<Long> = emptySet(),
        cards: Set<Long> = emptySet(),
        dueCount: Int = 0,
        reviewedToday: Int = 0,
        ledger: MakeupLedger = MakeupLedger(),
    ) = dailyInfoOf(DailyLoopInput(today, cleared, cards, dueCount, reviewedToday, ledger))

    @Test
    fun countsConsecutiveClearedDaysIncludingToday() {
        val i = info(cleared = daySetOf(0, -1, -2))
        assertEquals(3, i.streakDays)
        assertTrue(i.clearedToday)
        assertNull(i.autoFillDay)
    }

    @Test
    fun notCompletingTodayStopsCountingAtYesterday() {
        val i = info(cleared = daySetOf(-1, -2))
        assertEquals(2, i.streakDays)
        assertFalse(i.clearedToday)
    }

    @Test
    fun completingTodayBridgesTheOneMostRecentGap() {
        val i = info(cleared = daySetOf(0, -2, -3))
        assertEquals(day(-1), i.autoFillDay)
        assertEquals(4, i.streakDays)
    }

    @Test
    fun twoMissedDaysAreOnlyPartlyBridgedByOneCompleteDay() {
        // 缺了前天和昨天，今天干满只补回昨天一天。
        val i = info(cleared = daySetOf(0, -3, -4))
        assertEquals(day(-1), i.autoFillDay)
        assertEquals(2, i.streakDays)
    }

    @Test
    fun eachCompletedDayBridgesAtMostOneGap() {
        val i = info(cleared = daySetOf(-4, -1, 0))
        assertEquals(day(-3), i.autoFillDay)
        assertEquals(5, i.streakDays)
    }

    @Test
    fun autoFillStaysInsideTheRollingWeek() {
        val i = info(cleared = runOf(0 downTo -7))
        assertNull(i.autoFillDay)
        assertEquals(8, i.streakDays)
    }

    @Test
    fun aCardFilledDayCountsAsCompleted() {
        val i = info(cleared = daySetOf(0, -2), cards = daySetOf(-1))
        assertEquals(3, i.streakDays)
    }

    @Test
    fun aCardFilledDayIsNeverOverwrittenByAutoFill() {
        // 昨天是卡补的，今天完成就往更早的缺口走，不去抢卡补过的那天。
        val i = info(cleared = daySetOf(0, -4), cards = daySetOf(-1))
        assertEquals(day(-2), i.autoFillDay)
        assertEquals(3, i.streakDays)
    }

    @Test
    fun fourteenClearedDaysEarnOneCard() {
        val i = info(cleared = runOf(0 downTo -13))
        assertEquals(14, i.streakDays)
        assertEquals(1, i.cards)
        assertEquals(MakeupLedger(cards = 1, grantFloor = 14, lastStreak = 14), i.ledger)
    }

    @Test
    fun theSameStreakDoesNotKeepGrantingCards() {
        val i = info(
            cleared = runOf(0 downTo -13),
            ledger = MakeupLedger(cards = 1, grantFloor = 14, lastStreak = 14),
        )
        assertEquals(1, i.cards)
    }

    @Test
    fun cardsAreCappedAtThree() {
        val i = info(cleared = runOf(0 downTo -55))
        assertEquals(3, i.cards)
    }

    @Test
    fun aBrokenStreakResetsTheGrantCounterButKeepsCards() {
        val i = info(
            cleared = daySetOf(0, -1, -2),
            ledger = MakeupLedger(cards = 2, grantFloor = 28, lastStreak = 30),
        )
        assertEquals(2, i.cards)
        assertEquals(MakeupLedger(cards = 2, grantFloor = 0, lastStreak = 3), i.ledger)
    }

    @Test
    fun cardTargetIsTheMostRecentGap() {
        // 今天还没清完，自动补签不会动手，最近的那个缺口留给卡。
        val i = info(cleared = daySetOf(-2))
        assertEquals(day(-1), i.cardTarget)
    }

    @Test
    fun autoFillTakesTheNearestGapSoTheCardPointsAtTheNextOne() {
        val i = info(cleared = daySetOf(0, -4, -5))
        assertEquals(day(-1), i.autoFillDay)
        assertEquals(day(-2), i.cardTarget)
    }

    @Test
    fun cardTargetIsNullWhenTheRollingWeekIsFull() {
        val i = info(cleared = runOf(0 downTo -7))
        assertNull(i.cardTarget)
    }

    @Test
    fun cardTargetIsNullWithoutHistory() {
        assertNull(info().cardTarget)
    }

    @Test
    fun emptyHistoryIsZero() {
        val i = info()
        assertEquals(0, i.streakDays)
        assertFalse(i.clearedToday)
    }

    @Test
    fun dueAndReviewedArePassedThrough() {
        val i = info(cleared = daySetOf(0, -1), dueCount = 7, reviewedToday = 3)
        assertEquals(7, i.dueCount)
        assertEquals(3, i.reviewedToday)
        assertEquals(2, i.streakDays)
    }
}
