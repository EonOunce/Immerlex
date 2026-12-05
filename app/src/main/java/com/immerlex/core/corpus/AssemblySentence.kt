package com.immerlex.core.corpus

/**
 * 把选中的词块拼成一句读得通的英文。
 *
 * 切块只截 token 本身，逗号与分号留在块与块之间的缝里（`RuleChunker`），句首的引号、句尾的句号
 * 更是落在所有块外面。所以拿空格直接 join 会拼出一句缺标点的英文，看着就不是一句话。
 * 这里按原文把每一处零头找回来：相邻两块在原文里也紧挨着就照抄中间那段，
 * 于是顺序全对时拼出来的就是原句本身；乱放时块与块之间只留一个空格，照样读得通。
 */
object AssemblySentence {
    const val BLANK = " "

    /** 拼出来那一句，连带每一块落在结果里的字符区间——界面点哪一个词都要知道撤的是哪一块。 */
    fun assemble(board: AssemblyBoard, original: String, picked: List<Int>): Assembled {
        val texts = board.correctTexts()
        val starts = locate(original, texts)
        val builder = StringBuilder()
        val pieces = ArrayList<Piece>(picked.size)
        var previous: Int? = null
        for (id in picked) {
            val text = board.cardOf(id)?.text ?: continue
            if (previous == null) {
                if (starts != null && id == 0) builder.append(original.substring(0, starts[0]).collapse())
            } else {
                builder.append(between(original, starts, texts, previous, id))
            }
            pieces += Piece(id, builder.length, builder.length + text.length)
            builder.append(text)
            previous = id
        }
        val last = previous
        if (starts != null && last != null && last == texts.size - 1) {
            builder.append(original.substring(starts[last] + texts[last].length).collapse())
        }
        return Assembled(builder.toString(), pieces)
    }

    /** 相邻两块在原文里也紧挨着，就照抄中间那段（逗号、分号就在这儿）；否则只留一个空格。 */
    private fun between(
        original: String,
        starts: List<Int>?,
        texts: List<String>,
        previous: Int,
        next: Int,
    ): String {
        if (starts == null || next != previous + 1 || next >= starts.size) return BLANK
        val gap = original.substring(starts[previous] + texts[previous].length, starts[next])
        return gap.collapse().ifBlank { BLANK }
    }

    /** 按原文顺序走一遍找每一块的落点：块面本来就是从这句截出来的，必然找得到；找不到就当对不上。 */
    private fun locate(original: String, texts: List<String>): List<Int>? {
        val out = ArrayList<Int>(texts.size)
        var cursor = 0
        for (text in texts) {
            val at = original.indexOf(text, cursor)
            if (at < 0) return null
            out += at
            cursor = at + text.length
        }
        return out
    }

    /** 原文里的换行与连续空白折成一个空格：拼出来的那句要能排成一行。 */
    private fun String.collapse(): String = WHITESPACE.replace(this, BLANK)

    private val WHITESPACE = Regex("\\s+")
}

/** 拼出来那一句，与它的每一块。 */
data class Assembled(val text: String, val pieces: List<Piece>) {
    /** 第 [offset] 个字符落在哪一块上（点它就撤这块）；块之间的标点不算。 */
    fun pieceAt(offset: Int): Piece? = pieces.firstOrNull { offset in it.start until it.end }
}

/** 拼出来那一句里的一块：块 id 与它在 [Assembled.text] 里的起止。 */
data class Piece(val id: Int, val start: Int, val end: Int)
