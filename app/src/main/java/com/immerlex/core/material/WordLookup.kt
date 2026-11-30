package com.immerlex.core.material

import com.immerlex.core.db.WordEntity
import com.immerlex.core.dict.DictEntry
import com.immerlex.core.dict.DictionarySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 素材里认得的一条短语，[zh] 只有搭配带得回来；多词词面本身没有中文。 */
data class KnownPhrase(val phrase: String, val zh: String = "")

/** 一个英文词在原文里占的字符区间：[start] 含，[end] 不含，与 Compose 的文本偏移同一套坐标。 */
internal data class EnglishToken(val start: Int, val end: Int, val lower: String)

/**
 * 已知短语的索引。键是洗过的词面（小写、空白折成一个空格），所以原文里多打几个空格
 * 或大小写不同都还认得出来。
 */
class PhraseCatalog(phrases: Collection<KnownPhrase> = emptyList()) {
    private val byKey: Map<String, KnownPhrase>

    /** 目录里最长的短语有几个词：找短语时从这么长的窗口往下试。 */
    val maxTokens: Int

    init {
        val map = LinkedHashMap<String, KnownPhrase>()
        var longest = 1
        phrases.forEach { phrase ->
            val key = normalizeSurface(phrase.phrase)
            if (key.isEmpty()) return@forEach
            val previous = map[key]
            // 同一个短语可能被两个词各收了一次：先来的中文留着，后来的只在原来空着时补上。
            map[key] = if (previous == null || (previous.zh.isBlank() && phrase.zh.isNotBlank())) {
                KnownPhrase(key, phrase.zh.trim())
            } else {
                previous
            }
            longest = maxOf(longest, englishTokens(key).size)
        }
        byKey = map
        maxTokens = longest
    }

    val isEmpty: Boolean get() = byKey.isEmpty()

    fun match(normalized: String): KnownPhrase? = byKey[normalized]

    companion object {
        val EMPTY = PhraseCatalog()
    }
}

/**
 * 把一段题干 / 正文切成英文词。中文一个字都不切——它本来就不是能查的东西，
 * 而夹在词与词之间的标点（逗号、句号、引号）会切断短语窗口：`take, measures` 不是一条搭配。
 */
internal fun englishTokens(text: String): List<EnglishToken> {
    val tokens = ArrayList<EnglishToken>()
    var i = 0
    while (i < text.length) {
        if (!text[i].isAsciiLetter()) {
            i++
            continue
        }
        val start = i
        i++
        while (i < text.length && (text[i].isAsciiLetter() || text[i].isWordJoiner())) i++
        var end = i
        // 词尾的撇号与连字符不属于这个词本身（`dogs'` 查的是 dogs）。
        while (end > start && text[end - 1].isWordJoiner()) end--
        if (end > start) tokens += EnglishToken(start, end, text.substring(start, end).lowercase())
    }
    return tokens
}

/**
 * 点在 [position] 的这个词，连同它周围能连成一条**已知短语**的那几个词一起查。
 *
 * 窗口只跨空白：中间夹着标点就断开。从最长的窗口往下试，所以 `in case of` 不会被拆成 `case of`。
 * [blocked] 是这一屏不该被揭开的词面（测验的答案）：点中它、或它是一条被挡住的多词短语的一部分，
 * 都当没点——查词不能把答案递到眼前。
 *
 * 找不到任何已知短语时退回点的那个词本身：查词本来就能查生词，短语识别只是让它多走一步。
 */
internal fun phraseQueryAt(
    text: String,
    position: Int,
    catalog: PhraseCatalog,
    blocked: Collection<String> = emptyList(),
): String? {
    val tokens = englishTokens(text)
    if (tokens.isEmpty()) return null
    val at = tokens.indexOfFirst { position >= it.start && position < it.end }
        .takeIf { it >= 0 }
        ?: tokens.indexOfFirst { position == it.end }.takeIf { it >= 0 }
        ?: return null
    val blocks = blocked.map(::normalizeSurface).filter { it.isNotEmpty() }
    if (blocks.any { covers(it, tokens, at) }) return null
    val longest = catalog.maxTokens.coerceAtLeast(1)
    for (length in longest downTo 1) {
        for (start in (at - length + 1)..at) {
            if (start < 0) continue
            val end = start + length
            if (end > tokens.size || at >= end) continue
            if (!onlyWhitespaceBetween(text, tokens, start, end)) continue
            val key = tokens.subList(start, end).joinToString(" ") { it.lower }
            if (revealsAny(key, blocks)) continue
            if (catalog.match(key) != null) return key
        }
    }
    return tokens[at].lower.takeIf { !revealsAny(it, blocks) }
}

/**
 * 一条短语里只要出现了被挡的词，就不能摆出来：挖空题的题干把那一个词挖走了，
 * 而它所属的搭配可能还在（"take ___ measures" 一半的写法），点另一半不能把答案补回来。
 */
