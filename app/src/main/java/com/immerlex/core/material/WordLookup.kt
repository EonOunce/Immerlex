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

/** 查词只需要素材的两件事。抽成接口，整条查词路径才能在 JVM 单测里跑而不必起一个 Room 库。 */
interface MaterialSource {
    suspend fun peek(word: String): MaterialEntry?

    suspend fun phraseCatalog(): PhraseCatalog
}

/**
 * 一个英文词的规则变形还原：复数 / 第三人称单数、过去式与过去分词、现在分词、
 * 比较级与最高级、-ly 副词，外加一张常见不规则表。
 *
 * 这里只给候选，[WordLookup] 会逐个去本机数据里试，试到了才用——所以宁可多给几个错的，
 * 也不会把 `intervals` 认成别的什么。多词短语与连字符词不在这里处理。
 */
internal fun lemmaCandidates(word: String): List<String> {
    if (word.length < 3 || word.any { it.isWhitespace() || it == '-' }) return emptyList()
    val out = LinkedHashSet<String>()
    fun offer(candidate: String) {
        if (candidate.length >= 2 && candidate != word) out += candidate
    }

    fun stems(stem: String) {
        if (stem.isEmpty()) return
        offer(stem)
        offer(stem + "e")
        // stopped → stop / running → run：去掉 -ed / -ing 后双写的辅音要还回去一个。
        if (stem.length >= 2 && stem.last() == stem[stem.length - 2]) offer(stem.dropLast(1))
    }

    IRREGULAR_LEMMAS[word]?.forEach(::offer)
    when {
        word.endsWith("ies") && word.length > 4 -> offer(word.dropLast(3) + "y")
        word.endsWith("ves") && word.length > 4 -> {
            offer(word.dropLast(3) + "f")
            offer(word.dropLast(3) + "fe")
        }
        // 先试只去一个 s（likes → like / uses → use），再去两个（boxes → box）。
        word.endsWith("es") && word.length > 3 -> {
            offer(word.dropLast(1))
            offer(word.dropLast(2))
        }
        word.endsWith("s") && !word.endsWith("ss") && word.length > 3 -> offer(word.dropLast(1))
    }
    if (word.endsWith("ied") && word.length > 4) offer(word.dropLast(3) + "y")
    if (word.endsWith("ed") && word.length > 3) stems(word.dropLast(2))
    if (word.endsWith("ying") && word.length > 4) offer(word.dropLast(4) + "ie")
    if (word.endsWith("ing") && word.length > 4) stems(word.dropLast(3))
    if (word.endsWith("iest") && word.length > 5) offer(word.dropLast(4) + "y")
    if (word.endsWith("ier") && word.length > 4) offer(word.dropLast(3) + "y")
    if (word.endsWith("est") && word.length > 4) stems(word.dropLast(3))
    if (word.endsWith("er") && word.length > 3) stems(word.dropLast(2))
    if (word.endsWith("ily") && word.length > 4) offer(word.dropLast(3) + "y")
    if (word.endsWith("ly") && word.length > 3) offer(word.dropLast(2))
    return out.toList()
}

