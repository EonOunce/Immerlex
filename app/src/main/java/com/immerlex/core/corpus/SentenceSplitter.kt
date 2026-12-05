package com.immerlex.core.corpus

/**
 * 把一整篇正文断成句子。原则是「拿不准就合句」：只认句号 / 问号 / 叹号后面真能接上
 * 新句子的边界，分号不断句；缩写、小数、单字母缩写、括号内部一律不切。
 *
 * 每一句都过 [CorpusText.normalize]：首尾 trim、连续空白折成一个空格，其余一字不动。
 */
object SentenceSplitter {
    private val PARAGRAPH_BREAK = Regex("\\n\\s*\\n")

    fun split(raw: String): List<String> = splitParagraphs(raw).flatten()

    /**
     * 同上，但保住自然段：一项是一段，段内按句切开。
     *
     * 原文阅读页要靠它把句子重新拼回段落——`corpus_article` 里不存正文，
     * 段落号是唯一能还原版式的线索，丢了就只能整篇挤成一坨。
     */
    fun splitParagraphs(raw: String): List<List<String>> =
        raw.split(PARAGRAPH_BREAK)
            .map { paragraph -> sentencesIn(CorpusText.normalize(paragraph)).filter { it.isNotBlank() } }
            .filter { it.isNotEmpty() }

    private fun sentencesIn(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var start = 0
        var index = 0
        var quoteDepth = 0
        var parenDepth = 0
        while (index < text.length) {
            val char = text[index]
            when (char) {
                '"' -> quoteDepth = if (quoteDepth == 0) 1 else 0
                '\u201C' -> quoteDepth++
                '\u201D' -> if (quoteDepth > 0) quoteDepth--
                '(' , '[' -> parenDepth++
                ')' , ']' -> if (parenDepth > 0) parenDepth--
            }
            if (isTerminal(char) && canEndSentence(text, index, quoteDepth, parenDepth)) {
                var end = index + 1
                while (end < text.length && text[end] in QUOTE_CLOSERS) end++
                val sentence = text.substring(start, end).trim()
                if (sentence.isNotEmpty()) out += sentence
                start = end
            }
            index++
        }
        val rest = text.substring(start).trim()
        if (rest.isNotEmpty()) out += rest
        return out
    }

    private fun isTerminal(char: Char): Boolean = char == '.' || char == '!' || char == '?'

    private fun canEndSentence(text: String, index: Int, quoteDepth: Int, parenDepth: Int): Boolean {
        if (parenDepth > 0) return false
        var next = index + 1
        var closes = 0
        while (next < text.length && text[next] in QUOTE_CLOSERS) {
            if (text[next] == '"' || text[next] == '\u201D') closes++
            next++
        }
        // 引号里的句号只有紧跟着闭合引号时才认（`. "`），单独一个 `.` 仍算没说完。
        if (quoteDepth > 0 && closes == 0) return false
        if (closes > 0 && quoteDepth > closes) return false
        if (next >= text.length) return true
        if (!text[next].isWhitespace()) return false
        var after = next
        while (after < text.length && text[after].isWhitespace()) after++
        if (after >= text.length) return true
        val starter = text[after]
        if (!(starter.isUpperCase() || starter.isDigit() || starter == '"' || starter == '\u201C' ||
                starter == '(' || starter == '[')
        ) {
            return false
        }
        return text[index] != '.' || !isAbbreviation(text, index)
    }

    private val QUOTE_CLOSERS = setOf('"', '\u201D', '\u2019')

    /** 句号前那个词是不是缩写 / 姓名的首字母 / `U.S.` 那样的小段。 */
    private fun isAbbreviation(text: String, dotIndex: Int): Boolean {
        if (dotIndex > 0 && dotIndex + 1 < text.length &&
            text[dotIndex - 1].isDigit() && text[dotIndex + 1].isDigit()
        ) {
            return true
        }
        var wordStart = dotIndex
        while (wordStart > 0 && (text[wordStart - 1].isLetter() || text[wordStart - 1] == '\u2019' || text[wordStart - 1] == '\'')) {
            wordStart--
        }
        val word = text.substring(wordStart, dotIndex).lowercase()
        if (word.isEmpty()) return false
        if (word in ABBREVIATIONS) return true
        if (word.length == 1 && text[wordStart].isUpperCase()) return true
        return word.length == 1 && wordStart > 0 && text[wordStart - 1] == '.'
    }

    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "st", "jr", "sr", "vs", "etc", "eg", "ie",
        "no", "fig", "vol", "pp", "ca", "approx", "inc", "ltd", "co", "corp", "dept",
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
        "gov", "sen", "rep", "gen", "col", "capt", "lt", "sgt", "rev", "hon",
    )
}
