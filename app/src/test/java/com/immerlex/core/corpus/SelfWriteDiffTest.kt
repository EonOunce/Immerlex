package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Test

class SelfWriteDiffTest {
    @Test
    fun anExactCopyMatchesEveryWord() {
        val diff = SelfWriteDiff.compare(
            "The quick brown fox jumps over the lazy dog.",
            "The quick brown fox jumps over the lazy dog.",
        )
        assertEquals(9, diff.total)
        assertEquals(9, diff.matchedCount)
    }

    @Test
    fun caseAndSurroundingPunctuationAreIgnored() {
        val diff = SelfWriteDiff.compare(
            "Reluctant, they left.",
            "reluctant they left",
        )
        assertEquals(3, diff.total)
        assertEquals(3, diff.matchedCount)
    }

    @Test
    fun missingWordsStillCountTheOnesThatLineUp() {
        val diff = SelfWriteDiff.compare(
            "the machine weighed 2.5 tons",
            "the machine 2.5 tons",
        )
        assertEquals(5, diff.total)
        assertEquals(4, diff.matchedCount)
    }

    @Test
    fun anEmptyAnswerMatchesNothing() {
        val diff = SelfWriteDiff.compare("the quick brown fox", "")
        assertEquals(4, diff.total)
        assertEquals(0, diff.matchedCount)
    }

    @Test
    fun hyphensAndApostrophesStayInsideTheirWord() {
        val diff = SelfWriteDiff.compare(
            "well-known and it's true",
            "well known and its true",
        )
        assertEquals(2, diff.matchedCount)
    }

    @Test
    fun punctuationOnlyInputHasNoWords() {
        assertEquals(0, SelfWriteDiff.compare(" -- , ", "anything").total)
        assertEquals(0, SelfWriteDiff.compare("-- ,", "-- ,").matchedCount)
    }

    @Test
    fun wordOrderMatters() {
        val diff = SelfWriteDiff.compare("alpha beta", "beta alpha")
        assertEquals(1, diff.matchedCount)
    }
}
