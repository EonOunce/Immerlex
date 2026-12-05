package com.immerlex.core.corpus

import com.immerlex.core.word.wordSurface
import java.net.URI
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一篇语料进不来能是哪件事。前三条与本机无关，后几条把「连不上 / 连上了但不是网页 /
 * 是网页但认不出正文」分开说——用户要知道该换个链接还是该改用纯文本。
 */
enum class CorpusFailure {
    NOT_CONFIGURED,
    BAD_URL,
    UNREACHABLE,
    TIMEOUT,
    TLS,
    HTTP,
    EMPTY_BODY,
    UNSUPPORTED,
    RESPONSE,
    LOCAL,
}

/** 一次导入的下场。[Stored.skipped] 是「这篇正文库里已经有了」，不是出错。 */
sealed interface CorpusSyncOutcome {
    data class Stored(
        val added: Int,
        val sentences: Int,
        val skipped: Int = 0,
        val replaced: Int = 0,
    ) : CorpusSyncOutcome

    data class Failed(
        val failure: CorpusFailure,
        val detail: String = "",
        /** 只有对方真回了一个非 2xx 才有值；界面那句据此把 401 / 403 / 404 分开。 */
        val httpStatus: Int? = null,
    ) : CorpusSyncOutcome
}

/**
 * 取回一栏的篇目。这一步只读列表，一篇都不写库——用户要先看见标题再挑。
 *
 * [Listed] 为空是真的没有（这一栏此刻没有正文够长的文章），不算失败；
 * [Failed] 才是那一件机器事，与导入路上同一套 [CorpusFailure]。
 */
sealed interface GuardianBrowse {
    data class Listed(val stories: List<GuardianStory>) : GuardianBrowse

    data class Failed(
        val failure: CorpusFailure,
        val detail: String = "",
        val httpStatus: Int? = null,
    ) : GuardianBrowse
}

/** 取回来的字节与它自称的类型。类型只用来判「是不是网页」，不用来解码。 */
data class CorpusResponse(val bytes: ByteArray, val contentType: String = "") {
    fun text(): String = String(bytes, Charsets.UTF_8)
}

/** 一次 GET。真实实现是 OkHttp（失败自带 [CorpusFailure]），测试里换成内存里的字节。 */
fun interface CorpusFetch {
    suspend fun get(url: String): CorpusResponse
}

class CorpusFetchException(
    val failure: CorpusFailure,
    override val message: String = "",
    val httpStatus: Int? = null,
) : RuntimeException(message)

/**
 * 「认识」的词表要在切句之前一次读出来：[PlayableFilter] 要的是同步判定，
 * 一句一句现查词典会把导入变成几千次查询。
 *
 * 三份来源：ECDICT 里**带任一考纲标签**的词、词库的每个词面、一小批缩写。
 * 只取考研那一张表是不够的——`summer` `body` `who` 都不在考研表里，
 * 那样一篇外刊句句话都是生词，真实句子永远进不了练习池。
 * 缩写（`don't` `it's` `o'clock`）在 ECDICT 里一个标签都没有，只能自己列出来。
 */
class CorpusVocabulary(
    private val wordBank: suspend () -> List<String>,
    private val syllabus: suspend () -> Set<String>,
) {
    suspend fun knownWords(): Set<String> = buildSet {
        addAll(syllabus())
        addAll(CONTRACTIONS)
        wordBank().forEach { add(wordSurface(it)) }
    }

    /**
     * 切句时用的判定。两处换算不做就成了假生词：正文里的弯引号 `don’t` 要对上
     * 词典与表里的直引号；所有格 `government's` 剥掉 `'s` 才是词典里那个词
     * （`lemmaCandidates` 只剥 `s`，会留下一个孤零零的撇号）。
     */
    suspend fun predicate(): (String) -> Boolean {
        val words = knownWords()
        return { surface ->
            val plain = surface.replace('’', '\'')
            plain in words || plain.stripPossessive() in words
        }
    }
}

private fun String.stripPossessive(): String = when {
    endsWith("'s") -> dropLast(2)
    endsWith("'") -> dropLast(1)
    else -> this
}

/** 每一句都会碰上、词典又不带标签的缩写。所有格不在这里——它靠剥 `'s`。 */
private val CONTRACTIONS = setOf(
    "ain't", "aren't", "can't", "cannot", "couldn't", "daren't", "didn't", "doesn't", "don't",
    "hadn't", "hasn't", "haven't", "isn't", "mightn't", "mustn't", "needn't", "shan't",
    "shouldn't", "wasn't", "weren't", "won't", "wouldn't",
    "i'm", "i'll", "i've", "i'd", "you're", "you'll", "you've", "you'd",
    "he's", "he'll", "he'd", "she's", "she'll", "she'd", "it's", "it'll", "it'd",
    "we're", "we'll", "we've", "we'd", "they're", "they'll", "they've", "they'd",
    "who's", "who'll", "who'd", "what's", "what'll", "what've", "what'd",
    "that's", "there's", "there'll", "there've", "there'd", "here's", "let's",
    "should've", "could've", "would've", "must've", "might've",
    "o'clock", "y'all", "ma'am",
)

