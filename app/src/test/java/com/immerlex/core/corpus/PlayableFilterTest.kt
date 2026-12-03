package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayableFilterTest {
    private val members =
        "The members of the committee said the proposal would help the region " +
            "after business critics raised questions about the cost yesterday."

    private fun evaluate(text: String, known: (String) -> Boolean = { true }) =
        PlayableFilter.evaluate(EnglishTokenizer.tokenize(text), known)

    private fun assertUnplayable(
        text: String,
        reason: Playability.Reason,
        known: (String) -> Boolean = { true },
    ) {
        assertEquals(Playability.Unplayable(reason), evaluate(text, known))
    }

    @Test
    fun aSentenceWithThreeUnknownWordsIsPlayable() {
        val known = { word: String -> word !in setOf("committee", "proposal", "region") }
        val outcome = evaluate(members, known) as Playability.Playable
        assertEquals(listOf("committee", "proposal", "region"), outcome.unknownWords)
        assertEquals(0, outcome.properNouns)
    }

    @Test
    fun aFourthUnknownWordRejectsTheSentence() {
        val text = members.replace("yesterday", "yesterday unclear")
        val known = { word: String ->
            word !in setOf("committee", "proposal", "region", "unclear")
        }
        assertUnplayable(text, Playability.Reason.UNKNOWN_WORDS, known)
    }

    @Test
    fun capitalisedUnknownWordsAreProperNounsNotUnknownWords() {
        val text = "Maria and Marta met Anna in Vienna before the concert ended late " +
            "in the evening after the long rehearsal."
        val threeMissing = { word: String -> word !in setOf("maria", "marta", "vienna") }
        val playable = evaluate(text, threeMissing) as Playability.Playable
        assertEquals(0, playable.unknownWords.size)
        assertEquals(3, playable.properNouns)

        val fourMissing = { word: String -> word !in setOf("maria", "marta", "anna", "vienna") }
        assertUnplayable(text, Playability.Reason.PROPER_NOUNS, fourMissing)
    }

    @Test
    fun aLongListWithoutAClauseIsRejected() {
        assertUnplayable(
            "Bread and cheese for the long walk home sit on the table in the kitchen " +
                "near the window with the blue curtain and the old lamp.",
            Playability.Reason.NO_CLAUSE,
        )
        assertFalse(
            PlayableFilter.hasClause(EnglishTokenizer.tokenize("Bread and cheese for the long walk").tokens),
        )
    }

    @Test
    fun hasClauseAcceptsSubordinatorsAndNonFiniteStructures() {
        assertTrue(
            PlayableFilter.hasClause(
                EnglishTokenizer.tokenize("We stayed home because the storm was strong.").tokens,
            ),
        )
        assertTrue(
            PlayableFilter.hasClause(
                EnglishTokenizer.tokenize("The team, having finished the report, went home.").tokens,
            ),
        )
        assertTrue(
            PlayableFilter.hasClause(
                EnglishTokenizer.tokenize("They stopped to buy bread on the way home.").tokens,
            ),
        )
    }

    @Test
    fun cjkLinksAndAllCapsTitlesAreRejected() {
        assertUnplayable("The plan \u8BF4\u660E will cost more.", Playability.Reason.NOT_ENGLISH)
        assertUnplayable(
            "The report at https://example.com says the plan will cost more than expected next year.",
            Playability.Reason.LINK,
        )
        assertUnplayable(
            "THE COMMITTEE SAID THE PROPOSAL WOULD HELP THE REGION AFTER CRITICS " +
                "RAISED QUESTIONS ABOUT THE COST YESTERDAY AND TODAY.",
            Playability.Reason.TITLE,
        )
    }

    @Test
    fun tokenCountMustStayBetweenEighteenAndFiftyFive() {
        assertUnplayable(List(17) { "word" }.joinToString(" ") + ".", Playability.Reason.LENGTH)
        assertUnplayable(List(56) { "word" }.joinToString(" ") + ".", Playability.Reason.LENGTH)
    }
}
