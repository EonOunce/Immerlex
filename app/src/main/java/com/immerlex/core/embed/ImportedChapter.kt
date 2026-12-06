package com.immerlex.core.embed

import com.immerlex.core.ai.ChapterDoc
import com.immerlex.core.ai.Density
import com.immerlex.core.ai.RawSegment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 导入时按句子边界插进去的那个词：来自词库，只带渲染与词卡要用的那几样。 */
data class ImportWord(
    /** 词库里的行 id；旧的一次性导入用不到，默认 0。 */
    val id: Long = 0,
    val word: String,
    val zh: String,
    val ipa: String = "",
    val def: String = "",
    val state: String = "new",
)

/** 一批要问一次插入点的句子；[first] 是这批第一句在全篇里的序号（从 0 数）。 */
data class EmbedBatch(
    val first: Int,
    val sentences: List<String>,
    val words: List<ImportWord>,
)

data class ImportPlan(
    val paragraphs: List<List<String>>,
    val batches: List<EmbedBatch>,
) {
    val sentenceCount: Int get() = paragraphs.sumOf { it.size }
    val wordCount: Int get() = batches.sumOf { it.words.size }
}

/**
 * 中文小说导入的纯逻辑：切句、分批、插词位置、拼成阅读页认的那份 ChapterDoc JSON。
 *
 * 唯一的硬约束是**原文一字不改**——中文没有词边界，往句中插英文会破坏句子，
 * 所以插入点只落在句末（后引号、句号之后）。切出来的句子首尾相接与原文逐字相同，
 * [buildDoc] 只是把「句子 → 若干词」展开成 `text` / `w` 两种段。
 */
object ImportedChapter {
    /** 一次导入的上限：再长就该拆成几篇，而不是让一次请求跑几分钟。 */
    const val MAX_HAN = 30_000
    const val MIN_HAN = 100

    /** 分批尺度：一批约一千二汉字或四十句就切，模型读得完、花得起一次调用。 */
    private const val BATCH_HAN = 1_200
    private const val BATCH_SENTENCES = 40

    /** 一篇最多问几批：超出就整篇退回本地均匀分布，不出现"前几段是 AI 挑的、后面是凑的"。 */
    const val MAX_AI_BATCHES = 12

    private val json = Json { explicitNulls = false }

    private val terminators = charArrayOf('。', '！', '？', '!', '?', '…', '；', ';')
    private val closers = charArrayOf('”', '’', '」', '』', '）', ')', '】', '…', '"', '\'')

    fun normalize(raw: String): String =
        raw.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').trim()

    fun isHan(c: Char): Boolean = c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF'

    fun hanCount(text: String): Int = text.count { isHan(it) }

    /** 一行一段、空行不算；段内再切成句。每段拆回来的句子拼起来就是这一段。 */
    fun paragraphs(text: String): List<List<String>> =
        text.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { splitSentences(it) }
            .filter { it.isNotEmpty() }

    fun splitSentences(paragraph: String): List<String> {
        if (paragraph.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < paragraph.length) {
            if (paragraph[i] in terminators) {
                var end = i + 1
                while (end < paragraph.length && paragraph[end] in closers) end++
                out += paragraph.substring(start, end)
                start = end
                i = end
            } else {
                i++
            }
        }
        if (start < paragraph.length) out += paragraph.substring(start)
        return out
    }

    /** 这个词数按所选密度的下限算，再被词库与句子数两头压住：一句最多插一个词。 */
    fun targetWords(han: Int, poolSize: Int, sentenceCount: Int, density: Density): Int =
        (han * density.minPerKilo / 1000)
            .coerceAtLeast(1)
            .coerceAtMost(poolSize)
            .coerceAtMost(sentenceCount)

    /** 把词按各批的汉字量分下去，再切成一批批待问的句子。 */
    fun plan(paragraphs: List<List<String>>, words: List<ImportWord>): ImportPlan {
        val sentences = paragraphs.flatten()
        val ranges = batchRanges(sentences)
        val weights = ranges.map { r -> sentences.subList(r.first, r.last + 1).sumOf { hanCount(it) } }
        val caps = ranges.map { it.last - it.first + 1 }
        val shares = shares(weights, caps, words.size)
        var offset = 0
        val batches = ranges.mapIndexed { index, range ->
            val share = shares[index]
            val slice = words.subList(offset, (offset + share).coerceAtMost(words.size))
            offset += share
            EmbedBatch(
                first = range.first,
                sentences = sentences.subList(range.first, range.last + 1),
                words = slice,
            )
        }
        return ImportPlan(paragraphs, batches)
    }

