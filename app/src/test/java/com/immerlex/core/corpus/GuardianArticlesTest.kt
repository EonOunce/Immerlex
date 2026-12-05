package com.immerlex.core.corpus

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guardian Open Platform 的读法。开发者档的 key 只许非商业使用、每秒 1 次、每天 500 次，
 * 所以一次只取一页、`page-size` 封顶 10；密钥只进请求地址，绝不进返回值。
 */
class GuardianArticlesTest {

    @Test
    fun theSearchUrlAsksForOneSmallPageOfNewestStoriesWithTheirBodies() {
        val url = GuardianArticles.searchUrl("abc123", GuardianSection.WORLD)

        assertEquals(
            "https://content.guardianapis.com/search?page-size=10&order-by=newest" +
                "&show-fields=bodyText&section=world&api-key=abc123",
            url,
        )
    }

    @Test
    fun theSixSectionsAreTheOnesGuardianItselfRecognises() {
        assertEquals(
            listOf("world", "business", "technology", "science", "culture", "education"),
            GuardianSection.entries.map { it.id },
        )
    }

    @Test
    fun thePageSizeIsClampedToWhatADeveloperKeyMayAskFor() {
        assertTrue(GuardianArticles.searchUrl("k", GuardianSection.SCIENCE, pageSize = 0).contains("page-size=1"))
        assertTrue(GuardianArticles.searchUrl("k", GuardianSection.SCIENCE, pageSize = 500).contains("page-size=10"))
        assertTrue(GuardianArticles.searchUrl("k", GuardianSection.SCIENCE, pageSize = 4).contains("page-size=4"))
    }

    @Test
    fun theKeyAndTheQueryAreEncodedAndAnEmptyQueryIsLeftOut() {
        val url = GuardianArticles.searchUrl("a b&c", GuardianSection.BUSINESS, query = "post graduate")

        assertTrue(url.endsWith("&api-key=a+b%26c"))
        assertTrue(url.contains("&q=post+graduate"))
        assertTrue(url.contains("&section=business"))
        assertFalse(GuardianArticles.searchUrl("k", GuardianSection.WORLD).contains("&q="))
    }

    @Test
    fun responsesThatAreNotASearchResultAreReadAsUnreadableRatherThanGuessed() {
        assertEquals(GuardianParse.Unreadable, GuardianArticles.parse("not json at all"))
        assertEquals(GuardianParse.Unreadable, GuardianArticles.parse("""{"status":"ok"}"""))
        assertEquals(
            GuardianParse.Unreadable,
            GuardianArticles.parse("""{"response":{"status":"error","message":"Invalid authentication credentials"}}"""),
        )
        assertEquals(
            GuardianParse.Unreadable,
            GuardianArticles.parse("""{"response":{"status":"ok"}}"""),
        )
        // 旧版照着 `data` 写，真实信封是 `response`——顶层 data 不再被当成结果。
        assertEquals(
            GuardianParse.Unreadable,
            GuardianArticles.parse("""{"status":"ok","data":{"results":[]}}"""),
        )
    }

    @Test
    fun aSuccessfulSearchWithNothingInItIsJustEmpty() {
        assertEquals(GuardianParse.Empty, GuardianArticles.parse(search()))
        // 正文太短的那篇（豆腐块、快讯）不进句子表，所以整批也就是空。
        assertEquals(GuardianParse.Empty, GuardianArticles.parse(search(story("a/short", "Too brief."))))
    }

    @Test
    fun aStoryCarriesItsOwnIdentityAndItsBodyWordForWord() {
        val parsed = GuardianArticles.parse(
            search(
                story("education/2026/dec/one", LONG),
                story("a/two", "A body long enough to be worth reading. ".repeat(12)),
            ),
        ) as GuardianParse.Stories

        assertEquals(2, parsed.stories.size)
        val first = parsed.stories[0]
        assertEquals("education/2026/dec/one", first.id)
        assertEquals("文章 education/2026/dec/one", first.title)
        assertEquals("https://www.theguardian.com/education/2026/dec/one", first.url)
        assertEquals(Instant.parse("2026-11-30T08:15:00Z").epochSecond, first.publishedAtSec)
        assertEquals(
            "The river rose through the night and the town upstream was told to move to higher ground.",
            first.body.substringBefore(" The river"),
        )
        assertFalse(first.body.contains("\n"))
        assertFalse(first.body.contains("  "))
    }

    @Test
    fun anUnreadablePublicationDateStaysUnknownInsteadOfBecomingEpochZero() {
        val parsed = GuardianArticles.parse(
            search(story("a/one", LONG, date = "30 Nov 2026")),
        ) as GuardianParse.Stories

        assertNull(parsed.stories[0].publishedAtSec)
    }

    @Test
    fun aStoryWithoutAnIdIsNotImportedUnderAGuess() {
        val parsed = GuardianArticles.parse(
            """{"response":{"status":"ok","results":[{"webTitle":"无 id","fields":{"bodyText":"$LONG"}}]}}""",
        )

        assertEquals(GuardianParse.Empty, parsed)
    }

    private fun search(vararg stories: String): String =
        "{\"response\":{\"status\":\"ok\",\"userTier\":\"developer\",\"total\":${stories.size}," +
            "\"pageSize\":10,\"currentPage\":1,\"pages\":1,\"orderBy\":\"newest\"," +
            "\"results\":[${stories.joinToString(",")}]}}"

    private fun story(id: String, body: String, date: String? = "2026-11-30T08:15:00Z"): String =
        "{\"id\":\"$id\",\"webTitle\":\"文章 $id\",\"webUrl\":\"https://www.theguardian.com/$id\"," +
            (if (date == null) "" else "\"webPublicationDate\":\"$date\",") +
            "\"fields\":{\"bodyText\":\"${body.jsonEscaped()}\"}}"

    private fun String.jsonEscaped(): String = replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\t", "\\t")

    private companion object {
        val LONG = ("The river rose through the night and the town upstream was told to move to higher ground. " +
            "\n  The river rose through the night and the town upstream was told to move to higher ground.\n")
            .repeat(3)
    }
}
