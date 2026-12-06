package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceScheduleTest {
    private val now = 1_800_000_000L
    private val day = SentenceSchedule.DAY

    private fun prior(level: Int, top: Int = 0) = SentenceCandidate(
        sentenceId = 1,
        text = "",
        tokenCount = 0,
        level = level,
        topStreak = top,
    )

    @Test
    fun aCorrectFirstAnswerRaisesTheLevelAndComesBackInSevenDays() {
        val next = SentenceSchedule.next(null, correct = true, nowSec = now)
        assertEquals(1, next.level)
        assertEquals(0, next.topStreak)
        assertEquals(now + 7 * day, next.dueAtSec)
    }

    @Test
    fun aWrongFirstAnswerStaysAtLevelZeroAndComesBackInSevenDays() {
        val next = SentenceSchedule.next(null, correct = false, nowSec = now)
        assertEquals(0, next.level)
        assertEquals(now + 7 * day, next.dueAtSec)
    }

    @Test
    fun reachingTheTopLevelSchedulesFourteenThenThirtyDays() {
        val first = SentenceSchedule.next(prior(level = 1), correct = true, nowSec = now)
        assertEquals(2, first.level)
        assertEquals(1, first.topStreak)
        assertEquals(now + 14 * day, first.dueAtSec)

        val second = SentenceSchedule.next(prior(level = 2, top = 1), correct = true, nowSec = now)
        assertEquals(2, second.level)
        assertEquals(2, second.topStreak)
        assertEquals(now + 30 * day, second.dueAtSec)

        val third = SentenceSchedule.next(prior(level = 2, top = 2), correct = true, nowSec = now)
        assertEquals(30 * day, third.dueAtSec - now)
    }

    @Test
    fun aWrongAnswerDropsOneLevelAndResetsTheTopStreak() {
        val next = SentenceSchedule.next(prior(level = 2, top = 2), correct = false, nowSec = now)
        assertEquals(1, next.level)
        assertEquals(0, next.topStreak)
        assertEquals(now + 7 * day, next.dueAtSec)
    }

    @Test
    fun theLevelNeverGoesBelowZero() {
        val next = SentenceSchedule.next(prior(level = 0), correct = false, nowSec = now)
        assertEquals(0, next.level)
    }
}