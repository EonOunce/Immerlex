package com.immerlex.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface CorpusArticleDao {
    @Insert
    suspend fun insert(entity: CorpusArticleEntity): Long

    @Query("SELECT * FROM corpus_article WHERE contentHash = :hash LIMIT 1")
    suspend fun byContentHash(hash: String): CorpusArticleEntity?

    @Query("SELECT * FROM corpus_article WHERE sourceType = :type AND sourceKey = :key LIMIT 1")
    suspend fun bySource(type: String, key: String): CorpusArticleEntity?

    @Query("SELECT * FROM corpus_article WHERE id = :id LIMIT 1")
    suspend fun byId(id: Long): CorpusArticleEntity?

    @Query("UPDATE `corpus_article` SET `lastReadSentenceId` = :sentenceId WHERE `id` = :articleId")
    suspend fun updateLastRead(articleId: Long, sentenceId: Long)

    @Query("SELECT `lastReadSentenceId` FROM `corpus_article` WHERE `id` = :id")
    suspend fun lastReadSentenceId(id: Long): Long?

    /** 语料管理页：一次把句子数也数出来，不按文章逐条再查一遍。 */
    @Query(
        "SELECT a.`id` AS `id`, a.`title` AS `title`, a.`source` AS `source`, a.`url` AS `url`, " +
            "a.`importedAtSec` AS `importedAtSec`, " +
            "(SELECT COUNT(*) FROM `corpus_sentence` s WHERE s.`articleId` = a.`id`) AS `sentenceCount` " +
            "FROM `corpus_article` a ORDER BY a.`importedAtSec` DESC, a.`id` DESC",
    )
    suspend fun summaries(): List<CorpusArticleRow>

    @Query("SELECT COUNT(*) FROM corpus_article")
    suspend fun count(): Int

    @Query("DELETE FROM corpus_article WHERE id = :id")
    suspend fun delete(id: Long)
}

/** [CorpusArticleDao.summaries] 的窄投影，只给管理页列表用。 */
data class CorpusArticleRow(
    val id: Long,
    val title: String,
    val source: String,
    val url: String,
    val importedAtSec: Long,
    val sentenceCount: Int,
)

@Dao
interface CorpusSentenceDao {
    @Insert
    suspend fun insert(entity: CorpusSentenceEntity): Long

    @Query("SELECT * FROM corpus_sentence WHERE articleId = :articleId ORDER BY seq")
    suspend fun byArticle(articleId: Long): List<CorpusSentenceEntity>

    @Query("SELECT COUNT(*) FROM corpus_sentence")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM corpus_sentence WHERE articleId = :articleId")
    suspend fun countByArticle(articleId: Long): Int

    @Query(
        "SELECT COUNT(*) FROM `corpus_sentence` s " +
            "WHERE EXISTS (SELECT 1 FROM `corpus_chunk` c WHERE c.`sentenceId` = s.`id`)",
    )
    suspend fun playableCount(): Int

    /** 既切得出块、又真的读过（点词 / 长按译文）的句子数——长难句入口与练习选句同一把尺。 */
    @Query(
        "SELECT COUNT(*) FROM `corpus_sentence` s " +
            "WHERE s.`engagedAtSec` IS NOT NULL " +
            "AND EXISTS (SELECT 1 FROM `corpus_chunk` c WHERE c.`sentenceId` = s.`id`)",
    )
    suspend fun readPlayableCount(): Int

    /** 今天还能练的：读过、切得出块、今天还没练过（练习记录为空或不在今天）。 */
    @Query(
        "SELECT COUNT(*) FROM `corpus_sentence` s LEFT JOIN `corpus_practice` p ON p.`sentenceId` = s.`id` " +
            "WHERE s.`engagedAtSec` IS NOT NULL " +
            "AND EXISTS (SELECT 1 FROM `corpus_chunk` c WHERE c.`sentenceId` = s.`id`) " +
            "AND (p.`lastAtSec` IS NULL OR p.`lastAtSec` < :dayStartSec)",
    )
    suspend fun availablePlayableCount(dayStartSec: Long): Int

