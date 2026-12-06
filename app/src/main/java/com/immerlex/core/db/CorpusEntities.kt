package com.immerlex.core.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 外刊语料：本机保存的真实原句，不生成、不改写、不上传。
 *
 * 七张表只服务「长难句」这一个功能，与单词的 FSRS 卡、复习记录完全无关。
 * 句子里的 token 与 chunk 都是可重建的派生数据，删了能重新切，所以不进同步指纹。
 * 译文同样是派生数据（重问一次 AI 就回来），所以 `corpus_translation` 也不进指纹。
 */
@Entity(
    tableName = "corpus_article",
    indices = [
        Index(name = "idx_corpus_article_source", value = ["sourceType", "sourceKey"], unique = true),
        Index(name = "idx_corpus_article_hash", value = ["contentHash"], unique = true),
    ],
)
data class CorpusArticleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceType: String,
    val sourceKey: String,
    val title: String,
    @ColumnInfo(defaultValue = "") val source: String = "",
    @ColumnInfo(defaultValue = "") val url: String = "",
    val publishedAtSec: Long? = null,
    val importedAtSec: Long,
    @ColumnInfo(defaultValue = "") val licenseNote: String = "",
    val contentHash: String,
    /** 上一次读到的那一句；0 = 还没读过。原文页靠它回到上次的位置。 */
    @ColumnInfo(defaultValue = "0") val lastReadSentenceId: Long = 0,
)

@Entity(
    tableName = "corpus_sentence",
    foreignKeys = [
        ForeignKey(
            entity = CorpusArticleEntity::class,
            parentColumns = ["id"],
            childColumns = ["articleId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(name = "idx_corpus_sentence_seq", value = ["articleId", "seq"], unique = true),
        Index(name = "idx_corpus_sentence_text", value = ["articleId", "textHash"], unique = true),
    ],
)
data class CorpusSentenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val articleId: Long,
    val seq: Int,
    val text: String,
    val textHash: String,
    val tokenCount: Int,
    /** 这一句在原文里属于第几个自然段（从 0 起）。原文页靠它把句子重新拼成段落。 */
    @ColumnInfo(defaultValue = "0") val paragraph: Int = 0,
    /**
     * 原文页读到过这一句的时刻；没读过是 null，长难句只排读过的句子进来。
     * 单独一列而不是复用 `updatedAtSec`——后者进了同步指纹，读过一句不该让下载前多问一句「本机又动过」。
     */
    val readAtSec: Long? = null,
    /**
     * 真正动过这一句的时刻（v26）：点过它的词查意思，或长按看过它的译文。
     * 原文页的「已读」标记与长难句的候选都看这一列——滑过屏幕不算读过。
     */
    val engagedAtSec: Long? = null,
    @ColumnInfo(defaultValue = "0") val hasClause: Boolean = false,
    val lastUsedAtSec: Long? = null,
    val updatedAtSec: Long,
)

@Entity(
    tableName = "corpus_token",
    primaryKeys = ["lemma", "sentenceId", "surface"],
    foreignKeys = [
        ForeignKey(
            entity = CorpusSentenceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sentenceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(name = "idx_corpus_token_lemma", value = ["lemma"]),
        Index(name = "idx_corpus_token_sentence", value = ["sentenceId"]),
    ],
)
data class CorpusTokenEntity(
    val lemma: String,
    val sentenceId: Long,
    val surface: String,
)

@Entity(
    tableName = "corpus_chunk",
    primaryKeys = ["sentenceId", "seq"],
    foreignKeys = [
        ForeignKey(
            entity = CorpusSentenceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sentenceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class CorpusChunkEntity(
    val sentenceId: Long,
    val seq: Int,
    val text: String,
    val kind: String,
    val wordCount: Int,
)

@Entity(
    tableName = "corpus_practice",
    foreignKeys = [
        ForeignKey(
            entity = CorpusSentenceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sentenceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class CorpusPracticeEntity(
    @PrimaryKey val sentenceId: Long,
    @ColumnInfo(defaultValue = "0") val visits: Int = 0,
    @ColumnInfo(defaultValue = "0") val solves: Int = 0,
    @ColumnInfo(defaultValue = "-1") val firstLookupCount: Int = -1,
    @ColumnInfo(defaultValue = "-1") val lastLookupCount: Int = -1,
    @ColumnInfo(defaultValue = "0") val firstAtSec: Long = 0,
    @ColumnInfo(defaultValue = "0") val lastAtSec: Long = 0,
    /** 这一句现在用哪级提示练：0 = 多提示，1 = 少提示，2 = 无提示。 */
    @ColumnInfo(defaultValue = "0") val level: Int = 0,
    /** 下一次该出现的时刻（epoch 秒）；0 = 还没练过，立刻可练。 */
    @ColumnInfo(defaultValue = "0") val dueAtSec: Long = 0,
    /** 在最高提示等级上连续答对的次数：第一次 14 天，第二次起 30 天。 */
    @ColumnInfo(defaultValue = "0") val topStreak: Int = 0,
)

@Entity(
    tableName = "corpus_explain",
    primaryKeys = ["sentenceId", "signature"],
    foreignKeys = [
        ForeignKey(
            entity = CorpusSentenceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sentenceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class CorpusExplainEntity(
    val sentenceId: Long,
    val signature: String,
    val text: String,
    val createdAtSec: Long,
)

/**
 * 一句的中文译文，由用户主动点「译整篇」时向模型要回来，一句一行。
 *
 * 与 `corpus_explain` 同一类东西：本机派生数据，删了重问一次就回来，所以不进同步指纹。
 * 只有成功翻出来的句子才落行——失败不留空行，界面才知道还剩几句没译。
 */
@Entity(
    tableName = "corpus_translation",
    foreignKeys = [
        ForeignKey(
            entity = CorpusSentenceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sentenceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class CorpusTranslationEntity(
    @PrimaryKey val sentenceId: Long,
    val zh: String,
    val createdAtSec: Long,
)

/**
 * 原文页每天读到过哪几句、共几个词（v24）。`readAtSec` 只写第一次，所以"每天读了多少"
 * 从那一列推不出来，得按段落读到的当天单独记一行。
 *
 * 一行一句、主键 (day, sentence)，同一句在同一天被重读不会重复累加；不进同步指纹。
 */
@Entity(
    tableName = "corpus_read_day",
    primaryKeys = ["epochDay", "sentenceId"],
)
data class CorpusReadDayEntity(
    val epochDay: Long,
    val sentenceId: Long,
    val words: Int,
)
