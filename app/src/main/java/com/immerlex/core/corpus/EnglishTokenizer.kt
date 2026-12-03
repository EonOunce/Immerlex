package com.immerlex.core.corpus

/**
 * 一个英文 token 与它前面的原始分隔符。`raw` 逐字摘自原句（大小写、连字符、撇号都不动），
 * `surface` 只做小写，供索引与检索用。切块只按字符位置截原文，所以显示与判题永远等于原句。
 */
data class RawToken(
    val raw: String,
    val gapBefore: String,
    val start: Int,
    val end: Int,
) {
    val surface: String get() = raw.lowercase()
}

/** 分词结果：token 与它前面的 gap 拼回去必须逐字等于 [text]（[rebuild] 是这道闸门的写法）。 */
data class TokenizedSentence(
    val text: String,
    val tokens: List<RawToken>,
    val trailing: String,
) {
    fun rebuild(): String = buildString {
        tokens.forEach {
            append(it.gapBefore)
            append(it.raw)
        }
        append(trailing)
    }
}

/**
 * 只认拉丁字母、数字、`'` `’` `-`：连字符词与缩写各算一个 token，
 * 其余（标点、括号、引号、空白）一律进分隔符。中文等非拉丁字母不算 token，
 * 于是「纯英文」这一条在分词这一层就站得住。
 */
object EnglishTokenizer {
    fun tokenize(text: String): TokenizedSentence {
        val tokens = ArrayList<RawToken>()
        var cursor = 0
        var gapStart = 0
        while (cursor < text.length) {
            if (!isWordStart(text[cursor])) {
                cursor++
                continue
            }
            var end = cursor + 1
            while (end < text.length && isWordChar(text[end])) end++
            var wordEnd = end
            while (wordEnd > cursor && !isWordBodyChar(text[wordEnd - 1])) wordEnd--
            if (wordEnd > cursor) {
                tokens += RawToken(
                    raw = text.substring(cursor, wordEnd),
                    gapBefore = text.substring(gapStart, cursor),
                    start = cursor,
                    end = wordEnd,
                )
                // 被裁掉的尾部（如所有格后的孤零零撇号）留给下一个 gap，重建时才不丢字符。
                gapStart = wordEnd
            }
            cursor = end
        }
        return TokenizedSentence(text, tokens, text.substring(gapStart))
    }

    private fun isLatinLetter(char: Char): Boolean = char.isLetter() && char.code <= 0x24F

    private fun isWordStart(char: Char): Boolean = isLatinLetter(char) || char.isDigit()

    private fun isWordBodyChar(char: Char): Boolean = isLatinLetter(char) || char.isDigit()

    private fun isWordChar(char: Char): Boolean =
        isWordBodyChar(char) || char == '\'' || char == '\u2019' || char == '-'
}
