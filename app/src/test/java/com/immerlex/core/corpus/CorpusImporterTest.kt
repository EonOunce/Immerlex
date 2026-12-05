package com.immerlex.core.corpus

import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 三条导入路共同的契约：一篇要么整篇进去、要么一篇都不进；重复导入按正文哈希跳过；
 * 每一种失败报的是它自己那一件机器事（连不上 / 不是网页 / 认不出正文 / 库写坏了）。
 *
 * `CorpusFetch` 与 `import` 就是这一层的两个边界：测试里一个是内存里的字节，一个是列表。
 */
class CorpusImporterTest {

    @Test
    fun apastedBodyBecomesOneArticleNamedAfterItsTitleOrItsFirstLine() {
        val store = FakeStore()
        val importer = importer(store)

        val named = importer.paste("  灯下的信  ", "$P1\n$P2").mustStore()
        importer.paste("", "$P3\n$P4")

        assertEquals(1, named.added)
        assertEquals(2, named.sentences)
        assertEquals("text", store.drafts[0].sourceType)
        assertEquals("灯下的信", store.drafts[0].title)
        assertEquals("", store.drafts[0].url)
        // 没给标题就取正文第一行，至少这一篇在列表里认得出名字。
        assertEquals("Officials argued that the funding shortfall left the program", store.drafts[1].title)
    }

    /** 原文页要把句子拼回段落，所以入库时每一句都得带着自己那个自然段的编号。 */
    @Test
    fun everySentenceKeepsTheParagraphItCameFrom() {
        val store = FakeStore()

        importer(store).paste("分段的", "$P1\n\n$P2")

        assertEquals(listOf(P1, P2), store.drafts[0].sentences.map { it.text })
        assertEquals(listOf(0, 1), store.drafts[0].sentences.map { it.paragraph })
    }

    @Test
    fun anEmptyPasteIsRefusedWithoutWritingAnything() {
        val store = FakeStore()

        assertEquals(CorpusFailure.EMPTY_BODY, importer(store).paste("标题", "  \n  ").mustFail())
        assertTrue(store.drafts.isEmpty())
    }

    @Test
    fun reimportingTheSameTextAddsNoSecondArticle() {
        val store = FakeStore()
        val importer = importer(store)

        assertEquals(1, importer.paste("同一篇", "$P1\n$P2").mustStore().added)
        val again = importer.paste("换了个标题", "$P1\n$P2").mustStore()

        assertEquals(0, again.added)
        assertEquals(1, again.skipped)
        assertEquals(1, store.drafts.size)
    }

    @Test
    fun aBadUrlIsRefusedBeforeTheNetworkIsTouched() {
        val fetch = FakeFetch()

        listOf("mailto:who@example.com", "javascript:alert(1)", "not a url at all").forEach {
            assertEquals(CorpusFailure.BAD_URL, importer(FakeStore(), fetch).grab(it).mustFail())
        }
        assertTrue(fetch.asked.isEmpty())
    }

    @Test
    fun trackingParametersAndCapitalHostsDoNotMakeTwoArticlesOfOneUrl() {
        val fetch = FakeFetch()
        val importer = importer(FakeStore(), fetch)

        assertEquals(1, importer.grab("https://Example.COM/Review.Long?utm_source=n&b=2&a=1").mustStore().added)
        val second = importer.grab("https://example.com:443/Review.Long?a=1&b=2&gclid=x").mustStore()

        assertEquals(0, second.added)
        assertEquals(1, second.skipped)
        // 取回来的已经是化简过的那一份：主机、默认端口与参数顺序都不参与去重。
        assertEquals(listOf(CANONICAL, CANONICAL), fetch.asked)
    }

    @Test
    fun aUrlImportKeepsItsOwnSourceUrlAndCanonicalAddress() {
        val store = FakeStore()

        importer(store).grab("https://www.theguardian.com/education/the-long-review").mustStore()

        val draft = store.drafts.single()
        assertEquals("url", draft.sourceType)
        assertEquals("theguardian.com", draft.source)
        assertEquals("https://www.theguardian.com/education/the-long-review", draft.url)
        assertEquals(draft.url, draft.sourceKey)
        assertEquals(listOf(P1, P2, P3, P4), draft.body.split("\n\n"))
    }