/**
 * 三条导入路唯一的一个出口：把来源变成 [CorpusArticleDraft]，交给 [CorpusRepository.import]。
 *
 * 一篇的正文 + 句子 + token + 词块是仓库里的一个事务，所以这里任何一步抛出来都整篇不进——
 * 中途断网、HTML 认不出正文、库写坏了，库里都不会留半篇。一批（Guardian）里前面已经收下的
 * 那些照旧留下，跟取素材包一样：重试只补没做完的，重复的按 `contentHash` 跳过。
 *
 * 切句要在 IO 线程上跑：一篇外刊几百句，分词与切块是纯 CPU 活，别放在界面上。
 */
class CorpusImporter(
    private val fetch: CorpusFetch,
    private val import: suspend (CorpusArticleDraft) -> CorpusImportOutcome,
    private val vocabulary: CorpusVocabulary,
) {

    /** 从别处复制来的正文。来源说不清，就把标题与正文照原样收下。 */
    suspend fun importText(rawTitle: String, rawBody: String): CorpusSyncOutcome =
        guard(block = {
            val body = rawBody.trim()
            if (body.isBlank()) throw CorpusFetchException(CorpusFailure.EMPTY_BODY, "no text")
            val hash = CorpusHash.sha256(CorpusText.normalize(body))
            store(
                draft(
                    sourceType = "text",
                    sourceKey = hash,
                    title = rawTitle.trim().ifBlank { firstLine(body) },
                    body = body,
                ),
            )
        }, failed = ::syncFailed)

    /** 取一个网页、只认它自己标出来的正文；认不出就拒绝导入，不硬凑一篇。 */
    suspend fun importUrl(rawUrl: String): CorpusSyncOutcome =
        guard(block = {
            val url = canonicalUrl(rawUrl) ?: throw CorpusFetchException(CorpusFailure.BAD_URL, rawUrl.trim())
            val response = get(url)
            when (val extraction = ArticleExtractor.extract(response.bytes, response.contentType)) {
                is Extraction.NotHtml -> throw CorpusFetchException(
                    CorpusFailure.UNSUPPORTED, "${response.contentType.ifBlank { "unknown" }}",
                )

                is Extraction.Empty -> throw CorpusFetchException(CorpusFailure.EMPTY_BODY, url)
                is Extraction.Body -> {
                    val body = extraction.paragraphs.joinToString("\n\n")
                    store(
                        draft(
                            sourceType = "url",
                            sourceKey = url,
                            title = extraction.title,
                            body = body,
                            source = URI(url).host.orEmpty().removePrefix("www."),
                            url = url,
                        ),
                    )
                }
            }
        }, failed = ::syncFailed)

    /**
     * 先取一栏的篇目：一次 GET，只拿标题与正文，一篇都不写库。
     *
     * key 由调用方给（加密存储里那一把），这里只拼地址、只读返回，
     * 绝不把它写进任何一句给用户的话或日志。开发者档一秒一次，所以换栏目就是用户再点一次。
     */
    suspend fun browseGuardian(key: String, section: GuardianSection): GuardianBrowse =
        guard(block = {
            if (key.isBlank()) throw CorpusFetchException(CorpusFailure.NOT_CONFIGURED, "no api key")
            val response = get(GuardianArticles.searchUrl(key, section))
            when (val parsed = GuardianArticles.parse(response.text())) {
                is GuardianParse.Unreadable -> throw CorpusFetchException(CorpusFailure.RESPONSE, "not guardian json")
                is GuardianParse.Empty -> GuardianBrowse.Listed(emptyList())
                is GuardianParse.Stories -> GuardianBrowse.Listed(parsed.stories)
            }
        }, failed = ::browseFailed)

    /**
     * 把刚才那一页里挑中的几篇收进库——**不再发请求**，用的就是上一次返回的正文。
     *
     * 一篇一个事务，所以中间库写坏了，前面那几篇照旧留下、报「本机写坏了」。
     */
    suspend fun importGuardianStories(stories: List<GuardianStory>): CorpusSyncOutcome =
        guard(block = {
            var total = CorpusSyncOutcome.Stored(added = 0, sentences = 0)
            stories.forEach { story ->
                total = total.merge(store(guardianDraft(story)))
            }
            total
        }, failed = ::syncFailed)

    private suspend fun guardianDraft(story: GuardianStory) = draft(
        sourceType = "guardian",
        sourceKey = story.id,
        title = story.title,
        body = story.body,
        source = GuardianArticles.SOURCE_NAME,
        url = story.url,
        publishedAtSec = story.publishedAtSec,
        licenseNote = GuardianArticles.LICENSE_NOTE,
    )

    private suspend fun draft(
        sourceType: String,
        sourceKey: String,
        title: String,
        body: String,
        source: String = "",
        url: String = "",
        publishedAtSec: Long? = null,
        licenseNote: String = "",
    ): CorpusArticleDraft {
        val known = vocabulary.predicate()
        val sentences = buildList {
            SentenceSplitter.splitParagraphs(body).forEachIndexed { index, paragraph ->
                paragraph.forEach { add(ChunkIndexer.draftOf(it, known, index)) }
            }
        }
        return CorpusArticleDraft(
            sourceType = sourceType,
            sourceKey = sourceKey,
            title = title.ifBlank { source.ifBlank { firstLine(body) } },
            body = body,
            source = source,
            url = url,
            publishedAtSec = publishedAtSec,
            licenseNote = licenseNote,
            sentences = sentences,
        )
    }

    /** 一篇文章一个事务：进去了就数一句，已经有了只报跳过。 */
    private suspend fun store(draft: CorpusArticleDraft): CorpusSyncOutcome.Stored =
        when (val outcome = import(draft)) {
            is CorpusImportOutcome.AlreadyImported ->
                CorpusSyncOutcome.Stored(added = 0, sentences = 0, skipped = 1)

            is CorpusImportOutcome.Imported -> CorpusSyncOutcome.Stored(
                added = 1,
                sentences = outcome.sentenceCount,
                replaced = if (outcome.replaced) 1 else 0,
            )
        }

    private suspend fun get(url: String): CorpusResponse = try {
        fetch.get(url)
    } catch (e: CorpusFetchException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw CorpusFetchException(classify(e), "${e.javaClass.simpleName}: ${e.message.orEmpty()}")
    }

    /**
     * 两条路共同的兜底：切句与写库都在 IO 上跑，失败折成那一档机器码。
     * [failed] 决定坏消息穿到哪一层去——取列表报 [GuardianBrowse.Failed]，导入报 [CorpusSyncOutcome.Failed]。
     */
    private suspend fun <T> guard(
        block: suspend () -> T,
        failed: (CorpusFailure, String, Int?) -> T,
    ): T = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: CorpusFetchException) {
        failed(e.failure, e.message, e.httpStatus)
    } catch (e: CancellationException) {
        // 页面没了不是「本机写坏了」，取消要照常往上传。
        throw e
    } catch (e: Exception) {
        // 库写不进去是最后一件事：它不是网络问题，别把它报成「连不上」。
        failed(
            CorpusFailure.LOCAL,
            "${e.javaClass.simpleName}: ${e.message.orEmpty()}",
            null,
        )
    }

    private fun syncFailed(failure: CorpusFailure, detail: String, httpStatus: Int?) =
        CorpusSyncOutcome.Failed(failure, detail, httpStatus)

    private fun browseFailed(failure: CorpusFailure, detail: String, httpStatus: Int?) =
        GuardianBrowse.Failed(failure, detail, httpStatus)
}

