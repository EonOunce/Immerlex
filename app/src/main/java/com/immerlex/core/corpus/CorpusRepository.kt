package com.immerlex.core.corpus

import androidx.room.withTransaction
import com.immerlex.core.db.CorpusArticleEntity
import com.immerlex.core.db.CorpusChunkEntity
import com.immerlex.core.db.CorpusReadDayEntity
import com.immerlex.core.db.CorpusSentenceEntity
import com.immerlex.core.db.CorpusSentenceTextRow
import com.immerlex.core.db.CorpusTokenEntity
import com.immerlex.core.db.CorpusTranslationEntity
import com.immerlex.core.db.ImmerlexDatabase
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 外刊语料唯一写入口。一篇的正文、句子、token、chunk 全在一个事务里写：
 * 中途任何一步失败整篇回滚，不会留下"有文章没句子"的半篇。
 *
 * 重复判定按 `contentHash`：同一来源内容没变直接跳过；内容变了才在同一事务里
 * 删掉旧的那篇（句子 / token / chunk / 进度 / 解释随外键级联一起没）再写新的。
 * 一篇**内部**重复的句子另算，见 [distinctSentences]。
 */
class CorpusRepository(private val db: ImmerlexDatabase) {
    private val articles get() = db.corpusArticleDao()
    private val sentences get() = db.corpusSentenceDao()
    private val tokens get() = db.corpusTokenDao()
    private val chunks get() = db.corpusChunkDao()
    private val translations get() = db.corpusTranslationDao()
    private val readDays get() = db.corpusReadDayDao()

    suspend fun import(draft: CorpusArticleDraft): CorpusImportOutcome = withContext(Dispatchers.IO) {
        val bodyHash = CorpusHash.sha256(CorpusText.normalize(draft.body))
        db.withTransaction {
            if (articles.byContentHash(bodyHash) != null) {
                return@withTransaction CorpusImportOutcome.AlreadyImported
            }
            val previous = articles.bySource(draft.sourceType, draft.sourceKey)
            if (previous != null) articles.delete(previous.id)
            val atSec = Instant.now().epochSecond
            val articleId = articles.insert(
                CorpusArticleEntity(
                    sourceType = draft.sourceType,
                    sourceKey = draft.sourceKey,
                    title = draft.title,
                    source = draft.source,
                    url = draft.url,
                    publishedAtSec = draft.publishedAtSec,
                    importedAtSec = atSec,
                    licenseNote = draft.licenseNote,
                    contentHash = bodyHash,
                ),
            )
            val kept = distinctSentences(draft.sentences)
            kept.forEachIndexed { seq, sentence -> insertSentence(articleId, seq, sentence, atSec) }
            CorpusImportOutcome.Imported(
                articleId = articleId,
                sentenceCount = kept.size,
                replaced = previous != null,
            )
        }
    }

    suspend fun delete(articleId: Long) = withContext(Dispatchers.IO) { articles.delete(articleId) }

    /**
     * 原文页的一屏。正文不单独存，段落由句子按 `paragraph` 重拼——所以顺序就是入库顺序。
     *
     * v22 之前导入的文章每句 `paragraph` 都是 0，整篇读起来就是一大块；重新导入一次才分段。
     */
    suspend fun read(articleId: Long): CorpusArticleRead? = withContext(Dispatchers.IO) {
        val article = articles.byId(articleId) ?: return@withContext null
        val rows = sentences.paragraphsOf(articleId)
        CorpusArticleRead(
            title = article.title,
            url = article.url,
            source = article.source,
            paragraphs = rows.groupBy { it.paragraph }.map { (index, lines) ->
                CorpusParagraph(
                    index = index,
                    lines = lines.map {
                        CorpusLine(it.sentenceId, it.text, it.readAtSec != null, it.zh, it.engagedAtSec != null)
                    },
                )
            },
            sentenceCount = rows.size,
            translated = translations.countByArticle(articleId),
            lastReadSentenceId = article.lastReadSentenceId,
        )
    }

