package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssemblyPlanTest {
    private val correct = listOf("Take measures", "to control", "the spread", "of the virus.")

    @Test
    fun decoysMustBeTwoToSixWords() {
        val board = AssemblyPlan.build(
            correctChunks = correct,
            realDecoys = listOf("since", "under the bridge across", "one two three four five six seven"),
            seed = 7L,
        )
        val decoys = board.cards.filter { !it.correct }.map { it.text }.toSet()
        assertEquals(setOf("under the bridge across", "although"), decoys)
    }

    @Test
    fun decoysCannotRepeatACorrectChunk() {
        val board = AssemblyPlan.build(
            correctChunks = listOf("Take measures", "to control"),
            realDecoys = listOf("take   MEASURES", "for the people"),
            seed = 1L,
        )
        val decoys = board.cards.filter { !it.correct }.map { it.text }
        assertTrue("for the people" in decoys)
        assertFalse(decoys.any { it.equals("take measures", ignoreCase = true) })
    }

    @Test
    fun duplicateDecoysCollapse() {
        val board = AssemblyPlan.build(
            correctChunks = correct,
            realDecoys = listOf("for the people", "For The People", "for  the people"),
            seed = 1L,
        )
        val decoys = board.cards.filter { !it.correct }.map { it.text.lowercase() }
        assertEquals(1, decoys.count { it == "for the people" })
    }

    @Test
    fun atMostFourRealDecoys() {
        val board = AssemblyPlan.build(
            correctChunks = correct,
            realDecoys = listOf("for the people", "in the morning", "by the river", "at the gate", "on the wall"),
            seed = 1L,
        )
        assertEquals(4, board.cards.count { !it.correct })
    }

    @Test
    fun fixedDecoysTopUpToTwoOnlyWhenRealDecoysAreShort() {
        val none = AssemblyPlan.build(correct, emptyList(), seed = 3L)
        assertEquals(
            listOf("although", "despite"),
            none.cards.filter { !it.correct }.map { it.text }.sorted(),
        )

        val one = AssemblyPlan.build(correct, listOf("for the people"), seed = 3L)
        assertEquals(
            listOf("although", "for the people"),
            one.cards.filter { !it.correct }.map { it.text }.sorted(),
        )
    }

    @Test
    fun fixedDecoysAvoidChunksAlreadyOnTheBoard() {
        val board = AssemblyPlan.build(
            correctChunks = listOf("although", "despite", "take measures"),
            realDecoys = emptyList(),
            seed = 3L,
        )
        val decoys = board.cards.filter { !it.correct }.map { it.text.lowercase() }.sorted()
        assertEquals(listOf("that", "which"), decoys)
    }

    @Test
    fun judgingComparesTheExactChunkSequence() {
        val board = AssemblyPlan.build(correct, emptyList(), seed = 9L)
        assertTrue(board.judge(board.answer))
        assertFalse(board.judge(board.answer.reversed()))
        assertFalse(board.judge(listOf(0, 1, 2, AssemblyPlan.DECOY_BASE)))
    }

    @Test
    fun submitTriggersWhenTheSlotsAreFilledEvenWithDecoys() {
        val board = AssemblyPlan.build(correct, emptyList(), seed = 9L)
        assertFalse(board.shouldSubmit(listOf(0, 1, 2)))
        assertTrue(board.shouldSubmit(listOf(0, 1, 2, AssemblyPlan.DECOY_BASE)))
        assertTrue(board.shouldSubmit(board.answer))
    }

    @Test
    fun sameSeedKeepsTheSamePoolOrderWhateverOrderTheDecoysArriveIn() {
        val decoys = listOf("for the people", "in the morning", "by the river")
        val forward = AssemblyPlan.build(correct, decoys, seed = 42L)
        val reversed = AssemblyPlan.build(correct, decoys.reversed(), seed = 42L)
        assertEquals(forward.cards.map { it.text }, reversed.cards.map { it.text })
    }

    @Test
    fun emptyChunksGiveAnEmptyBoard() {
        val board = AssemblyPlan.build(emptyList(), listOf("for the people"), seed = 1L)
        assertEquals(0, board.correctCount)
        assertTrue(board.cards.isEmpty())
        assertFalse(board.shouldSubmit(emptyList()))
    }

    @Test
    fun explainSignatureIsStableAndDependsOnTheErrorOrder() {
        assertEquals(
            AssemblyPlan.signatureOf(5L, listOf(0, 1, 2)),
            AssemblyPlan.signatureOf(5L, listOf(0, 1, 2)),
        )
        assertNotEquals(
            AssemblyPlan.signatureOf(5L, listOf(0, 1, 2)),
            AssemblyPlan.signatureOf(5L, listOf(2, 1, 0)),
        )
        assertNotEquals(
            AssemblyPlan.signatureOf(5L, listOf(0, 1, 2)),
            AssemblyPlan.signatureOf(6L, listOf(0, 1, 2)),
        )
    }
}