    /** 选句只看可练句（切成过块的）**且原文页读过**的；练习记录左连接带出来，没练过的按 0 / null 解。 */
    @Query(
        "SELECT s.`id` AS `id`, s.`text` AS `text`, s.`tokenCount` AS `tokenCount`, s.`readAtSec` AS `readAtSec`, " +
            "s.`engagedAtSec` AS `engagedAtSec`, p.`visits` AS `visits`, p.`lastAtSec` AS `lastAtSec`, " +
            "p.`level` AS `level`, p.`dueAtSec` AS `dueAtSec`, p.`topStreak` AS `topStreak` " +
            "FROM `corpus_sentence` s LEFT JOIN `corpus_practice` p ON p.`sentenceId` = s.`id` " +
            "WHERE EXISTS (SELECT 1 FROM `corpus_chunk` c WHERE c.`sentenceId` = s.`id`)",
    )
    suspend fun playableCandidates(): List<CorpusSentencePracticeRow>

    /**
     * 原文页读过一段：只写 `readAtSec`，而且是第一次写。
     *
     * 不动 `updatedAtSec`——那一列进了同步指纹，读一篇不该让下次下载前多问一句「本机又动过」；
     * `IS NULL` 让重复滚过同一段不会把时刻一天天推来推去。
     */
    @Query(
        "UPDATE `corpus_sentence` SET `readAtSec` = :nowSec " +
            "WHERE `articleId` = :articleId AND `paragraph` = :paragraph AND `readAtSec` IS NULL",
    )
    suspend fun markParagraphRead(articleId: Long, paragraph: Int, nowSec: Long)

    /** 这一段里还没被读过的句子，按原文顺序；阅读统计只给这几句记当天的量。 */
    @Query(
        "SELECT `id` FROM `corpus_sentence` " +
            "WHERE `articleId` = :articleId AND `paragraph` = :paragraph AND `readAtSec` IS NULL ORDER BY `seq`",
    )
    suspend fun unreadInParagraph(articleId: Long, paragraph: Int): List<Long>

    @Query(
        "SELECT `id` FROM `corpus_sentence` WHERE `articleId` = :articleId AND `paragraph` = :paragraph " +
            "ORDER BY `seq` DESC LIMIT 1",
    )
    suspend fun lastIdInParagraph(articleId: Long, paragraph: Int): Long?

    @Query("SELECT `id` FROM `corpus_sentence` WHERE `articleId` = :articleId AND `readAtSec` IS NULL ORDER BY `seq`")
    suspend fun unreadInArticle(articleId: Long): List<Long>

    @Query(
        "UPDATE `corpus_sentence` SET `readAtSec` = COALESCE(`readAtSec`, :nowSec), " +
            "`engagedAtSec` = COALESCE(`engagedAtSec`, :nowSec) WHERE `articleId` = :articleId",
    )
    suspend fun markArticleRead(articleId: Long, nowSec: Long)

    /** 单句「真的读过」：点词查意思或长按看译文时写一次，重复动手不刷新时刻。 */
    @Query("UPDATE `corpus_sentence` SET `engagedAtSec` = :nowSec WHERE `id` = :id AND `engagedAtSec` IS NULL")
    suspend fun markEngaged(id: Long, nowSec: Long): Int

    @Query("UPDATE `corpus_sentence` SET `readAtSec` = :nowSec WHERE `id` = :id AND `readAtSec` IS NULL")
    suspend fun markSentenceRead(id: Long, nowSec: Long): Int

    @Query("SELECT `id` FROM `corpus_sentence` WHERE `articleId` = :articleId ORDER BY `seq` DESC LIMIT 1")
    suspend fun lastSentenceId(articleId: Long): Long?

