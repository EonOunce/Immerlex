package com.immerlex.core.ebook

/**
 * XHTML / KF8 标记 → 纯文本：块级标签折成换行，行内标签直接拿掉，实体折回字符。
 *
 * 只用正则、不引 HTML 解析器：这里处理的都是书自己带来的正文，不做网页抽取，
 * 需要的是"宁可少两行样式、不要吞掉正文"。脚本、样式与 `<head>` 整块丢弃。
 */
object MarkupText {

    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val INVISIBLE = Regex("<(script|style|head)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
    private val BR = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BLOCK = Regex(
        "</?(p|div|section|article|blockquote|pre|table|ul|ol|li|tr|td|th|h[1-6]|header|footer|" +
            "figure|figcaption|nav|aside|title|hr|mbp:pagebreak)\\b[^>]*>",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_TAG = Regex("<[^>]*>")
    private val SPACES = Regex("[ \\t\\u00A0\\u3000]+")
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")

    fun toText(markup: String): String {
        var text = markup.replace(COMMENT, "")
            .replace(INVISIBLE, "")
            .replace(BR, "\n")
            .replace(BLOCK, "\n")
            .replace(ANY_TAG, "")
        text = decodeEntities(text)
        val lines = text.split('\n').map { line ->
            line.replace(SPACES, " ").trim()
        }.filter { it.isNotEmpty() }
        return lines.joinToString("\n")
    }

    private fun decodeEntities(raw: String): String = ENTITY.replace(raw) { match ->
        val body = match.groupValues[1]
        when {
            body.startsWith("#x") || body.startsWith("#X") ->
                body.drop(2).toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: match.value

            body.startsWith("#") ->
                body.drop(1).toIntOrNull()?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: match.value

            else -> when (body.lowercase()) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                else -> match.value
            }
        }
    }

    /** 第一个 h1–h3 里的文字；没有就 null。EPUB 的一节常常自带章名。 */
    fun firstHeading(markup: String): String? {
        val m = Regex("<h[1-3]\\b[^>]*>([\\s\\S]*?)</h[1-3]\\s*>", RegexOption.IGNORE_CASE)
            .find(markup) ?: return null
        val text = toText(m.groupValues[1]).replace('\n', ' ').trim()
        return text.takeIf { it.isNotEmpty() && it.length <= 60 }
    }
}