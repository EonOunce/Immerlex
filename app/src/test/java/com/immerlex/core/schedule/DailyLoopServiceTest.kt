package com.immerlex.core.schedule

import com.immerlex.core.db.DailyLoopEntity
import com.immerlex.core.db.LOG_KIND_LEARN
import com.immerlex.core.db.LOG_KIND_RECALL
import com.immerlex.core.db.LOG_SOURCE_QUIZ
import com.immerlex.core.db.LOG_SOURCE_READER
import com.immerlex.core.db.MakeupStateEntity
import com.immerlex.core.db.ReviewLogEntity
import com.immerlex.core.db.WordEntity
import com.immerlex.testsupport.FakeDailyLoopDao
import com.immerlex.testsupport.FakeMakeupStateDao
import com.immerlex.testsupport.FakeReviewLogDao
import com.immerlex.testsupport.FakeWordDao
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 服务层只做三件事：把已有事实拼成 [DailyInfo]、把"过后查不到"的写进 `daily_loop` 与 `makeup_state`、
 * 以及把一张补签卡落在具体的那一天。规则本身的边界测在 [DailyLoopTest]。
 */
class DailyLoopServiceTest {

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Instant = ZonedDateTime.of(2026, 10, 28, 10, 0, 0, 0, shanghai).toInstant()
    private val loop = FakeDailyLoopDao()
    private val logs = FakeReviewLogDao()
    private val words = FakeWordDao()
    private val makeup = FakeMakeupStateDao()

    private fun service(zone: ZoneId = shanghai) = DailyLoopService(loop, logs, words, makeup, zone)

    private fun day(offset: Long): Long = LocalDate.of(2026, 10, 28).plusDays(offset).toEpochDay()

    /** [daysAgo] 天前的本地中午，记一次复习。 */
    private suspend fun reviewAt(
        daysAgo: Int,
        wordId: Long = 1,
        kind: String = LOG_KIND_RECALL,
        source: String = LOG_SOURCE_READER,
    ) {
        val at = ZonedDateTime.of(2026, 10, 28, 12, 0, 0, 0, shanghai).minusDays(daysAgo.toLong())
        logs.insert(
            ReviewLogEntity(
                wordId = wordId, rating = 3, source = source, reviewEpochSec = at.toEpochSecond(),
                elapsedDays = 1, scheduledDays = 3, preDueEpochSec = 0, kind = kind,
            ),
        )
    }

    /** [offset] 天前干满了全部任务（到期词清零）。 */
    private suspend fun completed(offset: Long) {
        loop.upsert(DailyLoopEntity(epochDay = day(offset), dueCleared = true))
    }

    private fun seedWord(id: Long, word: String) {
        words.items[id] = WordEntity(id = id, word = word, source = "test", createdAtSec = 0)
    }

    @Test
    fun emptyQueueTodayIsRememberedAsCleared() = runTest {
        val info = service().info(now, dueCount = 0)
        val row = loop.items.getValue(day(0))
        assertTrue(row.dueCleared)
        assertFalse(row.makeupConsumed)
        assertEquals(1, info.streakDays)
        assertTrue(info.clearedToday)
    }

    @Test
    fun wordsStillDueLeaveTodayUncleared() = runTest {
        val info = service().info(now, dueCount = 5)
        assertTrue(loop.items.isEmpty())
        assertEquals(0, info.streakDays)
        assertFalse(info.clearedToday)
    }

    @Test
    fun completingTheDayBridgesTheMostRecentGap() = runTest {
        completed(-2)
        completed(-3)

        val info = service().info(now, dueCount = 0)

        assertEquals(day(-1), info.autoFillDay)
        assertEquals(4, info.streakDays)
        // 同一天再看一遍，答案一样，账本也不会被重写成另一个数。
        val again = service().info(now, dueCount = 0)
        assertEquals(info.streakDays, again.streakDays)
        assertEquals(4, makeup.item?.lastStreak)
    }

    @Test
    fun reviewsAloneNoLongerCountAsCompletedDays() = runTest {
        reviewAt(daysAgo = 0)
        reviewAt(daysAgo = 1)
        reviewAt(daysAgo = 2)

        val info = service().info(now, dueCount = 3)

        assertEquals(0, info.streakDays)
        assertEquals(1, info.reviewedToday)
        assertTrue(loop.items.isEmpty())
    }

    @Test
    fun reviewedTodayCountIsDistinctWordsNotClicks() = runTest {
        reviewAt(daysAgo = 0, wordId = 7)
        reviewAt(daysAgo = 0, wordId = 7)
        reviewAt(daysAgo = 0, wordId = 8)
        assertEquals(2, service().info(now, dueCount = 3).reviewedToday)
    }

    @Test
    fun aReviewAfterMidnightStillCountsForTheUnfinishedDay() = runTest {
        seedWord(7, "lantern")
        seedWord(8, "pebble")
        // 昨晚 12 点动过手、昨天又没清完到期词，所以凌晨这半小时仍算昨天。
        reviewAt(daysAgo = 1, wordId = 7)
        val late = ZonedDateTime.of(2026, 10, 28, 0, 30, 0, 0, shanghai)
        logs.insert(
            ReviewLogEntity(
                wordId = 8, rating = 3, source = LOG_SOURCE_READER, reviewEpochSec = late.toEpochSecond(),
                elapsedDays = 1, scheduledDays = 3, preDueEpochSec = 0,
            ),
        )

        val info = service().info(late.toInstant(), dueCount = 5)

        assertEquals("凌晨背的那一个还算昨天", 2, info.reviewedToday)
        assertEquals(0, info.streakDays)
    }

