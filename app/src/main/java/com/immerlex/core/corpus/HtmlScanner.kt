package com.immerlex.core.corpus

/**
 * 一遍扫完 HTML 的正文扫描器：吐出段落，顺带把页面自己说得出标题的地方（`<h1>` / `og:title` / `<title>`）记住。
 *
 * 它**不是** HTML 解析器——只认标签名与几个属性值，遇到 `script` / `style` / `nav` 这类子树整块跳过，
 * 标签不闭合不会让它崩，只会让那一段少算。判定标准在 [ArticleExtractor]，这里只负责切。
 */
internal class Scanner(private val html: String) {

    var heading: String? = null
        private set
    var ogTitle: String? = null
        private set
    var docTitle: String? = null
        private set

    private val blocks = ArrayList<ArticleExtractor.Block>()
    private val buffer = StringBuilder()
    private val skip = ArrayList<String>()
    private val region = ArrayList<String>()
    private var regionDepth = 0
    private var blockRegion = -1
    private var headingBuffer: StringBuilder? = null
    private var titleBuffer: StringBuilder? = null

    fun run(): List<ArticleExtractor.Block> {
        var i = 0
        while (i < html.length) {
            if (html[i] != '<') {
                appendText(html[i])
                i++
                continue
            }
            if (html.startsWith("<!--", i)) {
                i = html.indexOf("-->", i + 4).let { if (it < 0) html.length else it + 3 }
                continue
            }
            if (i + 1 < html.length && (html[i + 1] == '!' || html[i + 1] == '?')) {
                i = html.indexOf('>', i).let { if (it < 0) html.length else it + 1 }
                continue
            }
            val tag = tagAt(i)
            if (tag == null) {
                // 正文里一个孤零零的 `<`（`a < b`）：丢掉它，别把后面整段当标签吞了。
                i++
                continue
            }
            onTag(tag)
            i = tag.end + 1
        }
        flush()
        return blocks
    }

    private fun appendText(char: Char) {
        if (skip.isNotEmpty()) return
        push(if (char == '\n' || char == '\r' || char == '\t' || char == '\u00A0') ' ' else char)
    }

    private fun push(char: Char) {
        if (blockRegion < 0 && !char.isWhitespace()) blockRegion = regionDepth
        buffer.append(char)
        headingBuffer?.append(char)
        titleBuffer?.append(char)
    }

    private fun flush() {
        if (buffer.isNotEmpty()) {
            val text = decode(buffer.toString()).trim()
            if (text.isNotEmpty()) blocks += ArticleExtractor.Block(text, blockRegion > 0)
        }
        buffer.setLength(0)
        blockRegion = -1
    }

    private fun onTag(tag: Tag) {
        if (tag.closing) {
            if (skip.isNotEmpty() && skip.last() == tag.name) skip.removeAt(skip.lastIndex)
            if (tag.name in BREAKS) flush()
            if (tag.name == "h1") seal(headingBuffer) { heading = it ?: heading }
            if (tag.name == "title") seal(titleBuffer) { docTitle = it }
            if (tag.name == "h1") headingBuffer = null
            if (tag.name == "title") titleBuffer = null
            if (region.isNotEmpty() && region.last() == tag.name) {
                region.removeAt(region.lastIndex)
                regionDepth--
            }
            return
        }
        if (tag.name == "meta") captureMeta(tag.attrs)
        if (skip.isNotEmpty()) return
        if (tag.name in BREAKS) flush()
        if (tag.name == "h1" && heading == null) headingBuffer = StringBuilder()
        if (tag.name == "title") titleBuffer = StringBuilder()
        if (tag.name in SKIP && !tag.selfClosing) skip.add(tag.name)
        if (!tag.selfClosing && (tag.name in REGIONS || isRegionMarked(tag.attrs))) {
            region.add(tag.name)
            regionDepth++
        }
    }

    private fun seal(builder: StringBuilder?, take: (String?) -> Unit) =
        take(builder?.let { decode(it.toString()).trim() }?.takeIf { it.isNotEmpty() })

    private fun captureMeta(attrs: String) {
        val key = (attr(attrs, "property") ?: attr(attrs, "name")).orEmpty().lowercase()
        if (key != "og:title" && key != "twitter:title" && key != "title") return
        val value = attr(attrs, "content") ?: return
        if (ogTitle == null) ogTitle = decode(value).trim()
    }

