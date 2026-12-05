package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssemblySentenceTest {
    private val plain = "Take measures, before the virus spreads further, to control it."
    private val plainChunks = listOf("Take measures", "before the virus spreads further", "to control it")

    private val quoted = "\"It is clear, before the vote, that measures work.\""
    private val quotedChunks = listOf("It is clear", "before the vote", "that measures work")

    private fun board(chunks: List<String>, decoys: List<String> = emptyList()) =
        AssemblyPlan.build(correctChunks = chunks, realDecoys = decoys, seed = 1L)

    @Test
    fun correctOrderRebuildsTheSentenceVerbatim() {
        val assembled = AssemblySentence.assemble(board(plainChunks), plain, listOf(0, 1, 2))
        assertEquals(plain, assembled.text)
    }

    @Test
    fun punctuationOutsideEveryChunkSurvives() {
        val assembled = AssemblySentence.assemble(board(quotedChunks), quoted, listOf(0, 1, 2))
        assertEquals(quoted, assembled.text)
    }

    @Test
    fun reorderedChunksJoinWithASingleSpace() {
        val assembled = AssemblySentence.assemble(board(plainChunks), plain, listOf(2, 1, 0))
        assertEquals("to control it before the virus spreads further Take measures", assembled.text)
    }

    @Test
    fun theOpeningQuoteFollowsOnlyTheRealFirstChunkButTheFullStopStaysAtTheEnd() {
        val assembled = AssemblySentence.assemble(board(quotedChunks), quoted, listOf(1, 0, 2))
        assertEquals("before the vote It is clear that measures work.\"", assembled.text)
    }

    @Test
    fun aDecoyChunkGetsItsOwnSpanWithASpaceOnEitherSide() {
        val withDecoy = board(plainChunks, listOf("under the bridge", "at the gate"))
        val decoy = withDecoy.cards.first { it.text == "under the bridge" }.id
        val assembled = AssemblySentence.assemble(withDecoy, plain, listOf(0, decoy, 1, 2))
        assertEquals(
            "Take measures under the bridge before the virus spreads further, to control it.",
            assembled.text,
        )
        assertEquals(listOf(0, decoy, 1, 2), assembled.pieces.map { it.id })
    }

    @Test
    fun everyPickCoversExactlyItsOwnText() {
        val assembled = AssemblySentence.assemble(board(plainChunks), plain, listOf(0, 1, 2))
        assembled.pieces.forEach {
            assertEquals(plainChunks[it.id], assembled.text.substring(it.start, it.end))
        }
    }

    @Test
    fun tappingTheCommaBetweenChunksPicksNothing() {
        val assembled = AssemblySentence.assemble(board(plainChunks), plain, listOf(0, 1, 2))
        val comma = assembled.text.indexOf(',')
        assertNull(assembled.pieceAt(comma))
        assertEquals(1, assembled.pieceAt(comma + 2)?.id)
    }

    @Test
    fun newlinesInsideTheOriginalDoNotBreakTheLine() {
        val wrapped = "Take measures,\n   before the vote,\nthat it works."
        val chunks = listOf("Take measures", "before the vote", "that it works")
        val assembled = AssemblySentence.assemble(board(chunks), wrapped, listOf(0, 1, 2))
        assertEquals("Take measures, before the vote, that it works.", assembled.text)
    }

    @Test
    fun aBoardWhoseChunksAreNotInTheSentenceStillReads() {
        val assembled = AssemblySentence.assemble(board(plainChunks), "completely different text", listOf(0, 1, 2))
        assertEquals(plainChunks.joinToString(" "), assembled.text)
    }

    @Test
    fun noPicksGivesAnEmptySentence() {
        val assembled = AssemblySentence.assemble(board(plainChunks), plain, emptyList())
        assertEquals("", assembled.text)
        assertEquals(0, assembled.pieces.size)
    }
}
