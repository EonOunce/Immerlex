package com.immerlex.core.material

import com.immerlex.core.db.WordEntity
import com.immerlex.core.dict.DictEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordLookupTest {

    private val catalog = PhraseCatalog(
        listOf(
            KnownPhrase("take measures", "采取措施"),
            KnownPhrase("in case of", "万一"),
            KnownPhrase("in case", "以防"),
        ),
    )

    private fun tapAt(text: String, word: String, occurrence: Int = 0): Int {
        var seen = -1
        var from = 0
        while (true) {
            val at = text.indexOf(word, from, ignoreCase = true)
            if (at < 0) error("没有第 $occurrence 个 $word")
            seen += 1
            if (seen == occurrence) return at + word.length / 2
            from = at + word.length
        }
    }

    @Test
    fun aTapInsideAPhraseResolvesTheWholePhrase() {
        val text = "We must take measures now."
        val query = phraseQueryAt(text, tapAt(text, "measures"), catalog)
        assertEquals("take measures", query)
    }

    @Test
    fun theLongestKnownPhraseWins() {
        val text = "In case of fire, leave."
        val query = phraseQueryAt(text, tapAt(text, "case"), catalog)
        assertEquals("in case of", query)
    }

    @Test
    fun caseAndSpacingOfTheSourceDoNotMatter() {
        val text = "Take   MEASURES early."
        val query = phraseQueryAt(text, tapAt(text, "MEASURES"), catalog)
        assertEquals("take measures", query)
    }

    @Test
    fun punctuationBetweenWordsBreaksTheWindow() {
        val text = "Take, measures now."
        val query = phraseQueryAt(text, tapAt(text, "measures"), catalog)
        assertEquals("measures", query)
    }

    @Test
    fun tappingTheRightHalfOfTheLastLetterStillHitsTheWord() {
        val text = "take measures"
        val end = text.indexOf("take") + "take".length
        assertEquals("take measures", phraseQueryAt(text, end, catalog))
    }

    @Test
    fun theBlockedWordItselfCannotBeLookedUp() {
        val text = "We must take measures now."
        assertNull(phraseQueryAt(text, tapAt(text, "measures"), catalog, listOf("measures")))
    }

    @Test
    fun aPhraseThatContainsTheBlockedWordIsNotOffered() {
        val text = "We must take measures now."
        // 挖空那句里答案那半句还在时，点 "take" 不能把 "take measures" 整条补回来。
        assertEquals("take", phraseQueryAt(text, tapAt(text, "take"), catalog, listOf("measures")))
    }

    @Test
    fun anUnknownPhraseFallsBackToTheWordItself() {
        val text = "A reluctant smile."
        assertEquals("reluctant", phraseQueryAt(text, tapAt(text, "reluctant"), catalog))
    }

    @Test
    fun aTapOnChineseOrBlankResolvesNothing() {
        assertNull(phraseQueryAt("   。", 1, catalog))
        assertNull(phraseQueryAt("", 0, catalog))
    }

    @Test
    fun tokenizingKeepsInnerApostrophesAndHyphensButNotTrailingOnes() {
        val tokens = englishTokens("Don't dogs' well-known")
        assertEquals(listOf("don't", "dogs", "well-known"), tokens.map { it.lower })
    }

    @Test
    fun theCatalogNormalizesAndKeepsTheFirstRichGloss() {
        val merged = PhraseCatalog(
            listOf(
                KnownPhrase("Take  Measures"),
                KnownPhrase("take measures", "采取措施"),
                KnownPhrase("take measures", "另一个中文"),
            ),
        )
        val hit = merged.match("take measures")
        assertEquals("采取措施", hit?.zh)
        assertEquals(2, merged.maxTokens)
        assertFalse(merged.isEmpty)
        assertTrue(PhraseCatalog.EMPTY.isEmpty)
    }

    @Test
    fun theBankTranslationComesFirstThenTheDictionaryThenThePhrase() {
        val bank = WordEntity(word = "take measures", translation = "采取行动", source = "test", createdAtSec = 0)
        val dict = DictEntry("take measures", "/x/", "词典释义", "to act")
        val phrase = KnownPhrase("take measures", "短语中文")
        assertEquals("采取行动", mergeLookup("take measures", bank, dict, null, phrase).translation)

        val noBank = mergeLookup("take measures", null, dict, null, phrase)
        assertEquals("词典释义", noBank.translation)
        assertEquals("to act", noBank.definition)

        assertEquals("短语中文", mergeLookup("take measures", null, null, null, phrase).translation)
    }

    @Test
    fun anEnglishDefinitionFallsBackFromBankToMaterialToDictionary() {
        val bank = WordEntity(word = "lantern", definition = "bank def", source = "test", createdAtSec = 0)
        val material = MaterialEntry(word = "lantern", definition = "material def")
        val dict = DictEntry("lantern", "", "灯笼", "dict def")
        assertEquals("bank def", mergeLookup("lantern", bank, dict, material, null).definition)
        assertEquals("material def", mergeLookup("lantern", null, dict, material, null).definition)
        assertEquals("dict def", mergeLookup("lantern", null, dict, null, null).definition)
    }

    @Test
    fun examplesAndCollocationsComeFromTheMaterial() {
        val material = MaterialEntry(
            word = "harbour",
            example = "The boat returned to the harbour.",
            exampleZh = "船回到了港湾。",
            collocations = listOf(Collocation("harbour wall", "防波堤")),
            confusables = listOf(Confusable("harvest", "收获")),
        )
        val result = mergeLookup("harbour", null, null, material, null)
        assertTrue(result.found)
        assertEquals("The boat returned to the harbour.", result.example)
        assertEquals(listOf(Collocation("harbour wall", "防波堤")), result.collocations)
        assertEquals(listOf(Confusable("harvest", "收获")), result.confusables)
        assertFalse(result.phrase)
    }

    @Test
    fun nothingAnywhereIsReportedAsNotFoundInsteadOfABlankCard() {
        val result = mergeLookup("zzqx", null, null, null, null)
        assertFalse(result.found)
        assertEquals("zzqx", result.query)
        assertFalse(result.phrase)
    }
}