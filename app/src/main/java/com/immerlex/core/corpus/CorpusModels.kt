package com.immerlex.core.corpus

import java.security.MessageDigest

/**
 * 入库前的一篇：只带"要写什么"，不带任何数据库字段。
 *
 * [body] 是整篇去掉标签后的正文，只用来算 [contentHash]（判断这篇是不是已经在库里），
 * 不落库；真正进句子表的是 [sentences] 里那逐句的 `text`。
 */
data class CorpusArticleDraft(
    val sourceType: String,
    val sourceKey: String,
    val title: String,
    val body: String,
    val source: String = "",
    val url: String = "",
    val publishedAtSec: Long? = null,
    val licenseNote: String = "",
    val sentences: List<CorpusSentenceDraft>,
)

/**
 * 一句原文。`text` 只做空白折叠（[CorpusText.normalize]），单词一个不碰。
 * `tokenCount` 由 [tokens] 数出来，不让调用方另报一个可能对不上的数。
 */
data class CorpusSentenceDraft(
    val text: String,
    val tokens: List<CorpusTokenDraft> = emptyList(),
    val chunks: List<CorpusChunkDraft> = emptyList(),
    val hasClause: Boolean = false,
)

/** [surface] 是原文小写、保留连字符与撇号；[lemma] 只在规则真查得到候选时才不同。 */
data class CorpusTokenDraft(val lemma: String, val surface: String)

/** 正确块。`seq` 就是它在 [CorpusSentenceDraft.chunks] 里的下标，不单独给。 */
data class CorpusChunkDraft(val text: String, val kind: String, val wordCount: Int)

/**
 * 一次导入的两种下场。没有"失败"这一支：一篇进不去就不进，异常在事务里整篇回滚
 * （阶段 5 的三种导入各自在外面把网络 / 格式错误说清楚）。
 */
sealed interface CorpusImportOutcome {
    /** 这段正文已经在库里——同一来源重导、或同样的正文从别的来源进来过。 */
    data object AlreadyImported : CorpusImportOutcome

    /** [replaced] 为真 = 同一来源、内容变了，旧的那篇连同句子一起换掉了。 */
    data class Imported(
        val articleId: Long,
        val sentenceCount: Int,
        val replaced: Boolean,
    ) : CorpusImportOutcome
}

/** 设置页那一行摘要：现在库里有多少篇文章、多少句、其中几句能拿来练。 */
data class CorpusStats(val articles: Int, val sentences: Int, val playable: Int = 0) {
    val isEmpty: Boolean get() = articles == 0
}

/** 语料管理页的一行。句子数现查，`corpus_article` 自己不存这个数。 */
data class CorpusArticleSummary(
    val id: Long,
    val title: String,
    val source: String,
    val url: String,
    val importedAtSec: Long,
    val sentenceCount: Int,
)

/**
 * 全项目对语料正文唯一的"改写"：去掉首尾空白、把连续空白（含换行）折成一个空格。
 * 其余一个字符都不动——真实原句这条底线靠它守。
 */
object CorpusText {
    fun normalize(raw: String): String = raw.trim().replace(WHITESPACE, " ")

    private val WHITESPACE = Regex("\\s+")
}

/** 句子与整篇正文的 SHA-256；只用来比相等，不做签名。 */
object CorpusHash {
    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
