package com.immerlex.core.ebook

/**
 * 把一整段中文正文切成"节"：先按章名切（第 X 章 / 序章 / Chapter N…），
 * 没有章名或一章太长时按段落攒成约四千字一块。原文一个字不改，
 * 章名那一行也留在正文里——它本来就是书的一部分。
 */
object TextSections {
    const val CHUNK_HAN = 4_000
    const val MAX_SECTION_HAN = 6_000
    const val MIN_SECTION_HAN = 20

    private val HEADING = Regex(
        "^\\s*(第[0-9一二三四五六七八九十百千万零〇两]{1,10}[章节卷回部篇集]|序章|楔子|引子|尾声|后记|番外)" +
            "([\\s　:：·.、].{0,40})?\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val HEADING_EN = Regex("^\\s*(chapter\\s+\\d+|chapter\\s+[ivxlcdm]{1,8})\\b.{0,40}$", RegexOption.IGNORE_CASE)

    fun isHan(c: Char): Boolean = c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF'

    fun hanCount(text: String): Int = text.count { isHan(it) }

    private fun isHeading(line: String): Boolean {
        if (line.length > 60 || line.contains('。')) return false
        return HEADING.matches(line) || HEADING_EN.matches(line)
    }

    fun split(text: String, fallbackTitle: String): List<BookSection> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty()) return emptyList()
        val lines = normalized.split('\n').map { it.trimEnd() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()

        val groups = ArrayList<Pair<String, MutableList<String>>>()
        var title = fallbackTitle.ifBlank { "正文" }
        var body = ArrayList<String>()
        fun flush() {
            if (body.isNotEmpty()) {
                groups += title to body
                body = ArrayList()
            }
        }
        for (line in lines) {
            if (isHeading(line.trim())) {
                flush()
                // 章名本身变成这一节的标题；正文里不再重复写一遍（原文的字符都还在，只是搬到了标题上）。
                title = line.trim().take(60)
                continue
            }
            body += line
        }
        flush()

        val sections = ArrayList<BookSection>()
        for ((groupTitle, groupLines) in groups) {
            val han = groupLines.sumOf { hanCount(it) }
            if (han <= MAX_SECTION_HAN) {
                sections += BookSection(groupTitle, groupLines.joinToString("\n"))
            } else {
                sections += chunk(groupTitle, groupLines)
            }
        }
        val kept = sections.filter { hanCount(it.text) >= MIN_SECTION_HAN }
        // 一节都没有 20 个汉字（例如整本是英文）时不再按中文门槛筛：解析层会把这种书拒掉，
        // 但真书回归测试要能看到全文，不能只看第一节。
        return if (kept.isEmpty()) sections else kept
    }

    /** 一章太长：按行攒到 [CHUNK_HAN] 就断一节；单行超长时在行内硬断。 */
    private fun chunk(title: String, lines: List<String>): List<BookSection> {
        val out = ArrayList<BookSection>()
        var buffer = ArrayList<String>()
        var han = 0
        fun flush() {
            if (buffer.isNotEmpty()) {
                out += BookSection(if (out.isEmpty()) title else "$title（${out.size + 1}）", buffer.joinToString("\n"))
                buffer = ArrayList()
                han = 0
            }
        }
        for (line in lines) {
            var rest = line
            while (hanCount(rest) > CHUNK_HAN) {
                val cut = hardCut(rest, CHUNK_HAN)
                buffer += cut
                flush()
                rest = rest.substring(cut.length)
            }
            if (han + hanCount(rest) > CHUNK_HAN) flush()
            buffer += rest
            han += hanCount(rest)
        }
        flush()
        return out
    }

    /** 按汉字数截一小段；截到哪算哪，不做语义判断（只是防止一整行把一节撑爆）。 */
    private fun hardCut(line: String, limit: Int): String {
        var han = 0
        var i = 0
        while (i < line.length) {
            if (isHan(line[i])) han++
            i++
            if (han >= limit) break
        }
        return line.substring(0, i)
    }

    /** 文件名的书名部分：去掉目录与扩展名。 */
    fun titleOf(fileName: String): String =
        fileName.substringAfterLast('/').substringBeforeLast('.', fileName).trim()
}