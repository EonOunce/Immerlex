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

    /** 选句只看可练句（切成过块的），练习记录左连接带出来，没练过的按 0 / null 解。 */
    @Query(
        "SELECT s.`id` AS `id`, s.`text` AS `text`, s.`tokenCount` AS `tokenCount`, " +
            "p.`visits` AS `visits`, p.`lastAtSec` AS `lastAtSec` " +
            "FROM `corpus_sentence` s LEFT JOIN `corpus_practice` p ON p.`sentenceId` = s.`id` " +
            "WHERE EXISTS (SELECT 1 FROM `corpus_chunk` c WHERE c.`sentenceId` = s.`id`)",
    )
    suspend fun playableCandidates(): List<CorpusSentencePracticeRow>
}

/** [CorpusSentenceDao.playableCandidates] 的窄投影。 */
data class CorpusSentencePracticeRow(
    val id: Long,
    val text: String,
    val tokenCount: Int,
    val visits: Int?,
    val lastAtSec: Long?,
)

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
