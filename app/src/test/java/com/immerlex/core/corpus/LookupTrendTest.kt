package com.immerlex.core.corpus

import com.immerlex.core.db.CorpusPracticeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupTrendTest {
    private fun prior(visits: Int, first: Int) =
        CorpusPracticeEntity(sentenceId = 1, visits = visits, firstLookupCount = first)

    @Test
    fun theFirstVisitHasNoTrend() {
        assertNull(LookupTrend.after(null, lookedUp = 5))
    }

    @Test
    fun aRowThatWasNeverReallyVisitedHasNoTrend() {
        assertNull(LookupTrend.after(prior(visits = 0, first = 5), lookedUp = 2))
    }

    @Test
    fun aFreshRowWithTheDefaultSentinelHasNoTrend() {
        assertNull(LookupTrend.after(prior(visits = 1, first = -1), lookedUp = 3))
    }

    @Test
    fun readingItEasierTheSecondTimeCountsAsImproved() {
        val trend = LookupTrend.after(prior(visits = 2, first = 8), lookedUp = 2)!!
        assertEquals(8, trend.first)
        assertEquals(2, trend.last)
        assertTrue(trend.improved)
    }

    @Test
    fun equalCountsAreNotAnImprovement() {
        assertFalse(LookupTrend.after(prior(visits = 1, first = 4), lookedUp = 4)!!.improved)
    }

    @Test
    fun lookingUpMoreThisTimeIsNotAnImprovement() {
        assertFalse(LookupTrend.after(prior(visits = 1, first = 2), lookedUp = 5)!!.improved)
    }

    @Test
    fun aNegativeLookupCountIsClampedToZero() {
        val trend = LookupTrend.after(prior(visits = 3, first = 6), lookedUp = -4)!!
        assertEquals(0, trend.last)
        assertTrue(trend.improved)
    }
}
