package com.immerlex.core.embed

import com.immerlex.core.ai.ChapterParser
import com.immerlex.core.ai.Density
import com.immerlex.core.ai.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportedChapterTest {

    private fun words(vararg pairs: Pair<String, String>) =
        pairs.map { ImportWord(word = it.first, zh = it.second, def = "a definition") }

    @Test
    fun normalizeFoldsLineEndingsAndBom() {
        assertEquals("第一段\n第二段", ImportedChapter.normalize("\uFEFF  第一段\r\n第二段\r\n"))
    }

    @Test
    fun sentencesKeepEveryCharacterAndTrailingClosers() {
        val paragraph = "他关上门。“走吧！”她喊道；然后，雨停了…最后一句没有标点"
        val sentences = ImportedChapter.splitSentences(paragraph)
        assertEquals(paragraph, sentences.joinToString(""))
        assertEquals("他关上门。", sentences[0])
        assertEquals("“走吧！”", sentences[1])
        assertEquals("她喊道；", sentences[2])
        assertEquals("最后一句没有标点", sentences.last())
    }

    @Test
    fun paragraphsDropBlankLinesButKeepTheirSentences() {
        val paragraphs = ImportedChapter.paragraphs("甲。乙。\n\n  \n丙！\n")
        assertEquals(2, paragraphs.size)
        assertEquals(listOf("甲。", "乙。"), paragraphs[0])
        assertEquals(listOf("丙！"), paragraphs[1])
    }

    @Test
    fun hanCountIgnoresLatinAndPunctuation() {
        assertEquals(5, ImportedChapter.hanCount("雨停了，reluctant 3 个词。"))
    }

    @Test
    fun targetWordsIsClampedByPoolAndSentences() {
        assertEquals(10, ImportedChapter.targetWords(1_000, 100, 100, Density.SPARSE))
        assertEquals(3, ImportedChapter.targetWords(10_000, 3, 100, Density.DENSE))
        assertEquals(2, ImportedChapter.targetWords(10_000, 100, 2, Density.DENSE))
        assertEquals(1, ImportedChapter.targetWords(10, 100, 100, Density.SPARSE))
    }

    @Test
    fun planHandsEveryWordOutAndCoversEverySentence() {
        val paragraphs = (1..3).map { p -> (1..50).map { s -> "第${p}段第${s}句，这里有二十来个汉字用来撑住字数。" } }
        val words = words(*Array(120) { "w$it" to "词$it" })
        val plan = ImportedChapter.plan(paragraphs, words)
        assertEquals(150, plan.sentenceCount)
        assertEquals(120, plan.wordCount)
        assertEquals(0, plan.batches.first().first)
        val covered = plan.batches.flatMap { b -> b.sentences.indices.map { b.first + it } }
        assertEquals((0 until 150).toList(), covered)
        plan.batches.forEach { assertTrue(it.words.size <= it.sentences.size) }
    }

    @Test
    fun planNeverPutsTwoWordsOnOneSentenceWhenThereIsRoom() {
        val paragraphs = listOf((1..9).map { "第$it 句。" })
        val plan = ImportedChapter.plan(paragraphs, words(*Array(4) { "w$it" to "词$it" }))
        assertEquals(4, plan.batches.single().words.size)
    }

    @Test
    fun placementsRejectUnknownWordsAndOutOfRange() {
        val picked = ImportedChapter.parsePlacements(
            "好的：{\"items\":[{\"word\":\"Reluctant\",\"at\":2},{\"word\":\"ghost\",\"at\":1},{\"word\":\"reluctant\",\"at\":3},{\"word\":\"other\",\"at\":99}]}",
            allowed = setOf("reluctant", "other"),
            size = 5,
        )
        assertEquals(mapOf("reluctant" to 1), picked)
        assertTrue(ImportedChapter.parsePlacements("没有 JSON", setOf("a"), 3).isEmpty())
    }

    @Test
    fun placeHonoursAiChoicesThenFillsTheRest() {
        val batch = EmbedBatch(
            first = 10,
            sentences = List(4) { "句子$it。" },
            words = words("alpha" to "阿尔法", "beta" to "贝塔", "gamma" to "伽马"),
        )
        val placed = ImportedChapter.place(batch, mapOf("beta" to 0, "gamma" to 0, "alpha" to 9))
        assertEquals(3, placed.size)
        assertEquals(3, placed.map { it.second.word }.toSet().size)
        assertEquals(3, placed.map { it.first }.toSet().size)
        assertTrue(placed.all { it.first in 10..13 })
        assertTrue(placed.contains(10 to batch.words[1]))
    }

    @Test
    fun buildDocRoundTripsThroughTheChapterParser() {
        val paragraphs = listOf(listOf("他关上门。", "“走吧！”", "雨停了。"))
        val words = words("reluctant" to "不情愿的", "velvet" to "天鹅绒")
        val doc = ImportedChapter.buildDoc(
            title = "雨夜",
            paragraphs = paragraphs,
            insertions = mapOf(0 to listOf(words[0]), 2 to listOf(words[1])),
        )
        val parsed = ChapterParser.parse(doc)
        requireNotNull(parsed)
        assertEquals("雨夜", parsed.title)
        assertEquals(1, parsed.paragraphs.size)
        val text = parsed.paragraphs.single().filterIsInstance<Segment.Text>().joinToString("") { it.value }
        assertEquals(paragraphs.single().joinToString(""), text)
        val embedded = parsed.paragraphs.single().filterIsInstance<Segment.Embedded>().map { it.word.lookup }
        assertEquals(listOf("reluctant", "velvet"), embedded)
        val first = parsed.paragraphs.single().first() as Segment.Text
        assertEquals("他关上门。", first.value)
        val gloss = parsed.paragraphs.single()[1] as Segment.Embedded
        assertEquals("不情愿的", gloss.word.zh)
    }
}
