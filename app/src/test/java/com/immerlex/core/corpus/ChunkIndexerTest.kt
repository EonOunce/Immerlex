package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkIndexerTest {
    private val scientists =
        "Scientists said on Monday that the drug could help patients in poor countries, " +
            "although experts warned of early results."

    @Test
    fun aPlayableSentenceKeepsTokensAndChunks() {
        val indexed = ChunkIndexer.index(scientists) { true }
        assertTrue(indexed.playable)
        assertEquals(19, indexed.tokenCount)
        assertEquals(4, indexed.chunks.size)
        assertTrue(indexed.hasClause)
        assertEquals(scientists, indexed.toDraft().text)

        val patients = indexed.tokens.first { it.surface == "patients" }
        assertEquals("patient", patients.lemma)
        val said = indexed.tokens.first { it.surface == "said" }
        assertEquals("say", said.lemma)
    }

    @Test
    fun anUnplayableSentenceStillKeepsItsTokens() {
        val indexed = ChunkIndexer.index("It rains.") { true }
        assertFalse(indexed.playable)
        assertEquals(2, indexed.tokenCount)
        assertTrue(indexed.chunks.isEmpty())
        assertEquals(Playability.Unplayable(Playability.Reason.LENGTH), indexed.playability)
        assertEquals(2, indexed.tokens.size)
    }

    @Test
    fun tooManyUnknownWordsLeavesTheTokensButDropsTheChunks() {
        val indexed = ChunkIndexer.index(scientists) { false }
        assertFalse(indexed.playable)
        assertEquals(Playability.Unplayable(Playability.Reason.UNKNOWN_WORDS), indexed.playability)
        assertTrue(indexed.chunks.isEmpty())
        assertEquals(19, indexed.tokens.size)
    }

    @Test
    fun draftOfNormalisesWhitespaceBeforeIndexing() {
        val draft = ChunkIndexer.draftOf("  $scientists  ", { true })
        assertEquals(scientists, draft.text)
        assertEquals(19, draft.tokens.size)
    }
}
