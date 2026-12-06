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
 * [paragraph] 是这一句在原稿里属于第几个自然段（从 0 起）——原文页靠它把句子拼回段落。
 */
data class CorpusSentenceDraft(
    val text: String,
    val tokens: List<CorpusTokenDraft> = emptyList(),
    val chunks: List<CorpusChunkDraft> = emptyList(),
    val hasClause: Boolean = false,
    val paragraph: Int = 0,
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

/**
 * 管理页那一行摘要：现在库里有多少篇文章、多少句、其中几句切得出块能拿来练。
 * [readPlayable] 是其中**读过**的那几句——练习只从这里选，首页入口也照这个数报，
 * 免得卡上说「3 句可练」、点进去却是「先读一篇」。
 */
data class CorpusStats(
    val articles: Int,
    val sentences: Int,
    val playable: Int = 0,
    val readPlayable: Int = 0,
) {
    val isEmpty: Boolean get() = articles == 0
}

/** 「统计」页的阅读那一段：读过几篇、一共读过多少词、今天多少词、窗口内每天的阅读量。 */
data class CorpusReadStats(
    val articles: Int,
    val words: Int,
    val todayWords: Int,
    val daily: List<CorpusReadDay>,
)

/** 某一天读了几个词；没读过的日子不在这一列里，由界面补 0。 */
data class CorpusReadDay(val epochDay: Long, val words: Int)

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
 * 原文页的一屏：一篇的段落、每段哪几句、每句读过没有与已有译文。
 *
 * [CorpusArticleDraft.body] 不落库，所以原文页必须由句子重新拼段落——
 * 有了第二份正文就会有"两份不一致"的机会，原句一字不改这条靠不存它来守。
 */
data class CorpusArticleRead(
    val title: String,
    val url: String,
    val source: String,
    val paragraphs: List<CorpusParagraph>,
    val sentenceCount: Int,
    val translated: Int,
    val lastReadSentenceId: Long = 0,
) {
    val readCount: Int get() = paragraphs.sumOf { paragraph -> paragraph.lines.count { it.read } }

    /** 真正动过手的句子数：点词查过或长按看过译文。原文页的「已读 x / y 句」用它。 */
    val engagedCount: Int get() = paragraphs.sumOf { paragraph -> paragraph.lines.count { it.engaged } }

    val fullyTranslated: Boolean get() = sentenceCount > 0 && translated >= sentenceCount
}

/** 一个自然段。[index] 是库里的段落号（从 0 起），标记读过按它整段写。 */
data class CorpusParagraph(val index: Int, val lines: List<CorpusLine>)

/** 原文页上的一句：原文、读过的痕迹、已有的译文。 */
data class CorpusLine(
    val sentenceId: Long,
    val text: String,
    val read: Boolean,
    val zh: String?,
    /** 点词查过或长按看过译文；滑过屏幕只算 [read]。 */
    val engaged: Boolean = false,
)

/**
 * 一句的译文。翻译服务按句问、按句写，[sentenceId] 就是那句原文的 id。
 */
data class CorpusTranslationEntry(val sentenceId: Long, val zh: String)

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