private val IRREGULAR_LEMMAS: Map<String, List<String>> = mapOf(
    "am" to listOf("be"), "is" to listOf("be"), "are" to listOf("be"),
    "was" to listOf("be"), "were" to listOf("be"), "been" to listOf("be"), "being" to listOf("be"),
    "has" to listOf("have"), "had" to listOf("have"),
    "does" to listOf("do"), "did" to listOf("do"), "done" to listOf("do"),
    "went" to listOf("go"), "gone" to listOf("go"),
    "said" to listOf("say"),
    "made" to listOf("make"),
    "took" to listOf("take"), "taken" to listOf("take"),
    "got" to listOf("get"), "gotten" to listOf("get"),
    "came" to listOf("come"),
    "saw" to listOf("see"), "seen" to listOf("see"),
    "knew" to listOf("know"), "known" to listOf("know"),
    "thought" to listOf("think"),
    "bought" to listOf("buy"),
    "brought" to listOf("bring"),
    "found" to listOf("find"),
    "felt" to listOf("feel"),
    "left" to listOf("leave"),
    "kept" to listOf("keep"),
    "held" to listOf("hold"),
    "stood" to listOf("stand"),
    "ran" to listOf("run"),
    "children" to listOf("child"),
    "men" to listOf("man"), "women" to listOf("woman"),
    "feet" to listOf("foot"), "teeth" to listOf("tooth"),
    "mice" to listOf("mouse"), "geese" to listOf("goose"),
    "better" to listOf("good"), "best" to listOf("good"),
    "worse" to listOf("bad"), "worst" to listOf("bad"),
    "written" to listOf("write"), "spoken" to listOf("speak"), "broken" to listOf("break"),
    "chosen" to listOf("choose"), "frozen" to listOf("freeze"), "driven" to listOf("drive"),
    "given" to listOf("give"), "eaten" to listOf("eat"), "fallen" to listOf("fall"),
    "forgotten" to listOf("forget"), "hidden" to listOf("hide"), "risen" to listOf("rise"),
    "shaken" to listOf("shake"), "woken" to listOf("wake"),
)

/**
 * 带连字符的词先按整体查；查不到就试把它当空格短语、去掉连字符、再取最后一个成分
 * （two-year → year、well-known → known）。同样只给候选，[WordLookup] 试到了才用。
 */
internal fun hyphenCandidates(word: String): List<String> {
    if (word.length < 3 || !word.contains('-')) return emptyList()
    val out = LinkedHashSet<String>()
    fun offer(candidate: String) {
        val clean = normalizeSurface(candidate)
        if (clean.length >= 2 && clean != word) out += clean
    }
    offer(word.replace('-', ' '))
    offer(word.replace("-", ""))
    word.split('-').filter { it.isNotBlank() }.lastOrNull()?.let(::offer)
    return out.toList()
}

/**
 * 查词与短语识别的唯一入口：测验题干与阅读词卡都从这里拿结果，
 * 所以"什么算一个短语""哪一面优先""变形词怎么还原"只有这一份写法。
 *
 * 先查原样；查不到再按词形还原（intervals / worked / making）与连字符拆分
 * （two-year → year）逐个试本机数据。全离线：词库、ECDICT、素材三处本机数据，
 * 不发网络请求、不写库。
 */
class WordLookup(
    private val words: suspend (String) -> WordEntity?,
    private val dictionary: DictionarySource,
    private val material: MaterialSource,
) {
    /** 点在 [offset] 的那个英文词该查什么：先试它所在的已知短语，认不出就查它自己。 */
    suspend fun phraseAt(text: String, offset: Int, blocked: Collection<String> = emptyList()): String? =
        withContext(Dispatchers.IO) {
            phraseQueryAt(text, offset, material.phraseCatalog(), blocked)
        }

    /** 一个词面该按哪几个形状去本机数据里找：原样 → 词形还原 → 连字符拆分。行内浅释也走这一份。 */
    fun candidatesOf(query: String): List<String> {
        val clean = normalizeSurface(query)
        if (clean.isEmpty()) return emptyList()
        return (listOf(clean) + lemmaCandidates(clean) + hyphenCandidates(clean)).distinct()
    }

    suspend fun lookup(query: String): LookupResult = withContext(Dispatchers.IO) {
        val clean = normalizeSurface(query)
        if (clean.isEmpty()) {
            return@withContext LookupResult(query.trim(), found = false, phrase = false)
        }
        val exact = gather(clean)
        if (exact.found) return@withContext exact
        val tried = LinkedHashSet<String>().apply { add(clean) }
        for (candidate in lemmaCandidates(clean) + hyphenCandidates(clean)) {
            if (!tried.add(candidate)) continue
            val hit = gather(candidate)
            if (hit.found) return@withContext hit.copy(query = clean)
        }
        exact
    }

    private suspend fun gather(key: String): LookupResult = mergeLookup(
        query = key,
        bank = words(key),
        dict = dictionary.lookup(key),
        material = material.peek(key),
        phrase = material.phraseCatalog().match(key),
    )
}