    private fun isRegionMarked(attrs: String): Boolean {
        val lower = attrs.lowercase()
        return lower.contains("role=\"main\"") || lower.contains("itemprop=\"articlebody\"") ||
            lower.contains("data-element=\"articlebody\"")
    }

    private class Tag(
        val name: String,
        val attrs: String,
        val closing: Boolean,
        val selfClosing: Boolean,
        val end: Int,
    )

    /** `html[start]` 是 `<`。属性值里可能带 `>` 与 `/`，所以引号段要跳过、自闭合只看引号外的斜杠。 */
    private fun tagAt(start: Int): Tag? {
        var i = start + 1
        val closing = i < html.length && html[i] == '/'
        if (closing) i++
        val nameStart = i
        while (i < html.length && (html[i].isLetterOrDigit() || html[i] == '-')) i++
        if (i == nameStart) return null
        val name = html.substring(nameStart, i).lowercase()
        var quote = 0.toChar()
        var slash = false
        var j = i
        while (j < html.length) {
            val c = html[j]
            if (quote != 0.toChar()) {
                if (c == quote) quote = 0.toChar()
            } else if (c == '"' || c == '\'') {
                quote = c
                slash = false
            } else if (c == '>') {
                return Tag(name, html.substring(i, j), closing, slash, j)
            } else if (c == '/') {
                slash = true
            } else if (!c.isWhitespace()) {
                slash = false
            }
            j++
        }
        return null
    }

    private fun attr(raw: String, name: String): String? {
        val lower = raw.lowercase()
        var from = 0
        while (true) {
            val at = lower.indexOf(name, from)
            if (at < 0) return null
            from = at + name.length
            if (at > 0 && !raw[at - 1].isWhitespace() && raw[at - 1] != '/') continue
            var j = from
            while (j < raw.length && raw[j].isWhitespace()) j++
            if (j >= raw.length || raw[j] != '=') continue
            j++
            while (j < raw.length && raw[j].isWhitespace()) j++
            if (j < raw.length && (raw[j] == '"' || raw[j] == '\'')) {
                val close = raw.indexOf(raw[j], j + 1)
                return if (close < 0) null else raw.substring(j + 1, close)
            }
            val stops = listOf(raw.indexOf(' ', j), raw.indexOf('=', j), raw.length).filter { it >= 0 }
            return raw.substring(j, stops.min()).takeIf { it.isNotEmpty() }
        }
    }

    private fun decode(text: String): String {
        if (!text.contains('&')) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '&') {
                out.append(c)
                i++
                continue
            }
            val semi = text.indexOf(';', i + 1)
            val body = if (semi < 0 || semi - i > 12) null else text.substring(i + 1, semi)
            val replacement = body?.let { NAMED[it.lowercase()] ?: numeric(it) }
            if (replacement == null) {
                out.append(c)
                i++
            } else {
                out.append(replacement)
                i = semi + 1
            }
        }
        return out.toString()
    }

    private fun numeric(body: String): String? {
        if (!body.startsWith("#")) return null
        val hex = body.startsWith("#x", true)
        val digits = body.substring(if (hex) 2 else 1)
        val code = digits.toIntOrNull(if (hex) 16 else 10) ?: return null
        if (code < 32 || code > 0x10FFFF || code in 0xD800..0xDFFF) return null
        return String(Character.toChars(code))
    }

    private companion object {
        val SKIP = setOf(
            "script", "style", "noscript", "template", "svg", "math", "iframe", "form",
            "button", "select", "textarea", "nav",
        )
        val BREAKS = setOf(
            "p", "div", "section", "article", "aside", "footer", "header", "ul", "ol", "li",
            "br", "tr", "table", "tbody", "thead", "h1", "h2", "h3", "h4", "h5", "h6",
            "blockquote", "figure", "figcaption", "pre", "dl", "dt", "dd", "address", "hr",
        )
        val REGIONS = setOf("article", "main")
        val NAMED = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\u0022", "apos" to "'",
            "nbsp" to " ", "shy" to "", "ndash" to "\u2013", "mdash" to "\u2014",
            "lsquo" to "\u2018", "rsquo" to "\u2019", "ldquo" to "\u201C", "rdquo" to "\u201D",
            "hellip" to "\u2026", "middot" to "\u00B7", "bull" to "\u2022", "deg" to "\u00B0",
            "laquo" to "\u00AB", "raquo" to "\u00BB", "eacute" to "\u00E9",
        )
    }
}
