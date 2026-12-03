package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceSelectionTest {
    private val dayStart = 1_800_000_000L
    private val cutoff = dayStart - SentenceSelection.RECENT_DAYS * 86_400L

    private fun candidate(
        id: Long,
        tokenCount: Int = 25,
        visits: Int = 0,
        lastAtSec: Long? = null,
        surfaceHits: Set<String> = emptySet(),
        lemmaHits: Set<String> = emptySet(),
    ) = SentenceCandidate(
        sentenceId = id,
        text = "sentence $id",
        tokenCount = tokenCount,
        visits = visits,
        lastAtSec = lastAtSec,
        surfaceHits = surfaceHits,
        lemmaHits = lemmaHits,
    )

    private fun pick(candidates: List<SentenceCandidate>, size: Int = SentenceSelection.SESSION_SIZE, seed: Long = 7L) =
        SentenceSelection.select(candidates, dayStart, cutoff, seed, size)

    @Test
    fun aSentencePracticedTodayIsExcluded() {
        val picked = pick(
            listOf(
                candidate(1, lastAtSec = dayStart),
                candidate(2, lastAtSec = dayStart + 60),
                candidate(3, lastAtSec = dayStart - 60),
            ),
        )
        assertEquals(listOf(3L), picked.map { it.sentenceId })
    }

    @Test
    fun aSentenceNeverPracticedComesBeforeAnOldOne() {
        val picked = pick(
            listOf(
                candidate(1, visits = 2, lastAtSec = cutoff - 1),
                candidate(2, visits = 0),
            ),
            size = 1,
        )
        assertEquals(2L, picked.single().sentenceId)
        assertTrue(picked.single().firstVisit)
    }

    @Test
    fun surfaceHitsRankBeforeLemmaHits() {
        val picked = pick(
            listOf(
                candidate(1, lemmaHits = setOf("a", "b")),
                candidate(2, surfaceHits = setOf("c")),
            ),
            size = 1,
        )
        assertEquals(2L, picked.single().sentenceId)
    }

    @Test
    fun moreHitsComeFirst() {
        val picked = pick(
            listOf(
                candidate(1, surfaceHits = setOf("a")),
                candidate(2, surfaceHits = setOf("a", "b")),
            ),
            size = 1,
        )
        assertEquals(2L, picked.single().sentenceId)
    }

    @Test
    fun anOlderVisitComesBeforeARecentOne() {
        val picked = pick(
            listOf(
                candidate(1, visits = 1, lastAtSec = cutoff - 10),
                candidate(2, visits = 1, lastAtSec = cutoff - 1_000),
            ),
            size = 1,
        )
        assertEquals(2L, picked.single().sentenceId)
    }

    @Test
    fun aSentenceCloserToTwentyFiveTokensComesFirst() {
        val picked = pick(
            listOf(candidate(1, tokenCount = 52), candidate(2, tokenCount = 27)),
            size = 1,
        )
        assertEquals(2L, picked.single().sentenceId)
    }

    @Test
    fun theSameSeedKeepsTheOrderWhateverTheInputOrder() {
        val forward = listOf(candidate(1), candidate(2), candidate(3), candidate(4))
        val reversed = forward.reversed()
        assertEquals(
            pick(forward).map { it.sentenceId },
            pick(reversed).map { it.sentenceId },
        )
    }

    @Test
    fun aGroupHasNoDuplicatesAndStopsAtTheRequestedSize() {
        val picked = pick(listOf(candidate(1), candidate(2), candidate(3), candidate(4), candidate(5)))
        assertEquals(3, picked.size)
        assertEquals(3, picked.map { it.sentenceId }.toSet().size)
    }

    @Test
    fun recentSentencesFillOnlyWhatFreshOnesLeave() {
        val picked = pick(
            listOf(
                candidate(1, visits = 0),
                candidate(2, visits = 1, lastAtSec = cutoff + 10),
                candidate(3, visits = 1, lastAtSec = cutoff + 20),
            ),
        )
        assertEquals(3, picked.size)
        assertEquals(1L, picked.first().sentenceId)
        assertTrue(picked.first().firstVisit)
        assertEquals(2, picked.drop(1).count { !it.firstVisit })
    }

    @Test
    fun practiceModeAlternatesWithVisits() {
        assertEquals(PracticeMode.ASSEMBLY, SentenceSelection.modeOf(0))
        assertEquals(PracticeMode.SELF_WRITE, SentenceSelection.modeOf(1))
        assertEquals(PracticeMode.ASSEMBLY, SentenceSelection.modeOf(2))
        assertEquals(PracticeMode.SELF_WRITE, SentenceSelection.modeOf(3))
    }

    @Test
    fun targetWordsAreCarriedToTheSelectedSentence() {
        val picked = pick(
            listOf(candidate(1, visits = 1, surfaceHits = setOf("work"), lemmaHits = setOf("light"))),
            size = 1,
        )
        assertEquals(listOf("work", "light"), picked.single().targetWords)
        assertEquals(2, picked.single().hits)
        assertFalse(picked.single().firstVisit)
    }

    @Test
    fun recentCutoffIsSevenDaysBeforeTheDayStart() {
        assertEquals(dayStart - 7 * 86_400L, SentenceSelection.recentCutoff(dayStart))
    }
}
