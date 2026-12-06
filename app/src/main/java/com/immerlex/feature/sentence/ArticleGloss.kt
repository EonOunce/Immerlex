package com.immerlex.feature.sentence

/** 一句话渲染出来的片段：正文，或紧跟其后的浅灰小字释义。 */
data class GlossPiece(val text: String, val gloss: Boolean)

/**
 * 一行原文的渲染结果与"回到原文的偏移表"。
 * 加了浅释之后字符不再一一对应，点词时先经 [map] 折回原文偏移，查词才认得出点的哪个词。
 */
data class GlossedLine(val pieces: List<GlossPiece>, val map: IntArray)

/**
 * 行内浅释：只给不在考研大纲、也不常用的词挂一个"最常用义"，同一个词在一行里只挂第一次。
 * 释义用不换行空格接在词后，避免它被甩到下一行开头。
 */
object ArticleGloss {

    private val TOKEN = Regex("[A-Za-z][A-Za-z'-]*")

    fun build(text: String, glosses: Map<String, String>, seen: MutableSet<String> = mutableSetOf()): GlossedLine {
        val pieces = ArrayList<GlossPiece>()
        val map = ArrayList<Int>(text.length)
        var last = 0

        fun appendPlain(raw: String, sourceStart: Int) {
            if (raw.isEmpty()) return
            pieces += GlossPiece(raw, gloss = false)
            for (i in raw.indices) map += sourceStart + i
        }

        for (match in TOKEN.findAll(text)) {
            val word = match.value
            val sense = glosses[word.lowercase()]
            if (sense.isNullOrBlank() || !seen.add(word.lowercase())) continue
            val start = match.range.first
            val end = match.range.last + 1
            appendPlain(text.substring(last, end), last)
            val mark = "\u00A0$sense"
            pieces += GlossPiece(mark, gloss = true)
            repeat(mark.length) { map += start }
            last = end
        }
        appendPlain(text.substring(last), last)
        return GlossedLine(pieces, map.toIntArray())
    }

    /** 去掉浅释、按原文偏移拼回去的诊断入口（单测用来确认正文一个字没丢）。 */
    fun plainOf(line: GlossedLine): String =
        line.pieces.filterNot { it.gloss }.joinToString("") { it.text }
}