    @Query("SELECT `id` AS `sentenceId`, `tokenCount` AS `words` FROM `corpus_sentence` WHERE `id` IN (:ids)")
    suspend fun wordsOf(ids: List<Long>): List<CorpusSentenceWordRow>

    /** 读过至少一句的文章数——统计页的「阅读篇数」，与"导入过几篇"不是一回事。 */
    @Query("SELECT COUNT(DISTINCT `articleId`) FROM `corpus_sentence` WHERE `readAtSec` IS NOT NULL")
    suspend fun readArticleCount(): Int

    /** 读过那些句子的词数合计——统计页的「阅读词数」。重复读同一句只算一次。 */
    @Query("SELECT COALESCE(SUM(`tokenCount`), 0) FROM `corpus_sentence` WHERE `readAtSec` IS NOT NULL")
    suspend fun readWordCount(): Int

    /**
     * 原文页的一页：按段落分好的一组句子，带着各自的译文（没译过是 null）。
     * `LEFT JOIN` 而不是两次查询——翻整篇时一次读完，界面上不出现"半句有译文"的中间态。
     */
    @Query(
        "SELECT s.`id` AS `sentenceId`, s.`seq` AS `seq`, s.`paragraph` AS `paragraph`, s.`text` AS `text`, " +
            "s.`readAtSec` AS `readAtSec`, s.`engagedAtSec` AS `engagedAtSec`, t.`zh` AS `zh` " +
            "FROM `corpus_sentence` s LEFT JOIN `corpus_translation` t ON t.`sentenceId` = s.`id` " +
            "WHERE s.`articleId` = :articleId ORDER BY s.`paragraph`, s.`seq`",
    )
    suspend fun paragraphsOf(articleId: Long): List<CorpusSentenceLineRow>

    /**
     * 这一篇里还没译出的句子，按原文顺序。整篇翻完靠它决定"还剩哪些"——
     * 已经译过的不重问，所以中途失败再点一次只补没做完的那几句。
     */
    @Query(
        "SELECT s.`id` AS `sentenceId`, s.`text` AS `text` FROM `corpus_sentence` s " +
            "WHERE s.`articleId` = :articleId AND s.`id` NOT IN (SELECT `sentenceId` FROM `corpus_translation`) " +
            "ORDER BY s.`paragraph`, s.`seq`",
    )
    suspend fun untranslated(articleId: Long): List<CorpusSentenceTextRow>

    @Query("SELECT `sentenceId`, `zh` FROM `corpus_translation` WHERE `sentenceId` IN (:ids)")
    suspend fun translationsOf(ids: List<Long>): List<CorpusTranslationRow>
}

/** [CorpusSentenceDao.translationsOf] 的一行：一句已有的中文。 */
data class CorpusTranslationRow(val sentenceId: Long, val zh: String)

/** [CorpusSentenceDao.untranslated] 的一行：一句还没译的原文。 */
data class CorpusSentenceTextRow(val sentenceId: Long, val text: String)

/** [CorpusSentenceDao.playableCandidates] 的窄投影。 */
data class CorpusSentencePracticeRow(
    val id: Long,
    val text: String,
    val tokenCount: Int,
    val readAtSec: Long?,
    val engagedAtSec: Long?,
    val visits: Int?,
    val lastAtSec: Long?,
    val level: Int?,
    val dueAtSec: Long?,
    val topStreak: Int?,
)

/** [CorpusSentenceDao.paragraphsOf] 的一行：一句原文与它已有的译文。 */
data class CorpusSentenceLineRow(
    val sentenceId: Long,
    val seq: Int,
    val paragraph: Int,
    val text: String,
    val readAtSec: Long?,
    val engagedAtSec: Long?,
    val zh: String?,
)

/** [CorpusSentenceDao.wordsOf] 的一行：这一句几个词。 */
data class CorpusSentenceWordRow(val sentenceId: Long, val words: Int)

