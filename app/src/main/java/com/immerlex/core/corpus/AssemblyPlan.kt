package com.immerlex.core.corpus

/**
 * 池里一张块。正确块 id 是它在原文里的序号；干扰块 id 从 [AssemblyPlan.DECOY_BASE] 起。
 * `preset` = 这一块已经预先放进答案（多提示档），候选池里不再出现。
 */
data class AssemblyCard(val id: Int, val text: String, val correct: Boolean, val preset: Boolean = false)

/**
 * 一句的拼装盘面：正确块有几个、展示池里有哪些块（正确 + 干扰混排）。
 *
 * 判题只比块 ID 序列，不比拼出来的字符串——同一句可能有两种拼法读起来都通顺，
 * 但只有原文那一种顺序才算拼对。
 */
data class AssemblyBoard(
    val correctCount: Int,
    val cards: List<AssemblyCard>,
) {
    val answer: List<Int> get() = (0 until correctCount).toList()

    fun judge(picked: List<Int>): Boolean = picked == answer

    /** 槽里填满正确块的数量就自动交一次；干扰块也算一格，所以塞错的必然判错。 */
    fun shouldSubmit(picked: List<Int>): Boolean = correctCount > 0 && picked.size >= correctCount

    fun cardOf(id: Int): AssemblyCard? = cards.firstOrNull { it.id == id }

    /** 已经预放进答案的块 id；作答开始时 picks 从它们起步。 */
    val presetIds: List<Int> get() = cards.filter { it.preset }.map { it.id }

    /** 正确块按原文顺序的文字——`AssemblySentence` 要靠它把块与块之间的标点找回原文里的那一段。 */
    fun correctTexts(): List<String> = cards.filter { it.correct }.sortedBy { it.id }.map { it.text }
}

/**
 * 干扰块（路线文档 §5.2）：先从语料里别的可练句子抽真实块（2–6 词、与正确块不重名，
 * 最多 4 个），不足 2 个再补固定结构诱饵（最多 2 个）。
 *
 * 真实块都来自别的句子，所以不会把本句的另一条合法语序摆进池子——
 * 「不与正确块拼出另一条合法语序」在块这一层无从判定，只靠来源隔离。
 * 池子顺序只由块面与会话种子决定，同一句重开顺序不变。
 */
object AssemblyPlan {
    const val DECOY_BASE = 10_000
    const val MIN_DECOYS = 2
    const val MAX_REAL_DECOYS = 4
    const val MAX_FIXED_DECOYS = 2

    val FIXED_DECOYS = listOf("although", "despite", "which", "that", "having done", "to do")

    /**
     * [presetCount] 块正确的块预先放进答案（多提示档）；[maxDecoys] 是干扰块上限
     * （多提示 0 / 少提示 1 / 无提示 2）。默认值保持老行为：最多四个真实干扰块、至少两个。
     */
    fun build(
        correctChunks: List<String>,
        realDecoys: List<String>,
        seed: Long,
        presetCount: Int = 0,
        maxDecoys: Int = MAX_REAL_DECOYS,
    ): AssemblyBoard {
        if (correctChunks.isEmpty()) return AssemblyBoard(correctCount = 0, cards = emptyList())
        val correctKeys = correctChunks.map(::surfaceKey).toSet()
        val decoys = ArrayList<String>()
        for (raw in realDecoys) {
            if (decoys.size >= maxDecoys) break
            val text = raw.trim()
            if (!usableDecoy(text)) continue
            val key = surfaceKey(text)
            if (key in correctKeys || decoys.any { surfaceKey(it) == key }) continue
            decoys += text
        }
        if (maxDecoys >= MIN_DECOYS) fillFixed(decoys, correctKeys)
        val preset = presetCount.coerceIn(0, (correctChunks.size - 1).coerceAtLeast(0))
        val cards = correctChunks.mapIndexed { index, text ->
            AssemblyCard(index, text, correct = true, preset = index < preset)
        } + decoys.mapIndexed { index, text -> AssemblyCard(DECOY_BASE + index, text, correct = false) }
        return AssemblyBoard(
            correctCount = correctChunks.size,
            cards = cards.sortedWith(compareBy({ orderKey(it.text, seed) }, { it.id })),
        )
    }

    /** 「问为什么」的缓存键：同一句 + 同一条错误序列只问一次。 */
    fun signatureOf(sentenceId: Long, picked: List<Int>): String =
        CorpusHash.sha256("$sentenceId|${picked.joinToString(",")}").take(16)

    private fun fillFixed(decoys: MutableList<String>, correctKeys: Set<String>) {
        if (decoys.size >= MIN_DECOYS) return
        var added = 0
        for (candidate in FIXED_DECOYS) {
            if (decoys.size >= MIN_DECOYS || added == MAX_FIXED_DECOYS) return
            val key = surfaceKey(candidate)
            if (key in correctKeys || decoys.any { surfaceKey(it) == key }) continue
            decoys += candidate
            added++
        }
    }

    private fun usableDecoy(text: String): Boolean =
        text.split(WHITESPACE).count { it.isNotBlank() } in 2..6

    private fun surfaceKey(text: String): String =
        text.trim().replace(WHITESPACE, " ").lowercase()

    private val WHITESPACE = Regex("\\s+")
}

/** 池子里的稳定序：只由块面与会话种子决定，不用 `RANDOM()`。 */
internal fun orderKey(text: String, seed: Long): Long =
    (text.lowercase().hashCode().toLong() * 1_000_003L + seed) xor (seed shl 7)
