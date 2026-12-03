package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 网页正文抽取的三道闸门：像不像网页、段落够不够深、字母占比够不够高。
 * 认不出正文就报 Empty / NotHtml，让上层拒绝导入——导航、广告、相关阅读一旦被切成句子就再也分不出来。
 */
class ArticleExtractorTest {

    @Test
    fun paragraphsInsideAnArticleContainerBecomeTheBody() {
        val html = "<title>The Daily Wire | Publisher</title>" +
            "<nav><a>Home</a><a>News</a></nav>" +
            "<article><h1>Committee Finds Review Costly</h1>" +
            "<p>$P1</p><p>$P2</p><p>$P3</p><p>$P4</p></article>" +
            "<aside>Related reading: a story nobody asked for</aside>"

        assertEquals(
            Extraction.Body("Committee Finds Review Costly", listOf(P1, P2, P3, P4)),
            ArticleExtractor.extract(page(html), "text/html; charset=utf-8"),
        )
    }

    @Test
    fun aPageWithoutABodyContainerStillWorksWhenItsParagraphsAreSolid() {
        val html = "<div><p>$P1</p><p>$P2</p><p>$P3</p><p>$P4</p><p>$P5</p></div>"

        val body = ArticleExtractor.extract(page(html), "text/html") as Extraction.Body
        assertEquals(listOf(P1, P2, P3, P4, P5), body.paragraphs)
    }

    @Test
    fun aMarkedMainRegionCountsAsABodyContainer() {
        val html = "<div role=\"main\"><p>$P1</p><p>$P2</p><p>$P3</p><p>$P4</p></div>" +
            "<div class=\"promo\"><p>$P5</p></div>"

        val body = ArticleExtractor.extract(page(html), "text/html") as Extraction.Body
        assertEquals(listOf(P1, P2, P3, P4), body.paragraphs)
    }

    @Test
    fun theTitleComesFromTheHeadingAndFallsBackThroughOgTitleToTheDocumentTitle() {
        val withHeading = "<meta property=\"og:title\" content=\"Og Loses\"><title>Title Loses</title>" +
            "<article><h1>Heading Wins</h1><p>$P1</p><p>$P2</p><p>$P3</p><p>$P4</p></article>"
        assertEquals("Heading Wins", titleOf(withHeading))

        val withOg = "<title>Document Title</title>" +
            "<meta property=\"og:title\" content=\"A Sentence Long Og Title | The Publisher\">" +
            "<article><p>$P1</p><p>$P2</p><p>$P3</p><p>$P4</p></article>"
        // 站点名挂在竖线后面，不属于标题。
        assertEquals("A Sentence Long Og Title", titleOf(withOg))

        val onlyDocument = "<title>Only The Document Title Here</title>" +
            "<article><p>$P1</p><p>$P2</p><p>$P3</p><p>$P4</p></article>"
        assertEquals("Only The Document Title Here", titleOf(onlyDocument))
    }

    @Test
    fun aThinPageIsRefusedRatherThanAssembledFromLeftovers() {
        val html = "<nav><a>Home</a></nav><footer>Copyright</footer>" +
            "<div>Subscribe now</div><div>Log in to continue</div>"

        assertEquals(Extraction.Empty, ArticleExtractor.extract(page(html), "text/html"))
    }

    @Test
    fun fourShallowParagraphsAreNotAnArticle() {
        val html = "<article><p>$SHORT</p><p>$SHORT</p><p>$SHORT</p><p>$SHORT</p></article>"

        // 四段是及格线，但平均六个词一句说明它是列表或卡片，不是正文。
        assertEquals(Extraction.Empty, ArticleExtractor.extract(page(html), "text/html"))
    }

    @Test
    fun onlyActualHtmlReachesTheScanner() {
        assertEquals(Extraction.NotHtml, ArticleExtractor.extract("%PDF-1.4\n1 0 obj".toByteArray(), ""))
        assertEquals(Extraction.NotHtml, ArticleExtractor.extract(P1.toByteArray(), "application/json"))
        assertEquals(Extraction.NotHtml, ArticleExtractor.extract(page("<p>$P1</p>"), "video/mp4"))
        assertEquals(Extraction.NotHtml, ArticleExtractor.extract(page("<p>$P1</p>").withNul(), ""))
        assertEquals(Extraction.Empty, ArticleExtractor.extract(page("<p>$P1</p>"), ""))
    }

    private fun titleOf(html: String): String =
        (ArticleExtractor.extract(page(html), "text/html") as Extraction.Body).title

    private fun page(inner: String): ByteArray =
        ("<!doctype html><html><body>" + inner + "</body></html>").toByteArray()

    private fun ByteArray.withNul(): ByteArray = byteArrayOf(0) + this

    private companion object {
        const val P1 = "The committee agreed that the new measures would take effect before the winter ended."
        const val P2 = "Members of the panel said the review had run far longer than anyone had expected it to."
        const val P3 = "Officials argued that the funding shortfall left the programme with almost no room to move."
        const val P4 = "Several witnesses asked whether the same findings could have been reached with a cheaper study."
        const val P5 = "The chair closed the session by promising a written answer before the house rose for the recess."
        const val SHORT = "The report was very long."
    }
}
