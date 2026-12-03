package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishTokenizerTest {
    private fun assertRoundTrips(text: String) {
        val tokenized = EnglishTokenizer.tokenize(text)
        assertEquals(text, tokenized.rebuild())
        tokenized.tokens.forEach {
            assertEquals(it.raw, text.substring(it.start, it.end))
        }
    }

    @Test
    fun punctuationQuotesAndSpacingRebuildExactly() {
        assertRoundTrips(
            "The committee, which met on Monday, said the plan would cost \"more than expected\" — " +
                "and it asked ministers to explain the gap before the vote.",
        )
    }

    @Test
    fun hyphenatedWordsStayOneToken() {
        val tokenized = EnglishTokenizer.tokenize("A two-year-old plan for part-time workers.")
        val raws = tokenized.tokens.map { it.raw }
        assertTrue("two-year-old" in raws)
        assertTrue("part-time" in raws)
        assertRoundTrips("A two-year-old plan for part-time workers.")
    }

    @Test
    fun apostrophesInsideWordsAndTrailingPossessivesRebuildExactly() {
        val tokenized = EnglishTokenizer.tokenize("The dogs' bowl isn't on the shelf.")
        assertEquals(listOf("The", "dogs", "bowl", "isn't", "on", "the", "shelf"), tokenized.tokens.map { it.raw })
        assertRoundTrips("The dogs' bowl isn't on the shelf.")
    }

    @Test
    fun curlyApostropheStaysInsideTheWord() {
        val tokenized = EnglishTokenizer.tokenize("He didn\u2019t say.")
        assertEquals("didn\u2019t", tokenized.tokens[1].raw)
        assertRoundTrips("He didn\u2019t say.")
    }

    @Test
    fun leadingPunctuationAndMultipleSpacesLandInGaps() {
        assertRoundTrips("  *(Hello)*  world  ")
    }

    @Test
    fun surfaceIsLowercaseButRawKeepsOriginalCase() {
        val tokenized = EnglishTokenizer.tokenize("The U.S. Senate voted.")
        val senate = tokenized.tokens.first { it.raw == "Senate" }
        assertEquals("senate", senate.surface)
    }
}