    /**
     * 读到哪一段就整段落一次"读过"。只写第一次，也不碰同步指纹里那一列；
     * 同一次里把这一段的词数记到当天、把阅读位置挪到这一段末尾，所以阅读统计与
     * "上次读到哪"都出自这一处，界面不另记。
     */
    suspend fun markParagraphRead(articleId: Long, paragraph: Int, at: Instant) =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val unread = sentences.unreadInParagraph(articleId, paragraph)
                sentences.markParagraphRead(articleId, paragraph, at.epochSecond)
                if (unread.isNotEmpty()) {
                    val epochDay = at.atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
                    readDays.insertAll(
                        sentences.wordsOf(unread).map {
                            CorpusReadDayEntity(epochDay = epochDay, sentenceId = it.sentenceId, words = it.words)
                        },
                    )
                }
                sentences.lastIdInParagraph(articleId, paragraph)?.let { articles.updateLastRead(articleId, it) }
            }
        }

    /**
     * 单句「真的读过」：点词查意思或长按看译文时写一次。
     * 第一次动手时顺手把 `readAtSec` 与当天的阅读量也补上（这一句之前可能只是滑过），
     * 已经读过的不重复记账。返回是否第一次。
     */
    suspend fun markEngaged(articleId: Long, sentenceId: Long, at: Instant): Boolean =
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val first = sentences.markEngaged(sentenceId, at.epochSecond) > 0
                if (first && sentences.markSentenceRead(sentenceId, at.epochSecond) > 0) {
                    val epochDay = at.atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
                    readDays.insertAll(
                        sentences.wordsOf(listOf(sentenceId)).map {
                            CorpusReadDayEntity(epochDay = epochDay, sentenceId = it.sentenceId, words = it.words)
                        },
                    )
                }
                first
            }
        }

    /** 这几句已有的中文译文；长难句的中文题面优先用现成的，缺的再问一次模型。 */
    suspend fun translationsOf(ids: List<Long>): Map<Long, String> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) emptyMap() else sentences.translationsOf(ids).associate { it.sentenceId to it.zh }
    }

    /** 今天还能练的长难句数：读过、切得出块、今天还没练过。 */
    suspend fun availablePlayableCount(dayStartSec: Long): Int =
        withContext(Dispatchers.IO) { sentences.availablePlayableCount(dayStartSec) }

    /**
     * 「读完了」：整篇一次记成读过。没读过的句子才进当天的阅读量，已经读过的不会重复累加；
     * 阅读位置挪到全篇最后一句。长难句练习下一次就会看到这一篇。
     */
    suspend fun markArticleRead(articleId: Long, at: Instant) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val unread = sentences.unreadInArticle(articleId)
            sentences.markArticleRead(articleId, at.epochSecond)
            if (unread.isNotEmpty()) {
                val epochDay = at.atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
                readDays.insertAll(
                    sentences.wordsOf(unread).map {
                        CorpusReadDayEntity(epochDay = epochDay, sentenceId = it.sentenceId, words = it.words)
                    },
                )
            }
            sentences.lastSentenceId(articleId)?.let { articles.updateLastRead(articleId, it) }
        }
    }

    /** 阅读统计：读过几篇 / 多少词 / 今天多少词 / 最近 [days] 天每天多少词。 */
    suspend fun readStats(at: Instant, days: Int = 30): CorpusReadStats = withContext(Dispatchers.IO) {
        val today = at.atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
        val daily = readDays.dailySince(today - (days - 1))
        CorpusReadStats(
            articles = sentences.readArticleCount(),
            words = sentences.readWordCount(),
            todayWords = daily.firstOrNull { it.epochDay == today }?.words ?: 0,
            daily = daily.map { CorpusReadDay(it.epochDay, it.words) },
        )
    }

    /** 上次读到哪一句；0 = 还没读过，原文页从头开始。 */
    suspend fun lastReadSentenceId(articleId: Long): Long =
        withContext(Dispatchers.IO) { articles.lastReadSentenceId(articleId) ?: 0 }

    suspend fun untranslated(articleId: Long): List<CorpusSentenceTextRow> =
        withContext(Dispatchers.IO) { sentences.untranslated(articleId) }

    /** 译文逐句落库：一次问一批、写一批，中途断掉前面那几句照旧留下。 */
    suspend fun saveTranslations(entries: List<CorpusTranslationEntry>) = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext
        val atSec = Instant.now().epochSecond
        translations.upsertAll(entries.map { CorpusTranslationEntity(it.sentenceId, it.zh, atSec) })
    }

    suspend fun stats(): CorpusStats = withContext(Dispatchers.IO) {
        CorpusStats(
            articles = articles.count(),
            sentences = sentences.count(),
            playable = sentences.playableCount(),
            readPlayable = sentences.readPlayableCount(),
        )
    }

    suspend fun summaries(): List<CorpusArticleSummary> = withContext(Dispatchers.IO) {
        articles.summaries().map {
            CorpusArticleSummary(
                id = it.id,
                title = it.title,
                source = it.source,
                url = it.url,
                importedAtSec = it.importedAtSec,
                sentenceCount = it.sentenceCount,
            )
        }
    }

    /**
     * 一篇里重复出现的一句只留一句。`corpus_sentence` 对 (articleId, textHash) 有唯一索引，
     * 而网页正文里图片说明常常出现两遍——不去重，整篇都写不进去。
     * 练习进度挂在句子 id 上，同一句留两行只会把一份记录拆成两处，所以留第一句。
     */
    private fun distinctSentences(list: List<CorpusSentenceDraft>): List<CorpusSentenceDraft> {
        val seen = HashSet<String>()
        return list.filter { seen.add(CorpusHash.sha256(CorpusText.normalize(it.text))) }
    }

    private suspend fun insertSentence(articleId: Long, seq: Int, draft: CorpusSentenceDraft, atSec: Long) {
        val text = CorpusText.normalize(draft.text)
        val sentenceId = sentences.insert(
            CorpusSentenceEntity(
                articleId = articleId,
                seq = seq,
                text = text,
                textHash = CorpusHash.sha256(text),
                tokenCount = draft.tokens.size,
                paragraph = draft.paragraph,
                hasClause = draft.hasClause,
                updatedAtSec = atSec,
            ),
        )
        if (draft.tokens.isNotEmpty()) {
            tokens.insertAll(draft.tokens.map { CorpusTokenEntity(it.lemma, sentenceId, it.surface) })
        }
        if (draft.chunks.isNotEmpty()) {
            chunks.insertAll(
                draft.chunks.mapIndexed { index, chunk ->
                    CorpusChunkEntity(sentenceId, index, chunk.text, chunk.kind, chunk.wordCount)
                },
            )
        }
    }
}