@Dao
interface CorpusReadDayDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<CorpusReadDayEntity>)

    /** 从 [fromDay] 起的每日阅读量，只返回有记录的日子；没读过的日子由调用方补 0。 */
    @Query(
        "SELECT `epochDay` AS `epochDay`, SUM(`words`) AS `words` FROM `corpus_read_day` " +
            "WHERE `epochDay` >= :fromDay GROUP BY `epochDay` ORDER BY `epochDay`",
    )
    suspend fun dailySince(fromDay: Long): List<CorpusReadDayRow>

    @Query("SELECT COALESCE(SUM(`words`), 0) FROM `corpus_read_day`")
    suspend fun totalWords(): Int

    @Query("SELECT COUNT(*) FROM `corpus_read_day`")
    suspend fun count(): Int
}

/** [CorpusReadDayDao.dailySince] 的一行：某一天读了几个词。 */
data class CorpusReadDayRow(val epochDay: Long, val words: Int)

@Dao
interface CorpusTokenDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<CorpusTokenEntity>)

    @Query("SELECT COUNT(*) FROM corpus_token")
    suspend fun count(): Int

    /** 目标词池的倒排查询：词面或 lemma 命中都算；调用方负责分批，别超 SQLite 变量上限。 */
    @Query(
        "SELECT `sentenceId` AS `sentenceId`, `surface` AS `surface`, `lemma` AS `lemma` " +
            "FROM `corpus_token` " +
            "WHERE LOWER(`surface`) IN (:terms) OR LOWER(`lemma`) IN (:terms)",
    )
    suspend fun matching(terms: List<String>): List<CorpusTokenMatch>
}

data class CorpusTokenMatch(val sentenceId: Long, val surface: String, val lemma: String)

@Dao
interface CorpusChunkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<CorpusChunkEntity>)

    @Query("SELECT * FROM corpus_chunk WHERE sentenceId = :sentenceId ORDER BY seq")
    suspend fun bySentence(sentenceId: Long): List<CorpusChunkEntity>

    @Query("SELECT COUNT(*) FROM corpus_chunk")
    suspend fun count(): Int

    /** 干扰块池：别的句子里的真实块，2–6 词；顺序稳定，由选句一侧再按种子打散。 */
    @Query(
        "SELECT * FROM `corpus_chunk` " +
            "WHERE `sentenceId` != :sentenceId AND `wordCount` BETWEEN 2 AND 6 " +
            "ORDER BY `sentenceId`, `seq` LIMIT :limit",
    )
    suspend fun decoyPool(sentenceId: Long, limit: Int): List<CorpusChunkEntity>
}

@Dao
interface CorpusPracticeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CorpusPracticeEntity)

    @Query("SELECT * FROM corpus_practice WHERE sentenceId = :sentenceId")
    suspend fun bySentence(sentenceId: Long): CorpusPracticeEntity?

    @Query("SELECT COUNT(*) FROM corpus_practice")
    suspend fun count(): Int
}

@Dao
interface CorpusExplainDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CorpusExplainEntity)

    @Query("SELECT text FROM corpus_explain WHERE sentenceId = :sentenceId AND signature = :signature")
    suspend fun textFor(sentenceId: Long, signature: String): String?

    @Query("SELECT COUNT(*) FROM corpus_explain")
    suspend fun count(): Int
}

@Dao
interface CorpusTranslationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CorpusTranslationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<CorpusTranslationEntity>)

    @Query("SELECT zh FROM corpus_translation WHERE sentenceId = :sentenceId")
    suspend fun zhFor(sentenceId: Long): String?

    /** 这一篇已经译出了几句——原文页那句「已译 N / M」数它，只数这一篇的。 */
    @Query(
        "SELECT COUNT(*) FROM `corpus_translation` t " +
            "JOIN `corpus_sentence` s ON s.`id` = t.`sentenceId` WHERE s.`articleId` = :articleId",
    )
    suspend fun countByArticle(articleId: Long): Int

    @Query("SELECT COUNT(*) FROM corpus_translation")
    suspend fun count(): Int
}
