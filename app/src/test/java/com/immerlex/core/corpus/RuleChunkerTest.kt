package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleChunkerTest {
    private fun chunkOf(text: String): Chunking = RuleChunker.chunk(EnglishTokenizer.tokenize(text))

    private fun assertChunked(text: String): List<CorpusChunkDraft> {
        val result = chunkOf(text)
        assertTrue("expected chunks for: $text, got $result", result is Chunking.Chunked)
        return (result as Chunking.Chunked).chunks
    }

    private fun assertRebuilds(text: String, chunks: List<CorpusChunkDraft>) {
        val rebuilt = StringBuilder()
        var cursor = 0
        chunks.forEach { chunk ->
            val at = text.indexOf(chunk.text, cursor)
            assertTrue("chunk not found in order: ${chunk.text}", at >= 0)
            rebuilt.append(text, cursor, at).append(chunk.text)
            cursor = at + chunk.text.length
        }
        rebuilt.append(text, cursor, text.length)
        assertEquals(text, rebuilt.toString())
    }

    private fun assertWithinBounds(chunks: List<CorpusChunkDraft>) {
        chunks.forEach {
            assertTrue("chunk too short: ${it.text}", it.wordCount >= RuleChunker.MIN_CHUNK_WORDS)
            assertTrue("chunk too long: ${it.text}", it.wordCount <= RuleChunker.MAX_CHUNK_WORDS)
        }
        assertTrue(chunks.size >= RuleChunker.MIN_CHUNKS)
        assertTrue(chunks.size <= RuleChunker.MAX_CHUNKS)
    }

    @Test
    fun punctuationAndSubordinatorsGiveTheExpectedChunks() {
        val text = "Scientists said on Monday that the drug could help patients in poor countries, " +
            "although experts warned of early results."
        val chunks = assertChunked(text)
        assertEquals(
            listOf(
                "Scientists said on Monday",
                "that the drug could help patients",
                "in poor countries",
                "although experts warned of early results",
            ),
            chunks.map { it.text },
        )
        assertEquals(
            listOf(
                RuleChunker.KIND_WHOLE,
                RuleChunker.KIND_SUBORDINATOR,
                RuleChunker.KIND_PREPOSITION,
                RuleChunker.KIND_PUNCT,
            ),
            chunks.map { it.kind },
        )
        assertWithinBounds(chunks)
        assertRebuilds(text, chunks)
    }

    @Test
    fun sideBySideIsNeverSplit() {
        val text = "The leaders walked side by side for most of the afternoon while aides watched."
        val chunks = assertChunked(text)
        assertEquals("The leaders walked side by side", chunks.first().text)
        assertEquals("for most of the afternoon", chunks[1].text)
        assertWithinBounds(chunks)
        assertRebuilds(text, chunks)
    }

    @Test
    fun hyphenatedWordsStayInsideOneChunk() {
        val text = "The two-year-old plan was approved by the committee, although the " +
            "long-serving mayor objected."
        val chunks = assertChunked(text)
        assertTrue(chunks.any { it.text.contains("two-year-old") })
        assertTrue(chunks.any { it.text.contains("long-serving") })
        assertWithinBounds(chunks)
        assertRebuilds(text, chunks)
    }

    @Test
    fun aChunkNeverEndsOnADanglingFunctionWord() {
        val text = "The people to whom she spoke, and the ones who listened, were both changed by the news."
        val chunks = assertChunked(text)
        assertEquals(
            listOf(
                "The people to whom she spoke",
                "and the ones",
                "who listened",
                "were both changed by the news",
            ),
            chunks.map { it.text },
        )
        assertTrue("no chunk may end with a dangling preposition", chunks.none { it.text.endsWith(" to") })
        assertWithinBounds(chunks)
        assertRebuilds(text, chunks)
    }

    @Test
    fun tooFewChunksIsRejected() {
        assertEquals(
            Chunking.Failed(Chunking.Reason.TOO_FEW_CHUNKS),
            chunkOf("Although it rained, we stayed home."),
        )
    }

    @Test
    fun tooManyChunksIsRejected() {
        val text = "alpha beta, gamma delta, epsilon zeta, eta theta, iota kappa, lambda mu, " +
            "nu xi, omicron pi, rho sigma, tau upsilon, phi chi."
        assertEquals(Chunking.Failed(Chunking.Reason.TOO_MANY_CHUNKS), chunkOf(text))
    }

    @Test
    fun aChunkThatCannotBeSplitSafelyIsRejected() {
        assertEquals(
            Chunking.Failed(Chunking.Reason.TOO_LONG_CHUNK),
            chunkOf("Alpha beta gamma delta epsilon zeta eta theta."),
        )
    }

    @Test
    fun unbalancedParenthesesAreRejected() {
        assertEquals(
            Chunking.Failed(Chunking.Reason.UNBALANCED_BRACKETS),
            chunkOf("The committee said (the plan would work and everyone agreed."),
        )
    }

    @Test
    fun aBoundaryInsideQuotesIsRejected() {
        val text = "He said \"the plan was bold, and the cost was high\" on Monday after the meeting."
        assertEquals(Chunking.Failed(Chunking.Reason.BOUNDARY_IN_QUOTE), chunkOf(text))
    }

    @Test
    fun everyChunkRebuildsTheSentenceExactly() {
        val texts = listOf(
            "The leaders walked side by side for most of the afternoon while aides watched.",
            "The two-year-old plan was approved by the committee, although the long-serving mayor objected.",
            "Scientists said on Monday that the drug could help patients in poor countries, " +
                "although experts warned of early results.",
        )
        texts.forEach { text ->
            val chunks = assertChunked(text)
            assertWithinBounds(chunks)
            assertRebuilds(text, chunks)
        }
    }
}
