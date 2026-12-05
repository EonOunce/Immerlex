package com.immerlex.core.corpus

import java.net.URLEncoder
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** 一篇 Guardian 文章：正文是 API 给的 `fields.bodyText`，一字不改。 */
data class GuardianStory(
    val id: String,
    val title: String,
    val url: String,
    val publishedAtSec: Long?,
    val body: String,
)

sealed interface GuardianParse {
    data class Stories(val stories: List<GuardianStory>) : GuardianParse
    data object Empty : GuardianParse
    data object Unreadable : GuardianParse
}

/**
 * 取哪一栏。用户只要这六个，`id` 必须写 Guardian 自己那一份（`section=` 认它），
 * 中文名字在 `app/ui/CorpusMessages.kt` 里按档映射。
 */
enum class GuardianSection(val id: String) {
    WORLD("world"),
    BUSINESS("business"),
    TECHNOLOGY("technology"),
    SCIENCE("science"),
    CULTURE("culture"),
    EDUCATION("education"),
}

/**
 * Guardian Open Platform 的读法。开发者档的 key 只许非商业使用、每秒 1 次、每天 500 次，
 * 所以一次只取一页、`page-size` 封顶 10，不翻页不轮询。
 *
 * 密钥只拼进请求地址，绝不进返回值、绝不进日志；解析只认 `response.results`，
 * 读不懂就报 `Unreadable`——不去猜一个半套的结果入库。
 */
object GuardianArticles {
    const val ENDPOINT = "https://content.guardianapis.com/search"
    const val SOURCE_NAME = "The Guardian"
    const val LICENSE_NOTE = "Guardian Open Platform · 开发者 key 仅限非商用 · 正文与署名归 Guardian News & Media"
    const val MAX_PAGE_SIZE = 10

    private const val MIN_BODY_CHARS = 400

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun searchUrl(
        key: String,
        section: GuardianSection,
        query: String = "",
        pageSize: Int = MAX_PAGE_SIZE,
    ): String {
        val size = pageSize.coerceIn(1, MAX_PAGE_SIZE)
        return buildString {
            append(ENDPOINT)
            append("?page-size=").append(size)
            append("&order-by=newest")
            append("&show-fields=bodyText")
            append("&section=").append(URLEncoder.encode(section.id, "UTF-8"))
            if (query.isNotBlank()) append("&q=").append(URLEncoder.encode(query.trim(), "UTF-8"))
            append("&api-key=").append(URLEncoder.encode(key.trim(), "UTF-8"))
        }
    }

    fun parse(text: String): GuardianParse {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: return GuardianParse.Unreadable
        // Guardian 把一切裹在顶层 response 里（status 与 results 同级），不是 data。
        val envelope = root["response"] as? JsonObject ?: return GuardianParse.Unreadable
        if (textOf(envelope, "status") == "error") return GuardianParse.Unreadable
        val results = envelope["results"] as? JsonArray ?: return GuardianParse.Unreadable
        val stories = results.mapNotNull { read(it as? JsonObject) }.filter { it.body.length >= MIN_BODY_CHARS }
        return if (stories.isEmpty()) GuardianParse.Empty else GuardianParse.Stories(stories)
    }

    private fun read(obj: JsonObject?): GuardianStory? {
        obj ?: return null
        val id = textOf(obj, "id")?.takeIf { it.isNotBlank() } ?: return null
        val fields = obj["fields"] as? JsonObject
        val body = CorpusText.normalize(fields?.let { textOf(it, "bodyText") }.orEmpty())
        if (body.isBlank()) return null
        return GuardianStory(
            id = id,
            title = textOf(obj, "webTitle").orEmpty().trim(),
            url = textOf(obj, "webUrl").orEmpty().trim(),
            publishedAtSec = textOf(obj, "webPublicationDate")?.epochSecond(),
            body = body,
        )
    }

    private fun textOf(obj: JsonObject, key: String): String? = (obj[key] as? JsonPrimitive)?.contentOrNull

    /** Guardian 的时间是 ISO-8601 带 Z；读不懂就当不知道，不猜一个 0 顶上。 */
    private fun String.epochSecond(): Long? = try {
        Instant.parse(this).epochSecond
    } catch (e: DateTimeParseException) {
        null
    }
}
