package com.immerlex.core.corpus

import com.immerlex.core.ai.LlmClient
import com.immerlex.core.ai.ProbeFailure
import com.immerlex.core.ai.ProbeResult
import com.immerlex.core.db.CorpusSentenceTextRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeTranslateSink(private val rows: List<CorpusSentenceTextRow>) : CorpusTranslateSink {
    val saved = mutableListOf<CorpusTranslationEntry>()

    override suspend fun pending(articleId: Long): List<CorpusSentenceTextRow> = rows

    override suspend fun save(entries: List<CorpusTranslationEntry>) {
        saved += entries
    }
}

private class FakeTranslateClient(private val responses: List<String>) : LlmClient {
    var calls = 0
    val prompts = mutableListOf<String>()

    override suspend fun complete(system: String, user: String): String {
        prompts += user
        val response = responses[minOf(calls, responses.lastIndex)]
        calls++
        if (response == THROW) throw IllegalStateException("上游错误")
        return response
    }

    override suspend fun probe(): ProbeResult = ProbeResult(ProbeFailure.NONE)

    companion object {
        const val THROW = "\u0000throw"
    }
}

class CorpusTranslateServiceTest {

    private fun rows(count: Int): List<CorpusSentenceTextRow> =
        (1..count).map { CorpusSentenceTextRow(it.toLong(), "Sentence number $it.") }

    private fun items(vararg pairs: Pair<Int, String>): String =
        """{"items":[""" + pairs.joinToString(",") { (i, zh) -> """{"i":$i,"zh":"$zh"}""" } + "]}"

    @Test
    fun atranslateAllWritesEverySentenceAndReportsWhereItGotTo() = runBlocking {
        val sink = FakeTranslateSink(rows(3))
        val client = FakeTranslateClient(listOf(items(1 to "第一句。", 2 to "第二句。", 3 to "第三句。")))
        val progress = mutableListOf<Pair<Int, Int>>()

        val outcome = CorpusTranslateService(sink, { client }).translateAll(1L) { done, total ->
            progress += done to total
        }

        assertEquals(TranslateOutcome.Done(translated = 3, remaining = 0), outcome)
        assertEquals(listOf(1L to "第一句。", 2L to "第二句。", 3L to "第三句。"), sink.saved.map { it.sentenceId to it.zh })
        assertEquals(listOf(3 to 3), progress)
        assertTrue(client.prompts.single().contains("Sentence number 3."))
    }

    @Test
    fun aBadBatchStopsThereAndKeepsWhatWasAlreadySaved() = runBlocking {
        val sink = FakeTranslateSink(rows(25))
        val firstBatch = (1..20).map { it to "第 $it 句。" }.toTypedArray()
        val client = FakeTranslateClient(listOf(items(*firstBatch), "这不是 JSON"))
        val progress = mutableListOf<Pair<Int, Int>>()

        val outcome = CorpusTranslateService(sink, { client }).translateAll(1L) { done, total ->
            progress += done to total
        }

        assertEquals(TranslateOutcome.Done(translated = 20, remaining = 5), outcome)
        assertEquals(20, sink.saved.size)
        assertEquals(2, client.calls)
        assertEquals(listOf(20 to 25), progress)
    }

    @Test
    fun aBatchThatComesBackShortOnlyLeavesTheMissingOnesForNextTime() = runBlocking {
        val sink = FakeTranslateSink(rows(3))
        val client = FakeTranslateClient(listOf(items(1 to "第一句。", 3 to "第三句。")))

        val outcome = CorpusTranslateService(sink, { client }).translateAll(1L)

        assertEquals(TranslateOutcome.Done(translated = 2, remaining = 1), outcome)
        assertEquals(listOf(1L, 3L), sink.saved.map { it.sentenceId })
    }

    @Test
    fun aFirstBatchThatTranslatesNothingIsReportedAsUnavailable() = runBlocking {
        val sink = FakeTranslateSink(rows(2))
        val client = FakeTranslateClient(listOf(items()))

        val outcome = CorpusTranslateService(sink, { client }).translateAll(1L)

        assertEquals(TranslateOutcome.Unavailable, outcome)
        assertTrue(sink.saved.isEmpty())
    }

    @Test
    fun withoutAKeyNothingIsAskedOrWritten() = runBlocking {
        val sink = FakeTranslateSink(rows(2))
        val client = FakeTranslateClient(listOf(items(1 to "一", 2 to "二")))

        val outcome = CorpusTranslateService(sink, { client }, aiUsable = { false }).translateAll(1L)

        assertEquals(TranslateOutcome.Unavailable, outcome)
        assertEquals(0, client.calls)
        assertTrue(sink.saved.isEmpty())
    }

    @Test
    fun anArticleThatIsAlreadyFullyTranslatedDoesNothing() = runBlocking {
        val sink = FakeTranslateSink(emptyList())
        val client = FakeTranslateClient(listOf(items()))

        val outcome = CorpusTranslateService(sink, { client }).translateAll(1L)

        assertEquals(TranslateOutcome.Done(translated = 0, remaining = 0), outcome)
        assertEquals(0, client.calls)
    }

    @Test
    fun aNetworkErrorOnTheFirstBatchIsUnavailableNotACrash() = runBlocking {
        val sink = FakeTranslateSink(rows(2))
        val client = FakeTranslateClient(listOf(FakeTranslateClient.THROW))

        val outcome = CorpusTranslateService(sink, { client }).translateAll(1L)

        assertEquals(TranslateOutcome.Unavailable, outcome)
        assertTrue(sink.saved.isEmpty())
    }
}