    private fun batchRanges(sentences: List<String>): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        var han = 0
        sentences.forEachIndexed { index, sentence ->
            han += hanCount(sentence)
            val full = han >= BATCH_HAN || index - start + 1 >= BATCH_SENTENCES
            if (full) {
                out += start..index
                start = index + 1
                han = 0
            }
        }
        if (start < sentences.size) out += start..sentences.lastIndex
        return out
    }

    /** 最大余数法分名额；某一批的句子不够多时把溢出的词让给还装得下的批次。 */
    private fun shares(weights: List<Int>, caps: List<Int>, total: Int): List<Int> {
        if (weights.isEmpty()) return emptyList()
        val out = MutableList(weights.size) { 0 }
        var left = total.coerceAtMost(caps.sum())
        val sum = weights.sum().coerceAtLeast(1)
        val exact = weights.map { it.toDouble() * left / sum }
        exact.forEachIndexed { i, e -> out[i] = minOf(e.toInt(), caps[i]) }
        left -= out.sum()
        val order = weights.indices.sortedByDescending { exact[it] - out[it] }
        var guard = caps.sum() + 1
        var k = 0
        while (left > 0 && guard-- > 0) {
            val i = order[k % order.size]
            if (out[i] < caps[i]) {
                out[i] += 1
                left -= 1
            }
            k++
        }
        return out
    }

    /** 本地兜底：把这一批的词均匀摊在句子上，一句一个。 */
    fun fallbackSpots(sentenceCount: Int, wordCount: Int): List<Int> {
        if (sentenceCount <= 0 || wordCount <= 0) return emptyList()
        return List(wordCount) { i ->
            minOf(sentenceCount - 1, ((i + 0.5) * sentenceCount / wordCount).toInt())
        }
    }

    /**
     * 把 AI 给的位置与本地的兜底合成一份「全篇第几句 → 那几个词」。
     * AI 只认本批的词、只认本批的句子，重复的词与越界的位置一律当没给过。
     */
    fun place(batch: EmbedBatch, picked: Map<String, Int>): List<Pair<Int, ImportWord>> {
        if (batch.sentences.isEmpty() || batch.words.isEmpty()) return emptyList()
        val used = mutableSetOf<Int>()
        val placed = mutableListOf<Pair<Int, ImportWord>>()
        batch.words.forEach { word ->
            val at = picked[word.word.lowercase()]
            if (at != null && at in batch.sentences.indices && used.add(at)) {
                placed += (batch.first + at) to word
            }
        }
        val placedWords = placed.map { it.second.word }.toSet()
        val spare = fallbackSpots(batch.sentences.size, batch.words.size)
            .filterNot { it in used }
            .toMutableList()
        batch.words.filterNot { it.word in placedWords }.forEach { word ->
            val at = if (spare.isNotEmpty()) spare.removeAt(0) else batch.sentences.lastIndex
            used += at
            placed += (batch.first + at) to word
        }
        return placed
    }

    fun parsePlacements(raw: String, allowed: Set<String>, size: Int): Map<String, Int> {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyMap()
        val body = runCatching {
            json.parseToJsonElement(raw.substring(start, end + 1)).jsonObject
        }.getOrNull() ?: return emptyMap()
        val items = runCatching { body["items"]?.jsonArray }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, Int>()
        items.forEach { item ->
            val obj = runCatching { item.jsonObject }.getOrNull() ?: return@forEach
            val word = runCatching { obj["word"]?.jsonPrimitive?.content?.trim()?.lowercase() }
                .getOrNull() ?: return@forEach
            val at = runCatching { obj["at"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: return@forEach
            if (word in allowed && at != null && at in 1..size && word !in out) {
                out[word] = at - 1
            }
        }
        return out
    }

    /** 原文的每个字符都落在一个 `t` 段里；词段只追加在句末，不吞掉任何原文。 */
    fun buildDoc(
        title: String,
        paragraphs: List<List<String>>,
        insertions: Map<Int, List<ImportWord>>,
    ): String {
        var index = -1
        val doc = ChapterDoc(
            title = title,
            paragraphs = paragraphs.map { sentences ->
                sentences.flatMap { sentence ->
                    index += 1
                    val segments = mutableListOf(RawSegment(k = "t", v = sentence))
                    insertions[index]?.forEach { word ->
                        segments += RawSegment(
                            k = "w",
                            en = word.word,
                            zh = word.zh,
                            ipa = word.ipa,
                            def = word.def,
                            st = word.state,
                        )
                    }
                    segments
                }
            },
        )
        return json.encodeToString(ChapterDoc.serializer(), doc)
    }
}