    @Test
    fun finishingTheDueListDuringTheGraceHourRollsTheDayForward() = runTest {
        reviewAt(daysAgo = 1)
        val grace = ZonedDateTime.of(2026, 10, 28, 0, 30, 0, 0, shanghai)

        val before = service().info(grace.toInstant(), dueCount = 0)
        assertEquals("没清完之前，今天仍是昨天", 1, before.reviewedToday)
        assertTrue(day(-1) in loop.items.keys)

        val after = service().info(grace.plusMinutes(1).toInstant(), dueCount = 0)
        assertEquals("清完到期词，零点就翻页", 0, after.reviewedToday)
        assertTrue(day(0) in loop.items.keys)
    }

    @Test
    fun todayTallySplitsWordsTheReaderMetFromWordsQuizzed() = runTest {
        seedWord(7, "lantern")
        seedWord(8, "harbour")
        seedWord(9, "pebble")
        reviewAt(daysAgo = 0, wordId = 7, kind = LOG_KIND_LEARN)
        reviewAt(daysAgo = 0, wordId = 8)
        reviewAt(daysAgo = 0, wordId = 9, source = LOG_SOURCE_QUIZ)

        val tally = service().todayTally(now)

        assertEquals(listOf("lantern"), tally.learned)
        assertEquals(listOf("harbour", "pebble"), tally.recalled)
        assertEquals(listOf("pebble"), tally.quizzed)
    }

    @Test
    fun aReviewYesterdayLeavesTodaysListsEmpty() = runTest {
        seedWord(7, "lantern")
        reviewAt(daysAgo = 1, wordId = 7)

        val tally = service().todayTally(now)

        assertTrue(tally.recalled.isEmpty())
        assertTrue(tally.quizzed.isEmpty())
    }

    @Test
    fun storingADayTwiceKeepsBothFlags() = runTest {
        loop.upsert(DailyLoopEntity(epochDay = day(0), dueCleared = false, makeupConsumed = true))
        service().info(now, dueCount = 0)
        val row = loop.items.getValue(day(0))
        assertTrue(row.dueCleared)
        assertTrue(row.makeupConsumed)
    }

    @Test
    fun aCardFillsTheMostRecentGapAndSpendsOneCard() = runTest {
        makeup.item = MakeupStateEntity(cards = 2)
        completed(-2)

        val filled = service().useCard(now)

        assertEquals(day(-1), filled)
        val row = loop.items.getValue(day(-1))
        assertTrue(row.makeupConsumed)
        assertFalse(row.dueCleared)
        assertEquals(1, makeup.item?.cards)
    }

    @Test
    fun aCardFilledDayMakesTheStreakCount() = runTest {
        makeup.item = MakeupStateEntity(cards = 1)
        completed(-2)
        completed(-3)

        assertEquals(day(-1), service().useCard(now))

        assertEquals(3, service().info(now, dueCount = 5).streakDays)
    }

    @Test
    fun aCardNeverTakesTheDayAutoFillAlreadyBridged() = runTest {
        makeup.item = MakeupStateEntity(cards = 1)
        completed(0)
        completed(-4)
        completed(-5)

        // 今天清完后 -1 已被自动补上，卡只能去补更早的 -2。
        assertEquals(day(-2), service().useCard(now))
        assertFalse(loop.items[day(-1)]?.makeupConsumed == true)
        assertTrue(loop.items.getValue(day(-2)).makeupConsumed)
    }

    @Test
    fun useCardReturnsNullWithoutCards() = runTest {
        completed(-2)

        assertNull(service().useCard(now))
        assertFalse(day(-1) in loop.items.keys)
    }

    @Test
    fun useCardReturnsNullWithoutAGap() = runTest {
        makeup.item = MakeupStateEntity(cards = 1)
        completed(0)
        completed(-1)
        completed(-2)

        assertNull(service().useCard(now))
        assertEquals(1, makeup.item?.cards)
    }

    @Test
    fun fourteenClearedDaysEarnACard() = runTest {
        for (offset in 0 downTo -13L) completed(offset)

        val info = service().info(now, dueCount = 0)

        assertEquals(14, info.streakDays)
        assertEquals(1, info.cards)
        assertEquals(1, makeup.item?.cards)
        assertEquals(14, makeup.item?.grantFloor)
    }

    @Test
    fun fiftySixClearedDaysCapAtThreeCards() = runTest {
        for (offset in 0 downTo -55L) completed(offset)

        assertEquals(3, service().info(now, dueCount = 0).cards)
        assertEquals(3, makeup.item?.cards)
    }

    @Test
    fun aBrokenStreakKeepsCardsButRestartsTheMileage() = runTest {
        makeup.item = MakeupStateEntity(cards = 2, grantFloor = 28, lastStreak = 30)
        completed(0)
        completed(-1)
        completed(-2)

        service().info(now, dueCount = 0)

        assertEquals(2, makeup.item?.cards)
        assertEquals(0, makeup.item?.grantFloor)
        assertEquals(3, makeup.item?.lastStreak)
    }
}