/** 只留下认得出协议与主机的地址：`mailto:`、`javascript:`、缺主机的都当没填。 */
internal fun canonicalUrl(raw: String): String? {
    val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.lowercase()?.removeSuffix(".") ?: return null
    if (host.isBlank()) return null
    val port = if (uri.port in 1..65535 && !uri.isDefaultPort(scheme)) ":${uri.port}" else ""
    val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
    val query = uri.rawQuery?.let { keepQuery(it) }
    return buildString {
        append(scheme).append("://").append(host).append(port).append(path)
        if (!query.isNullOrEmpty()) append('?').append(query)
    }
}

private fun URI.isDefaultPort(scheme: String): Boolean =
    (scheme == "http" && (port == -1 || port == 80)) || (scheme == "https" && (port == -1 || port == 443))

/** 跟踪参数不该让同一个地址看起来像两篇文章；剩下的参数按字母序固定下来。 */
private fun keepQuery(rawQuery: String): String {
    val kept = rawQuery.split('&')
        .filter { it.isNotBlank() }
        .filter { TRACKING.none { prefix -> it.substringBefore('=').lowercase().startsWith(prefix) } }
        .sorted()
    return if (kept.isEmpty()) "" else kept.joinToString("&")
}

private val TRACKING = listOf("utm_", "ga_", "_ga", "gclid", "fbclid", "mc_cid", "mc_eid", "ref_")

private fun CorpusSyncOutcome.Stored.merge(other: CorpusSyncOutcome.Stored) = CorpusSyncOutcome.Stored(
    added = added + other.added,
    sentences = sentences + other.sentences,
    skipped = skipped + other.skipped,
    replaced = replaced + other.replaced,
)

/** 没给标题时至少有个能认出来的名字：正文第一行，截到 60 字。 */
private fun firstLine(body: String): String {
    val line = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    return if (line.length <= 60) line else line.substring(0, 60).trimEnd()
}

private fun classify(e: Throwable): CorpusFailure = when (e) {
    is java.net.SocketTimeoutException -> CorpusFailure.TIMEOUT
    is javax.net.ssl.SSLException -> CorpusFailure.TLS
    else -> CorpusFailure.UNREACHABLE
}
