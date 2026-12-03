package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceSplitterTest {
    @Test
    fun titlesAndAbbreviationsDoNotEndASentence() {
        assertEquals(
            listOf("Dr. Smith arrived at noon.", "He left early."),
            SentenceSplitter.split("Dr. Smith arrived at noon. He left early."),
        )
        assertEquals(
            listOf("Mr. and Mrs. Lee arrived.", "They stayed for tea."),
            SentenceSplitter.split("Mr. and Mrs. Lee arrived. They stayed for tea."),
        )
    }

    @Test
    fun decimalsAreNotSentenceBoundaries() {
        assertEquals(
            listOf("The machine weighed 2.5 tons.", "It moved slowly."),
            SentenceSplitter.split("The machine weighed 2.5 tons. It moved slowly."),
        )
    }

    @Test
    fun singleLetterInitialsDoNotEndASentence() {
        assertEquals(
            listOf("J. K. Rowling wrote it.", "Fans cheered."),
            SentenceSplitter.split("J. K. Rowling wrote it. Fans cheered."),
        )
    }

    @Test
    fun semicolonsNeverSplitAndParenthesesShieldTheirPeriods() {
        assertEquals(
            listOf("We waited; nobody came."),
            SentenceSplitter.split("We waited; nobody came."),
        )
        assertEquals(
            listOf("The plan (which cost a lot. We knew that.) failed."),
            SentenceSplitter.split("The plan (which cost a lot. We knew that.) failed."),
        )
    }

    @Test
    fun aPeriodInsideClosingQuotesStillEndsTheSentence() {
        assertEquals(
            listOf("He said \"the plan was bold.\"", "She disagreed."),
            SentenceSplitter.split("He said \"the plan was bold.\" She disagreed."),
        )
        assertEquals(
            listOf("\u201CWe are done.\u201D", "He walked away."),
            SentenceSplitter.split("\u201CWe are done.\u201D He walked away."),
        )
    }

    @Test
    fun questionAndExclamationMarksSplitButLowercaseAfterAPeriodDoesNot() {
        assertEquals(
            listOf("Is it ready?", "Yes!", "Off we go."),
            SentenceSplitter.split("Is it ready? Yes! Off we go."),
        )
        assertEquals(
            listOf("It costs 3. and then more."),
            SentenceSplitter.split("It costs 3. and then more."),
        )
    }

    @Test
    fun blankLinesSeparateParagraphs() {
        assertEquals(
            listOf("First line.", "Second paragraph."),
            SentenceSplitter.split("First line.\n\nSecond paragraph."),
        )
    }
}