private fun revealsAny(key: String, blocks: List<String>): Boolean {
    if (blocks.isEmpty()) return false
    if (key in blocks) return true
    val keyTokens = englishTokens(key).map { it.lower }
    return blocks.any { block ->
        val parts = englishTokens(block).map { it.lower }
        parts.isNotEmpty() && parts.size <= keyTokens.size &&
            (0..(keyTokens.size - parts.size)).any { start ->
                keyTokens.subList(start, start + parts.size) == parts
            }
    }
}

private fun covers(blocked: String, tokens: List<EnglishToken>, index: Int): Boolean {
    val parts = englishTokens(blocked)
    if (parts.isEmpty() || parts.size > tokens.size) return false
    for (start in 0..(tokens.size - parts.size)) {
        if (index < start || index >= start + parts.size) continue
        val same = parts.indices.all { tokens[start + it].lower == parts[it].lower }
        if (same) return true
    }
    return false
}

private fun onlyWhitespaceBetween(text: String, tokens: List<EnglishToken>, start: Int, end: Int): Boolean {
    for (i in start until end - 1) {
        val gap = text.substring(tokens[i].end, tokens[i + 1].start)
        if (gap.any { !it.isWhitespace() }) return false
    }
    return true
}

/** 洗词面：去首尾空白、把连续空白折成一个空格、转小写。全项目短语对照都走这一处。 */
fun normalizeSurface(raw: String): String = raw.trim().replace(WHITESPACE, " ").lowercase()

private val WHITESPACE = Regex("\\s+")

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

private fun Char.isWordJoiner(): Boolean = this == '\'' || this == '’' || this == '-'

/**
 * 一次查词的全部结果。词库、ECDICT、素材各说各的，合成一张卡：
 * 中文释义取词库 → 词典 → 短语自带的中文；英文释义取词库 → 素材 → 词典。
 *
 * [found] 为假时界面要直说"没查到"，不能弹一张空白卡。
 */
data class LookupResult(
    val query: String,
    val found: Boolean,
    val phrase: Boolean,
    val phonetic: String = "",
    val translation: String = "",
    val definition: String = "",
    val example: String = "",
    val exampleZh: String = "",
    val collocations: List<Collocation> = emptyList(),
    val confusables: List<Confusable> = emptyList(),
)

/** 三个来源怎么合：只认第一处说得清的那一句，空的往下让，不拼接、不重复。 */
internal fun mergeLookup(
    query: String,
    bank: WordEntity?,
    dict: DictEntry?,
    material: MaterialEntry?,
    phrase: KnownPhrase?,
): LookupResult {
    val translation = bank?.translation?.trim().orEmpty()
        .ifBlank { dict?.translation?.trim().orEmpty() }
        .ifBlank { phrase?.zh?.trim().orEmpty() }
    val definition = bank?.definition?.trim().orEmpty()
        .ifBlank { material?.definition?.trim().orEmpty() }
        .ifBlank { dict?.definition?.trim().orEmpty() }
    val phonetic = bank?.phonetic?.trim().orEmpty().ifBlank { dict?.phonetic?.trim().orEmpty() }
    val example = material?.example.orEmpty().trim()
    val exampleZh = material?.exampleZh.orEmpty().trim()
    val collocations = material?.collocations.orEmpty()
    val confusables = material?.confusables.orEmpty()
    return LookupResult(
        query = query,
        found = translation.isNotEmpty() || definition.isNotEmpty() || phonetic.isNotEmpty() ||
            example.isNotEmpty() || exampleZh.isNotEmpty() || collocations.isNotEmpty() || confusables.isNotEmpty(),
        phrase = query.contains(' '),
        phonetic = phonetic,
        translation = translation,
        definition = definition,
        example = example,
        exampleZh = exampleZh,
        collocations = collocations,
        confusables = confusables,
    )
}

/**
 * 查词与短语识别的唯一入口：测验题干与阅读词卡都从这里拿结果，
 * 所以"什么算一个短语""哪一面优先"只有这一份写法。
 *
 * 全离线：词库、ECDICT、素材三处本机数据，不发网络请求、不写库。
 */
class WordLookup(
    private val words: suspend (String) -> WordEntity?,
    private val dictionary: DictionarySource,
    private val material: MaterialRepository,
) {
    /** 点在 [offset] 的那个英文词该查什么：先试它所在的已知短语，认不出就查它自己。 */
    suspend fun phraseAt(text: String, offset: Int, blocked: Collection<String> = emptyList()): String? =
        withContext(Dispatchers.IO) {
            phraseQueryAt(text, offset, material.phraseCatalog(), blocked)
        }

    suspend fun lookup(query: String): LookupResult = withContext(Dispatchers.IO) {
        val clean = normalizeSurface(query)
        if (clean.isEmpty()) {
            return@withContext LookupResult(query.trim(), found = false, phrase = false)
        }
        mergeLookup(
            query = clean,
            bank = words(clean),
            dict = dictionary.lookup(clean),
            material = material.peek(clean),
            phrase = material.phraseCatalog().match(clean),
        )
    }
}