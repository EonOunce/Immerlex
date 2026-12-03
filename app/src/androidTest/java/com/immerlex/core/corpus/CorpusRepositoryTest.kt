package com.immerlex.core.corpus

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.immerlex.core.db.CorpusExplainEntity
import com.immerlex.core.db.CorpusPracticeEntity
import com.immerlex.core.db.ImmerlexDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 语料入库的真实约束在真库上：唯一索引判重复、同一事务里整篇回滚、删文章靠外键级联清干净。
 * 内存库显式挂 [ImmerlexDatabase.FOREIGN_KEYS]——SQLite 默认不强制外键，Room 只把级联写进 schema。
 */
@RunWith(AndroidJUnit4::class)
class CorpusRepositoryTest {

    private lateinit var db: ImmerlexDatabase
    private lateinit var repo: CorpusRepository

    @Before
    fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            ImmerlexDatabase::class.java,
        )
            .addCallback(ImmerlexDatabase.FOREIGN_KEYS)
            .allowMainThreadQueries()
            .build()
        repo = CorpusRepository(db)
    }

    @After
    fun closeDatabase() {
        db.close()
    }

    @Test
    fun theSameBodyIsNeverWrittenTwice() = runBlocking {
        val first = repo.import(draft(body = "  The harbour  was quiet.\n"))
        assertTrue(first is CorpusImportOutcome.Imported)

        // 只差首尾空白与换行：折叠之后是同一份正文，不该再写第二篇。
        val again = repo.import(draft(body = "The harbour was quiet."))

        assertTrue(again is CorpusImportOutcome.AlreadyImported)
        assertEquals(1, repo.stats().articles)
        assertEquals(1, repo.stats().sentences)
    }

    @Test
    fun changedBodyFromTheSameSourceReplacesTheOldArticle() = runBlocking {
        val first = repo.import(draft(body = "The harbour was quiet.", sentence = "The harbour was quiet."))
        assertTrue((first as CorpusImportOutcome.Imported).replaced.not())

        val second = repo.import(
            draft(
                body = "The harbour was loud.",
                sentence = "The harbour was loud.",
                tokens = listOf(CorpusTokenDraft("loud", "loud")),
            ),
        ) as CorpusImportOutcome.Imported

        assertTrue("同一来源换了正文就该整篇换掉", second.replaced)
        assertNotEquals("旧文章这一篇已经被删掉", first.articleId, second.articleId)
        assertEquals(1, repo.stats().articles)
        assertEquals(1, repo.stats().sentences)
        val kept = db.corpusSentenceDao().byArticle(second.articleId).single()
        assertEquals("The harbour was loud.", kept.text)
        assertEquals("旧句子的 token 必须随旧文章一起没了", 1, db.corpusTokenDao().count())
    }

    @Test
    fun aSentenceRepeatedInsideOneArticleIsStoredOnce() = runBlocking {
        val outcome = repo.import(
            draft(
                body = "Same. Other. Same again.",
                sentences = listOf(
                    sentenceWithChunks("Same."),
                    sentenceWithChunks("Other."),
                    // 网页正文里图片说明会出现两遍：第二遍必须并到第一遍那一行，
                    // 否则 (articleId, textHash) 唯一索引一挡，整篇都进不了库。
                    sentenceWithChunks("Same."),
                    // 只差空白：折叠后是同一句，走的也是同一个 textHash。
                    sentenceWithChunks("  Other. "),
                ),
            ),
        ) as CorpusImportOutcome.Imported

        assertEquals(2, outcome.sentenceCount)
        assertEquals(2, repo.stats().sentences)
        val kept = db.corpusSentenceDao().byArticle(outcome.articleId)
        assertEquals(listOf(0, 1), kept.map { it.seq })
        assertEquals(listOf("Same.", "Other."), kept.map { it.text })
        assertEquals("重复的那一句不能带进第二份块", 2, db.corpusChunkDao().count())

        // 进度只挂在那一句上，不会因为正文里出现过两遍就分成两行。
        db.corpusPracticeDao().upsert(CorpusPracticeEntity(sentenceId = kept.first().id, visits = 1))
        repo.delete(outcome.articleId)
        assertEquals(0, db.corpusPracticeDao().count())
    }

    @Test
    fun deletingAnArticleCascadesThroughEveryChildTable() = runBlocking {
        val outcome = repo.import(
            draft(
                body = "The harbour was quiet.",
                sentence = "The harbour was quiet.",
                tokens = listOf(
                    CorpusTokenDraft("harbour", "harbour"),
                    CorpusTokenDraft("quiet", "quiet"),
                ),
                chunks = listOf(
                    CorpusChunkDraft("The harbour", "length", 2),
                    CorpusChunkDraft("was quiet.", "whole", 2),
                ),
            ),
        ) as CorpusImportOutcome.Imported
        val sentenceId = db.corpusSentenceDao().byArticle(outcome.articleId).single().id
        db.corpusPracticeDao().upsert(CorpusPracticeEntity(sentenceId = sentenceId, visits = 2, solves = 1))
        db.corpusExplainDao().upsert(
            CorpusExplainEntity(sentenceId = sentenceId, signature = "sig", text = "was 接错了", createdAtSec = 1),
        )

        repo.delete(outcome.articleId)

        assertEquals(0, repo.stats().articles)
        assertEquals(0, repo.stats().sentences)
        assertEquals(0, db.corpusTokenDao().count())
        assertEquals(0, db.corpusChunkDao().count())
        assertEquals(0, db.corpusPracticeDao().count())
        assertEquals(0, db.corpusExplainDao().count())
    }

    @Test
    fun anImportedSentenceKeepsItsTokensAndChunkOrder() = runBlocking {
        val outcome = repo.import(
            draft(
                body = "Although the harbour was quiet, the gulls kept crying.",
                sentence = "Although the harbour was quiet, the gulls kept crying.",
                tokens = listOf(
                    CorpusTokenDraft("although", "although"),
                    CorpusTokenDraft("harbour", "harbour"),
                    CorpusTokenDraft("quiet", "quiet"),
                    CorpusTokenDraft("gull", "gulls"),
                    CorpusTokenDraft("keep", "kept"),
                    CorpusTokenDraft("cry", "crying"),
                ),
                chunks = listOf(
                    CorpusChunkDraft("Although", "subordinator", 1),
                    CorpusChunkDraft("the harbour was quiet,", "punct", 4),
                    CorpusChunkDraft("the gulls kept crying.", "whole", 4),
                ),
                hasClause = true,
            ),
        ) as CorpusImportOutcome.Imported

        val sentence = db.corpusSentenceDao().byArticle(outcome.articleId).single()
        assertEquals(6, sentence.tokenCount)
        assertTrue(sentence.hasClause)
        val chunks = db.corpusChunkDao().bySentence(sentence.id)
        assertEquals(listOf("Although", "the harbour was quiet,", "the gulls kept crying."), chunks.map { it.text })
        assertEquals(listOf(0, 1, 2), chunks.map { it.seq })

        val summaries = repo.summaries()
        assertEquals(1, summaries.size)
        assertEquals(1, summaries.single().sentenceCount)
    }

    private fun draft(
        body: String,
        sentence: String = "The harbour was quiet.",
        sentences: List<CorpusSentenceDraft>? = null,
        tokens: List<CorpusTokenDraft> = emptyList(),
        chunks: List<CorpusChunkDraft> = emptyList(),
        hasClause: Boolean = false,
    ) = CorpusArticleDraft(
        sourceType = "url",
        sourceKey = "https://example.com/world/2026/dec/01/harbour",
        title = "Harbour",
        body = body,
        source = "测试外刊",
        url = "https://example.com/world/2026/dec/01/harbour",
        sentences = sentences ?: listOf(
            CorpusSentenceDraft(text = sentence, tokens = tokens, chunks = chunks, hasClause = hasClause),
        ),
    )

    /** 一句带一个块：块数数得出来，才看得出重复的那一句没有被写进第二行。 */
    private fun sentenceWithChunks(text: String) = CorpusSentenceDraft(
        text = text,
        chunks = listOf(CorpusChunkDraft(text, "whole", 1)),
    )
}
