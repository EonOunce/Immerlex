package com.immerlex.core.corpus

import com.immerlex.core.ai.LlmClient
import com.immerlex.core.db.CorpusSentenceTextRow
import com.immerlex.core.db.CorpusTranslationEntity
import com.immerlex.core.db.ImmerlexDatabase
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 整篇译文的下场。[Done.remaining] 为 0 才算翻完；中途某一批失败也回 [Done]，
 * 前面落库的几句照旧留着，界面那句据此说"还剩 N 句"。
 * [Unavailable] 只有两种来路：没配 key，或者第一批一句都没译出来。
 */
sealed interface TranslateOutcome {
    data class Done(val translated: Int, val remaining: Int) : TranslateOutcome
    data object Unavailable : TranslateOutcome
}

/** 整篇翻译要读写的那两件事，抽出来只为它能进 JVM 单测。 */
interface CorpusTranslateSink {
    suspend fun pending(articleId: Long): List<CorpusSentenceTextRow>

    suspend fun save(entries: List<CorpusTranslationEntry>)
}

class DaoCorpusTranslateSink(private val db: ImmerlexDatabase) : CorpusTranslateSink {
    override suspend fun pending(articleId: Long): List<CorpusSentenceTextRow> =
        db.corpusSentenceDao().untranslated(articleId)

    override suspend fun save(entries: List<CorpusTranslationEntry>) {
        val atSec = Instant.now().epochSecond
        db.corpusTranslationDao().upsertAll(entries.map { CorpusTranslationEntity(it.sentenceId, it.zh, atSec) })
    }
}

/**
 * 原文页的「译出整篇」：一句原文 → 一句中文，逐句写 `corpus_translation`。
 *
 * AI 在这里只做一件事——**给中文**。原句一个字不改，英文不由它生成，它也不判分，
 * 所以产物与 `corpus_explain` 同属派生数据：不进同步指纹，删文章时随级联一起清掉。
 *
 * 分批发（[BATCH] 句一次）是为了让"翻完"这件事能中断：某一批失败就停在那一批，已落库的
 * 不回滚，再点一次只补没译的那几句。页面没了（取消）照旧往上传。
 */
class CorpusTranslateService(
    private val sink: CorpusTranslateSink,
    private val clientFor: () -> LlmClient,
    private val aiUsable: () -> Boolean = { true },
) {

    /**
     * [onProgress] 是挂起的：界面要在两批之间重读这一篇，让刚译出的句子先显示出来，
     * 而不是等整篇跑完才一次性跳出来。
     */
    suspend fun translateAll(
        articleId: Long,
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
    ): TranslateOutcome {
        val pending = sink.pending(articleId)
        if (pending.isEmpty()) return TranslateOutcome.Done(0, 0)
        if (!aiUsable()) return TranslateOutcome.Unavailable
        var done = 0
        for (batch in pending.chunked(BATCH)) {
            val raw = try {
                clientFor().complete(SYSTEM, userPrompt(batch), timeoutMillis = TIMEOUT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                break
            }
            val entries = parse(raw, batch) ?: break
            sink.save(entries)
            done += entries.size
            onProgress(done, pending.size)
        }
        if (done == 0) return TranslateOutcome.Unavailable
        return TranslateOutcome.Done(done, (pending.size - done).coerceAtLeast(0))
    }

    /**
     * 只译指定的几句（长难句的中文题面）：一批问一次，译到的落库，返回 sentenceId → 中文。
     * 没配 key 或这次没译出任何一句时返回空表，调用方退回英文题面，不拦着不练。
     */
    suspend fun translateSentences(rows: List<CorpusSentenceTextRow>): Map<Long, String> {
        if (rows.isEmpty() || !aiUsable()) return emptyMap()
        val raw = try {
            clientFor().complete(SYSTEM, userPrompt(rows), timeoutMillis = TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return emptyMap()
        }
        val entries = parse(raw, rows) ?: return emptyMap()
        sink.save(entries)
        return entries.associate { it.sentenceId to it.zh }
    }

    private fun userPrompt(batch: List<CorpusSentenceTextRow>): String = buildString {
        batch.forEachIndexed { index, row -> append(index + 1).append(". ").append(row.text).append('\n') }
        append("把上面每一句都翻成中文，一句一项，序号照抄，不要合并、不要漏、不要加说明。")
    }

    /** 一句都没认出来算这批失败（`null`）；认出来几句就用几句，缺的那句留到下回再点。 */
    private fun parse(raw: String, batch: List<CorpusSentenceTextRow>): List<CorpusTranslationEntry>? {
        val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val items = root["items"] as? JsonArray ?: return null
        val out = ArrayList<CorpusTranslationEntry>(batch.size)
        for (item in items.mapNotNull { it as? JsonObject }) {
            val index = item["i"]?.jsonPrimitive?.intOrNull ?: continue
            val zh = item["zh"]?.jsonPrimitive?.contentOrNull?.trim()?.take(MAX_ZH_CHARS)
            val row = batch.getOrNull(index - 1) ?: continue
            if (!zh.isNullOrEmpty()) out += CorpusTranslationEntry(row.sentenceId, zh)
        }
        return out.ifEmpty { null }
    }

    private companion object {
        /** 一次问模型几句。再多就开始漏句，再少就要为同一篇发好几次请求。 */
        const val BATCH = 20

        const val TIMEOUT_MS = 60_000L

        /** 一句原文不至于译出这么长；超了就截，免得模型把说明写进译文。 */
        const val MAX_ZH_CHARS = 600

        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        const val SYSTEM =
            "你是英译中译者，把考研英语外刊的句子翻译成通顺、忠实原文的中文。" +
                "输出严格 JSON：{\"items\": [{\"i\": 序号, \"zh\": \"译文\"}]}，一句一项。" +
                "不要改写、不要解释、不要输出英文原句。"
    }
}
