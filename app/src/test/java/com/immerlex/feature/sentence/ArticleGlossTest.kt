package com.immerlex.feature.sentence

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class ArticleGlossTest {

    @Test
    fun aGlossIsAppendedAfterTheWordAndTheOriginalTextIsKept() {
        val line = ArticleGloss.build("The brittle light fell on the harbour.", mapOf("brittle" to "易碎的"))
        assertEquals("The brittle\u00A0易碎的 light fell on the harbour.", line.pieces.joinToString("") { it.text })
        assertEquals("The brittle light fell on the harbour.", ArticleGloss.plainOf(line))
    }

    @Test
    fun onlyTheFirstOccurrenceInALineGetsTheGloss() {
        val line = ArticleGloss.build("brittle brittle", mapOf("brittle" to "易碎的"))
        assertEquals(1, line.pieces.count { it.gloss })
    }

    @Test
    fun anOffsetInsideTheGlossMapsBackToTheWordStart() {
        val text = "a lantern hangs"
        val line = ArticleGloss.build(text, mapOf("lantern" to "灯笼"))
        val rendered = line.pieces.joinToString("") { it.text }
        val inside = rendered.indexOf('灯')
        assertEquals(text.indexOf("lantern"), line.map[inside])
    }

    @Test
    fun wordsWithoutAGlossAreLeftUntouched() {
        val text = "a lantern hangs"
        val line = ArticleGloss.build(text, emptyMap())
        assertEquals(text, ArticleGloss.plainOf(line))
        assertTrue(line.pieces.none { it.gloss })
        assertEquals(text.indices.toList(), line.map.toList())
    }
}