    @Test
    fun aWebPageWhoseBodyCannotBeRecognisedIsRefusedNotGuessed() {
        val store = FakeStore()
        val shell = "<!doctype html><html><body><nav><a>Home</a></nav><div>Subscribe now</div></body></html>"

        val pdf = importer(store, FakeFetch(PDF, "application/pdf")).grab(SOME)
        val thin = importer(store, FakeFetch(shell.toByteArray(), "text/html")).grab(SOME)

        assertEquals(CorpusFailure.UNSUPPORTED, pdf.mustFail())
        assertEquals(CorpusFailure.EMPTY_BODY, thin.mustFail())
        assertTrue(store.drafts.isEmpty())
    }

    @Test
    fun networkFailuresKeepTheirOwnMachineCodes() {
        assertEquals(CorpusFailure.TIMEOUT, failingWith(SocketTimeoutException()))
        assertEquals(CorpusFailure.TLS, failingWith(SSLHandshakeException("bad cert")))
        assertEquals(CorpusFailure.UNREACHABLE, failingWith(IOException("no route")))
        assertEquals(
            CorpusFailure.HTTP,
            importer(FakeStore(), FakeFetch(failure = CorpusFetchException(CorpusFailure.HTTP, "HTTP 503")))
                .grab(SOME).mustFail(),
        )
    }

    @Test
    fun anHttpRefusalRemembersTheStatusCodeSoTheMessageCanNameIt() {
        val fetch = FakeFetch(
            failure = CorpusFetchException(CorpusFailure.HTTP, "GET x -> HTTP 403", httpStatus = 403),
        )

        val failed = importer(FakeStore(), fetch).grab(SOME) as CorpusSyncOutcome.Failed

        assertEquals(CorpusFailure.HTTP, failed.failure)
        assertEquals(403, failed.httpStatus)
    }

