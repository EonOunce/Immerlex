package com.immerlex.core.corpus

import com.immerlex.core.ai.LlmClient
import com.immerlex.core.db.CorpusExplainEntity
import com.immerlex.core.db.ImmerlexDatabase
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

sealed interface ExplainOutcome {
    /** 一句解释。命中缓存与刚问到的走同一条路，界面不必知道它从哪来。 */
    data class Ready(val sentenceId: Long, val signature: String, val why: String) : ExplainOutcome

    /** 没配 key、请求失败或模型没给出能用的一句话——按钮写「没问到」，再点一次重试。 */
    data object Unavailable : ExplainOutcome
}

interface CorpusExplainSource {
    suspend fun cached(sentenceId: Long, signature: String): String?

    suspend fun save(sentenceId: Long, signature: String, text: String, atSec: Long)
}

class DaoCorpusExplainSource(private val db: ImmerlexDatabase) : CorpusExplainSource {
    override suspend fun cached(sentenceId: Long, signature: String): String? =
        db.corpusExplainDao().textFor(sentenceId, signature)

    override suspend fun save(sentenceId: Long, signature: String, text: String, atSec: Long) {
        db.corpusExplainDao().upsert(CorpusExplainEntity(sentenceId, signature, text, atSec))
    }
}

/**
 * 「问为什么」只在用户点按钮时调用（路线文档 §8）：同一句 + 同一条错误块序列只问一次，
 * 之后读 `corpus_explain`。AI 不判分、不改原句、不生成英文答案，只给一句中文指出第一个错位的块。
 *
 * 失败静默：缓存不写、界面得到 [ExplainOutcome.Unavailable]，练习不受影响。
 */
class CorpusExplainService(
    private val source: CorpusExplainSource,
    private val clientFor: () -> LlmClient,
    private val aiUsable: () -> Boolean = { true },
) {
    suspend fun ask(
        sentenceId: Long,
        original: String,
        assembled: String,
        picked: List<Int>,
        now: Instant = Instant.now(),
    ): ExplainOutcome = withContext(Dispatchers.IO) {
        val signature = AssemblyPlan.signatureOf(sentenceId, picked)
        source.cached(sentenceId, signature)?.let { return@withContext ExplainOutcome.Ready(sentenceId, signature, it) }
        if (!aiUsable()) return@withContext ExplainOutcome.Unavailable
        val raw = try {
            clientFor().complete(SYSTEM, userPrompt(original, assembled), timeoutMillis = TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext ExplainOutcome.Unavailable
        }
        val why = extractWhy(raw) ?: return@withContext ExplainOutcome.Unavailable
        source.save(sentenceId, signature, why, now.epochSecond)
        ExplainOutcome.Ready(sentenceId, signature, why)
    }

    /** 先取 JSON 里的 `why`；模型只回一句纯文本时就用那一句（剥掉围栏）。 */
    private fun extractWhy(raw: String): String? {
        val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (text.isEmpty()) return null
        val fromJson = runCatching {
            val element = json.parseToJsonElement(text) as? JsonObject ?: return@runCatching null
            element["why"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val source = fromJson ?: if (text.startsWith("{")) return null else text
        return source.trim().take(MAX_CHARS).takeIf { it.isNotEmpty() }
    }

    private fun userPrompt(original: String, assembled: String): String = buildString {
        append("原句：\n").append(original.trim()).append("\n\n")
        append("学生拼的：\n").append(assembled.trim().ifEmpty { "（没有拼）" }).append("\n\n")
        append("只指出第一个顺序放错的词块，说清它应该挂在哪里（结构名称 + 正确的相邻关系）。")
        append("一句话中文，不超过六十个字。不要翻译整句，不要复述原句。")
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val MAX_CHARS = 300

        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        const val SYSTEM =
            "你是考研英语老师。学生把一句外刊长难句的词块顺序拼错了，你只回一句话指出第一个错位，" +
                "输出严格 JSON：{\"why\": \"…\"}。"
    }
}
