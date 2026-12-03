package com.immerlex.core.corpus

/**
 * 自写重现的逐词对照结果：[matched] 与 [original] 等长，逐位说明原文这个词在用户写的那句里
 * 能不能对上（顺序也算，按最长公共子序列标）。`original` 已归一化（小写、去首尾标点）。
 */
data class WordDiff(
    val original: List<String>,
    val matched: List<Boolean>,
) {
    val total: Int get() = original.size
    val matchedCount: Int get() = matched.count { it }
}

/**
 * 凭记忆写整句时的比对（路线文档 §7.5）：两行都按空白切词，每个词去掉首尾标点、转小写，
 * 再用最长公共子序列数"对上了几个词"。只给用户自己看，不判对错、不写任何记录。
 */
object SelfWriteDiff {
    fun compare(original: String, typed: String): WordDiff {
        val expected = wordsOf(original)
        if (expected.isEmpty()) return WordDiff(emptyList(), emptyList())
        val actual = wordsOf(typed)
        val matched = BooleanArray(expected.size)
        if (actual.isEmpty()) return WordDiff(expected, matched.toList())
        val lengths = lcsLengths(expected, actual)
        var i = 0
        var j = 0
        while (i < expected.size && j < actual.size) {
            when {
                expected[i] == actual[j] -> {
                    matched[i] = true
                    i++
                    j++
                }
                lengths[i + 1][j] >= lengths[i][j + 1] -> i++
                else -> j++
            }
        }
        return WordDiff(expected, matched.toList())
    }

    /** 首尾标点不算差异：`end.` 与 `end` 是同一个词；连字符与撇号是词的一部分。 */
    internal fun normalizeToken(raw: String): String =
        raw.trim().trim { !isWordChar(it) }.lowercase()

    private fun wordsOf(text: String): List<String> =
        text.split(WHITESPACE).map(::normalizeToken).filter { token -> token.any(Char::isLetterOrDigit) }

    private fun lcsLengths(a: List<String>, b: List<String>): Array<IntArray> {
        val lengths = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) {
            for (j in b.indices.reversed()) {
                lengths[i][j] = if (a[i] == b[j]) {
                    lengths[i + 1][j + 1] + 1
                } else {
                    maxOf(lengths[i + 1][j], lengths[i][j + 1])
                }
            }
        }
        return lengths
    }

    private fun isWordChar(char: Char): Boolean =
        char.isLetterOrDigit() || char == '\'' || char == '\u2019' || char == '-'

    private val WHITESPACE = Regex("\\s+")
}