    @Test
    fun cancellingWhileWaitingForAPageIsNotReportedAsAFailedImport() {
        val importer = importer(FakeStore(), FakeFetch(failure = CancellationException()))

        var cancelled = false
        try {
            runBlocking { importer.importUrl(SOME) }
        } catch (e: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun guardianNeedsAKeyBeforeItAsksAnything() {
        val fetch = FakeFetch(BODY.toByteArray(), "application/json")

        val outcome = importer(FakeStore(), fetch).browse("", GuardianSection.WORLD)

        assertEquals(CorpusFailure.NOT_CONFIGURED, (outcome as GuardianBrowse.Failed).failure)
        assertTrue(fetch.asked.isEmpty())
    }

    @Test
    fun browsingAsksForTheChosenSectionAndWritesNothingYet() {
        val store = FakeStore()
        val json = search(story("a/one", LONG_EN), story("a/two", LONG_ZH))
        val fetch = FakeFetch(json.toByteArray(), "application/json")

        val listed = importer(store, fetch).browse("abc123", GuardianSection.CULTURE) as GuardianBrowse.Listed

        assertEquals(listOf("a/one", "a/two"), listed.stories.map { it.id })
        // 一秒一次的档位：取一栏就是一次 GET，一篇都还没写进库。
        assertEquals(1, fetch.asked.size)
        assertTrue(fetch.asked.single().contains("&section=culture"))
        assertTrue(store.drafts.isEmpty())
    }

    @Test
    fun aGuardianPageThatCannotBeReadIsAFailureButAnEmptyOneIsJustAnEmptyList() {
        val unreadable = importer(FakeStore(), FakeFetch("not json".toByteArray(), "application/json"))
            .browse("k", GuardianSection.WORLD) as GuardianBrowse.Failed
        val empty = importer(FakeStore(), FakeFetch(BODY.toByteArray(), "application/json"))
            .browse("k", GuardianSection.WORLD) as GuardianBrowse.Listed

        assertEquals(CorpusFailure.RESPONSE, unreadable.failure)
        assertTrue(empty.stories.isEmpty())
    }

    @Test
    fun pickingFromThatPageStoresOnlyThePickedStoriesAndSendsNoSecondRequest() {
        val store = FakeStore()
        val json = search(story("a/one", LONG_EN), story("a/two", LONG_ZH), story("a/three", LONG_ALT))
        val fetch = FakeFetch(json.toByteArray(), "application/json")
        val importer = importer(store, fetch)
        val listed = (importer.browse("abc123", GuardianSection.SCIENCE) as GuardianBrowse.Listed).stories

        val outcome = importer.take(listed.filter { it.id != "a/two" }).mustStore()

        assertEquals(2, outcome.added)
        assertEquals(listOf("a/one", "a/three"), store.drafts.map { it.sourceKey })
        assertEquals("guardian", store.drafts[0].sourceType)
        assertEquals("The Guardian", store.drafts[0].source)
        assertEquals("https://www.theguardian.com/a/one", store.drafts[0].url)
        assertTrue(store.drafts[0].licenseNote.isNotBlank())
        // 取正文的那一次 GET 已经做完了，挑完再导入不该多发一个请求。
        assertEquals(1, fetch.asked.size)

        val again = importer.take(listed.filter { it.id != "a/two" }).mustStore()
        assertEquals(0, again.added)
        assertEquals(2, again.skipped)
        assertEquals(2, store.drafts.size)
    }

    @Test
    fun aBrokenDatabaseStopsThatBatchButKeepsTheStoriesAlreadyStored() {
        val store = FakeStore(failFor = "a/two")
        val json = search(story("a/one", LONG_EN), story("a/two", LONG_ZH))
        val importer = importer(store, FakeFetch(json.toByteArray(), "application/json"))
        val listed = (importer.browse("abc123", GuardianSection.WORLD) as GuardianBrowse.Listed).stories

        val outcome = importer.take(listed)

        assertEquals(CorpusFailure.LOCAL, outcome.mustFail())
        // 前面那一篇是真的进来了（它自己的事务已经提交），第二篇一个字都没写。
        assertEquals(listOf("a/one"), store.drafts.map { it.sourceKey })
    }

    @Test
    fun corpusVocabularyIsTheSyllabusPlusEveryWordBankSurfacePlusContractions() {
        val vocabulary = CorpusVocabulary(
            wordBank = { listOf("Harbour ", "RELUCTANT", "lantern") },
            syllabus = { setOf("ephemeral", "ubiquitous") },
        )

        val known = runBlocking { vocabulary.knownWords() }

        assertTrue(known.containsAll(listOf("ephemeral", "ubiquitous", "harbour", "reluctant", "lantern")))
        // 缩写词典里一个标签都没有，不自己列出来就成了句句冒假生词。
        assertTrue(known.contains("don't"))
        assertTrue(known.contains("o'clock"))
    }

    /** 弯引号与所有格不换算就认不出来：`don’t` 对上 `don't`，`government's` 对上 `government`。 */
    @Test
    fun theKnownPredicateFoldsCurlyApostrophesAndPossessives() {
        val known = runBlocking {
            CorpusVocabulary(wordBank = { listOf("government") }, syllabus = { emptySet() }).predicate()
        }

        assertTrue(known("government"))
        assertTrue(known("don’t"))
        assertTrue(known("government’s"))
        assertTrue(known("it's"))
        assertFalse(known("ministry's"))
    }

    private fun failingWith(e: Throwable): CorpusFailure =
        importer(FakeStore(), FakeFetch(failure = e)).grab(SOME).mustFail()

    private fun importer(store: FakeStore, fetch: CorpusFetch = FakeFetch()) = CorpusImporter(
        fetch = fetch,
        import = store.asFunction(),
        vocabulary = CorpusVocabulary(wordBank = { emptyList() }, syllabus = { setOf("river", "committee") }),
    )

    /** 三条路都是 suspend 的：测试在 IO 边界外一次性跑完，断言照旧写在测试里。 */
    private fun CorpusImporter.paste(title: String, body: String) = runBlocking { importText(title, body) }

    private fun CorpusImporter.grab(url: String) = runBlocking { importUrl(url) }

    private fun CorpusImporter.browse(key: String, section: GuardianSection) =
        runBlocking { browseGuardian(key, section) }

    private fun CorpusImporter.take(stories: List<GuardianStory>) = runBlocking { importGuardianStories(stories) }

    private fun CorpusSyncOutcome.mustStore(): CorpusSyncOutcome.Stored = this as CorpusSyncOutcome.Stored

    private fun CorpusSyncOutcome.mustFail(): CorpusFailure = (this as CorpusSyncOutcome.Failed).failure

    /** 假仓库：去重判据与 [CorpusRepository] 一致——同一份正文第二次进来只报「已经有了」。 */
    private class FakeStore(private val failFor: String = "") {
        val drafts = mutableListOf<CorpusArticleDraft>()
        private val hashes = mutableSetOf<String>()

        fun asFunction(): suspend (CorpusArticleDraft) -> CorpusImportOutcome = { draft ->
            check(draft.sourceKey != failFor) { "database is closed" }
            if (!hashes.add(CorpusHash.sha256(CorpusText.normalize(draft.body)))) {
                CorpusImportOutcome.AlreadyImported
            } else {
                drafts += draft
                CorpusImportOutcome.Imported(
                    articleId = drafts.size.toLong(),
                    sentenceCount = draft.sentences.size,
                    replaced = false,
                )
            }
        }
    }

    private class FakeFetch(
        private val bytes: ByteArray = PAGE,
        private val contentType: String = "text/html",
        private val failure: Throwable? = null,
    ) : CorpusFetch {
        val asked = mutableListOf<String>()

        override suspend fun get(url: String): CorpusResponse {
            asked += url
            failure?.let { throw it }
            return CorpusResponse(bytes, contentType)
        }
    }

    private fun search(vararg stories: String): String =
        "{\"response\":{\"status\":\"ok\",\"userTier\":\"developer\",\"total\":${stories.size}," +
            "\"pageSize\":10,\"currentPage\":1,\"pages\":1,\"orderBy\":\"newest\"," +
            "\"results\":[${stories.joinToString(",")}]}}"

    private fun story(id: String, body: String): String =
        "{\"id\":\"$id\",\"webTitle\":\"$id\",\"webUrl\":\"https://www.theguardian.com/$id\"," +
            "\"webPublicationDate\":\"2026-11-30T08:15:00Z\",\"fields\":{\"bodyText\":\"$body\"}}"

    private companion object {
        const val SOME = "https://example.com/a"
        const val CANONICAL = "https://example.com/Review.Long?a=1&b=2"

        const val P1 = "The committee agreed that the new measures would take effect before the winter ended."
        const val P2 = "Members of the panel said the review had run far longer than anyone had expected it to."
        const val P3 = "Officials argued that the funding shortfall left the programme with almost no room to move this year."
        const val P4 = "Several witnesses asked whether the same findings could have been reached with a cheaper study alone."

        val PAGE = ("<!doctype html><html><body><article><h1>Long Review</h1>" +
            "<p>$P1</p><p>$P2</p><p>$P3</p><p>$P4</p></article></body></html>").toByteArray()
        val PDF = "%PDF-1.4\n1 0 obj".toByteArray()

        // Guardian 只收正文够长的那几篇（400 字闸门），所以这里的串必须够长。
        val LONG_EN = "$P1 $P2 $P1 $P2 $P1 $P2 $P1 $P2"
        val LONG_ZH = "$P3 $P4 $P3 $P4 $P3 $P4"

        /** 换个顺序就是另一篇：整篇去重认的是归一化后的正文，不是句子清单。 */
        val LONG_ALT = "$P2 $P1 $P2 $P1 $P2 $P1 $P2 $P1"

        val BODY = """{"response":{"status":"ok","results":[]}}"""
    }
}
