package com.immerlex.core.corpus

/**
 * 一篇网页正文的抽取结果。拿不准就给出 `Empty` / `NotHtml`，让上层拒绝导入——
 * 导航、广告、相关阅读一旦被切成句子，就再也分不清它们和外刊正文。
 */
sealed interface Extraction {
    data class Body(val title: String, val paragraphs: List<String>) : Extraction
    data object NotHtml : Extraction
    data object Empty : Extraction
}

/**
 * 只靠一遍线性扫描认正文：`article` / `main` 这类明确容器里的段落优先，
 * 没有容器才退回整篇，并且每一段都要同时过长度、终止标点与字母占比三道闸门。
 *
 * 不引 HTML 解析器、不执行脚本、不跟跳转——输入是字节与 Content-Type，所以整件事可在 JVM 里测。
 */
object ArticleExtractor {
    private const val MIN_PARAGRAPHS = 4
    private const val MIN_WORDS = 6
    private const val MIN_AVERAGE_WORDS = 10
    private const val MIN_LETTER_RATIO = 0.65f
    private const val MAX_TITLE_CHARS = 120

    fun extract(bytes: ByteArray, contentType: String = ""): Extraction {
        if (bytes.isEmpty()) return Extraction.Empty
        if (!looksLikeHtml(bytes, contentType)) return Extraction.NotHtml
        val html = bytes.toString(Charsets.UTF_8)
        val scanner = Scanner(html)
        val blocks = scanner.run()
        val inRegion = blocks.filter { it.inRegion }
        val source = if (inRegion.size >= MIN_PARAGRAPHS) inRegion else blocks
        val kept = source.map { it.text }.filter { isArticleParagraph(it) }
        if (kept.size < MIN_PARAGRAPHS) return Extraction.Empty
        if (kept.sumOf { countWords(it) } / kept.size < MIN_AVERAGE_WORDS) return Extraction.Empty
        return Extraction.Body(titleOf(scanner), kept)
    }

    /** PDF、图片、视频页与 JSON 在这一句就被挡掉，不必往下切。 */
    private fun looksLikeHtml(bytes: ByteArray, contentType: String): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1).lowercase()
        if (head.startsWith("%pdf-")) return false
        if (bytes.copyOf(minOf(bytes.size, 1024)).contains(0.toByte())) return false
        val type = contentType.lowercase()
        if (type.contains("html")) return true
        if (type.isNotBlank()) return false
        return head.contains("<html") || head.contains("<!doctype html") ||
            head.contains("<body") || head.contains("<p ") || head.contains("<div")
    }

    /** 一段话像不像正文：够长、说完了一句话、主体是拉丁字母、没有中日韩。 */
    internal fun isArticleParagraph(text: String): Boolean {
        if (text.isBlank()) return false
        if (countWords(text) < MIN_WORDS) return false
        if (text.none { it == '.' || it == '!' || it == '?' }) return false
        if (CJK.containsMatchIn(text)) return false
        val letters = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        val dense = text.count { !it.isWhitespace() }
        if (dense == 0) return false
        return letters.toFloat() / dense >= MIN_LETTER_RATIO
    }

    internal fun countWords(text: String): Int = WORD.findAll(text).count()

    /** 标题只从页面自己说得出名字的地方取：正文里的 `<h1>` → `og:title` → `<title>`。 */
    private fun titleOf(scanner: Scanner): String {
        val raw = scanner.heading.orBlank() ?: scanner.ogTitle.orBlank() ?: scanner.docTitle.orBlank() ?: return ""
        val cut = raw.indexOfFirst { it == '|' || it == '\u2013' || it == '\u2014' }
        val title = CorpusText.normalize(if (cut > 3) raw.substring(0, cut) else raw)
        return if (title.length <= MAX_TITLE_CHARS) title else title.substring(0, MAX_TITLE_CHARS).trimEnd()
    }

    private fun String?.orBlank(): String? = this?.takeIf { it.isNotBlank() }

    private val CJK = Regex("[\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF]")
    private val WORD = Regex("[A-Za-z][A-Za-z'\u2019-]*")

    /** 一段文本，以及它落没落在 `article` / `main` 里面。 */
    internal data class Block(val text: String, val inRegion: Boolean)
}
