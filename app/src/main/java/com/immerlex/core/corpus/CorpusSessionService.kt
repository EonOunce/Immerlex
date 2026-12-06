package com.immerlex.core.corpus

import com.immerlex.core.db.CorpusChunkEntity
import com.immerlex.core.db.CorpusPracticeEntity
import com.immerlex.core.db.CorpusSentencePracticeRow
import com.immerlex.core.db.CorpusTokenMatch
import com.immerlex.core.db.ImmerlexDatabase
import com.immerlex.core.db.TrickyWordEntity
import com.immerlex.core.db.WordEntity
import com.immerlex.core.word.wordSurface
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一次进入长难句练习要先回答的事：有没有语料、读过的够不够一组、有没有词能对上、还能不能练。
 * 空态分开说（路线文档 §6.4），不合并成一句；[NoMoreToday] 是文档之外补的一种——
 * 有句子、也能对上，只是今天全练过了，那和"没有合适的句子"是两回事。
 * [NoPlayableMatches] 与 [NoTargetInPlayable] 也必须是两种：前者一句可练的都没有，
 * 后者有可练的、只是里面一个正在学的词都没出现——今日页那个「N 句可练」数的是后者也算的，
 * 合成一句就会让用户以为"可练"和"能进组"是同一个数。
 * [NotReadEnough] 排在它们前面：读过的可练句凑不满一组时，先说的是"去读"，不是"没有合适的句子"。
 */
sealed interface SentencePlan {
    data object NoCorpus : SentencePlan
    data object NoMatchingWords : SentencePlan
    data object NoPlayableMatches : SentencePlan
    data object NoTargetInPlayable : SentencePlan
    data object NoMoreToday : SentencePlan

    /** 练过的句子凑不满一组：[read] 是读过的可练句数，[needed] 是一组要几句。 */
    data class NotReadEnough(val read: Int, val needed: Int) : SentencePlan

    data class Ready(val tasks: List<SentenceTask>) : SentencePlan
}

/** 一组里的一句：选中结果、它的拼装盘面、这一句进组前的进度，以及中文题面（没有就是 null）。 */
data class SentenceTask(
    val selection: SelectedSentence,
    val board: AssemblyBoard,
    val prior: CorpusPracticeEntity?,
    val zh: String? = null,
)

/**
 * 「同一句越读越懂」的硬证据：第一次到访查了几个词、这一次查了几个。
 * 只在第二次及以后到访、且第一次确实记过数时才有，否则界面那一行不出现。
 */
data class LookupTrend(val first: Int, val last: Int) {
    val improved: Boolean get() = last < first

    companion object {
        fun after(prior: CorpusPracticeEntity?, lookedUp: Int): LookupTrend? {
            if (prior == null || prior.visits < 1) return null
            val first = prior.firstLookupCount.takeIf { it >= 0 } ?: return null
            return LookupTrend(first, lookedUp.coerceAtLeast(0))
        }
    }
}

/**
 * 选句要读的全是本机数据。抽成接口只为一件事：整条选句路径能在 JVM 单测里跑，
 * 不必为它起一个 Room 库。生产实现就是 [DaoCorpusSessionSource]。
 */
interface CorpusSessionSource {
    suspend fun articleCount(): Int
    suspend fun playableSentences(): List<CorpusSentencePracticeRow>
    suspend fun tokenMatches(terms: List<String>): List<CorpusTokenMatch>
    suspend fun dueWords(nowSec: Long, limit: Int): List<WordEntity>
    suspend fun wordsByIds(ids: List<Long>): List<WordEntity>
    suspend fun upcomingWords(limit: Int): List<WordEntity>
    suspend fun learnedIdsSince(sinceSec: Long): List<Long>
    suspend fun recalledIdsSince(sinceSec: Long): List<Long>
    suspend fun trickyWords(): List<TrickyWordEntity>
    suspend fun chunksOf(sentenceId: Long): List<CorpusChunkEntity>
    suspend fun decoyPool(sentenceId: Long, limit: Int): List<CorpusChunkEntity>
    suspend fun practiceOf(sentenceId: Long): CorpusPracticeEntity?
    suspend fun upsertPractice(entity: CorpusPracticeEntity)
    suspend fun translationsOf(ids: List<Long>): Map<Long, String>
}

class DaoCorpusSessionSource(private val db: ImmerlexDatabase) : CorpusSessionSource {
    private val sentences get() = db.corpusSentenceDao()
    private val tokens get() = db.corpusTokenDao()
    private val chunks get() = db.corpusChunkDao()
    private val practice get() = db.corpusPracticeDao()

    override suspend fun articleCount(): Int = db.corpusArticleDao().count()
    override suspend fun playableSentences(): List<CorpusSentencePracticeRow> = sentences.playableCandidates()
    override suspend fun tokenMatches(terms: List<String>): List<CorpusTokenMatch> = tokens.matching(terms)
    override suspend fun dueWords(nowSec: Long, limit: Int): List<WordEntity> = db.wordDao().dueWords(nowSec, limit)
    override suspend fun wordsByIds(ids: List<Long>): List<WordEntity> = db.wordDao().findByIds(ids)
    override suspend fun upcomingWords(limit: Int): List<WordEntity> = db.wordDao().upcomingReviews(limit)
    override suspend fun learnedIdsSince(sinceSec: Long): List<Long> = db.reviewLogDao().learnedWordIdsSince(sinceSec)
    override suspend fun recalledIdsSince(sinceSec: Long): List<Long> = db.reviewLogDao().recalledWordIdsSince(sinceSec)
    override suspend fun trickyWords(): List<TrickyWordEntity> = db.trickyDao().all()
    override suspend fun chunksOf(sentenceId: Long): List<CorpusChunkEntity> = chunks.bySentence(sentenceId)
    override suspend fun decoyPool(sentenceId: Long, limit: Int): List<CorpusChunkEntity> =
        chunks.decoyPool(sentenceId, limit)
    override suspend fun practiceOf(sentenceId: Long): CorpusPracticeEntity? = practice.bySentence(sentenceId)
    override suspend fun upsertPractice(entity: CorpusPracticeEntity) = practice.upsert(entity)
    override suspend fun translationsOf(ids: List<Long>): Map<Long, String> =
        if (ids.isEmpty()) emptyMap()
        else sentences.translationsOf(ids).associate { it.sentenceId to it.zh }
}

/**
 * 确定性选句与到访记账（路线文档 §6–§9）。
 *
 * 目标词池按"今天到期 → 近 7 天学过 / 回忆过 → 标了易错"三层去重；一句都匹配不上时
 * 退到词库任意已学词再试一遍。整个选句过程只读本机数据、不调 AI、不写 `review_logs`，
 * 也不碰任何单词的 FSRS 字段——长难句练习与词汇调度是两条独立的线。
 */
class CorpusSessionService(
    private val source: CorpusSessionSource,
    private val dayStartOf: suspend (Instant) -> Long,
) {

    suspend fun plan(now: Instant = Instant.now()): SentencePlan = withContext(Dispatchers.IO) {
        val playable = source.playableSentences()
        if (playable.isEmpty()) {
            return@withContext if (source.articleCount() == 0) {
                SentencePlan.NoCorpus
            } else {
                SentencePlan.NoPlayableMatches
            }
        }
        val dayStart = dayStartOf(now)
        val seed = dayStart
        // 只练真的读过（点词查过 / 看过的译文）的句子：没读过的句子里那些词你连上下文都没见过。
        val read = playable.filter { it.engagedAtSec != null }
        if (read.size < SentenceSelection.SESSION_SIZE) {
            return@withContext SentencePlan.NotReadEnough(read.size, SentenceSelection.SESSION_SIZE)
        }
        var hits = matchTokens(targetTerms(now, dayStart))
        if (hits.isEmpty()) hits = matchTokens(fallbackTerms())
        if (hits.isEmpty()) return@withContext SentencePlan.NoMatchingWords

        val candidates = read.mapNotNull { row ->
            val hit = hits[row.id] ?: return@mapNotNull null
            SentenceCandidate(
                sentenceId = row.id,
                text = row.text,
                tokenCount = row.tokenCount,
                visits = row.visits ?: 0,
                lastAtSec = row.lastAtSec,
                level = row.level ?: 0,
                dueAtSec = row.dueAtSec ?: 0,
                topStreak = row.topStreak ?: 0,
                surfaceHits = hit.surface,
                lemmaHits = hit.lemma,
            )
        }
        if (candidates.isEmpty()) return@withContext SentencePlan.NoTargetInPlayable

        val selected = SentenceSelection.select(
            candidates = candidates,
            nowSec = now.epochSecond,
            dayStartSec = dayStart,
            seed = seed,
        )
        if (selected.isEmpty()) return@withContext SentencePlan.NoMoreToday
        val zh = source.translationsOf(selected.map { it.sentenceId })
        SentencePlan.Ready(selected.map { it.copy(zh = zh[it.sentenceId]) }.map { taskOf(it, seed) })
    }

    /**
     * 一句答完：按对错推进等级与下次到期（[SentenceSchedule]），顺带记到访与查词数。
     * 只写 `corpus_practice`——不写 `review_logs`、不碰单词的 FSRS。
     */
    suspend fun recordOutcome(
        sentenceId: Long,
        lookedUp: Int,
        correct: Boolean,
        now: Instant = Instant.now(),
    ) = withContext(Dispatchers.IO) {
        val prior = source.practiceOf(sentenceId)
        val count = lookedUp.coerceAtLeast(0)
        val candidate = prior?.let {
            SentenceCandidate(
                sentenceId = it.sentenceId,
                text = "",
                tokenCount = 0,
                visits = it.visits,
                level = it.level,
                dueAtSec = it.dueAtSec,
                topStreak = it.topStreak,
            )
        }
        val next = SentenceSchedule.next(candidate, correct, now.epochSecond)
        source.upsertPractice(
            CorpusPracticeEntity(
                sentenceId = sentenceId,
                visits = (prior?.visits ?: 0) + 1,
                solves = (prior?.solves ?: 0) + if (correct) 1 else 0,
                firstLookupCount = if (prior == null || prior.firstLookupCount < 0) {
                    count
                } else {
                    prior.firstLookupCount
                },
                lastLookupCount = count,
                firstAtSec = if (prior == null || prior.firstAtSec == 0L) now.epochSecond else prior.firstAtSec,
                lastAtSec = now.epochSecond,
                level = next.level,
                dueAtSec = next.dueAtSec,
                topStreak = next.topStreak,
            ),
        )
    }

    /** 答完之后又查了几个词：只更新这次查词数，不再算一次到访。 */
    suspend fun updateLookups(
        sentenceId: Long,
        lookedUp: Int,
        now: Instant = Instant.now(),
    ) = withContext(Dispatchers.IO) {
        val prior = source.practiceOf(sentenceId) ?: return@withContext
        source.upsertPractice(
            prior.copy(
                lastLookupCount = lookedUp.coerceAtLeast(0),
                lastAtSec = now.epochSecond,
            ),
        )
    }

    private suspend fun taskOf(selected: SelectedSentence, seed: Long): SentenceTask {
        val prior = source.practiceOf(selected.sentenceId)
        val correct = source.chunksOf(selected.sentenceId).sortedBy { it.seq }.map { it.text }
        val decoys = source.decoyPool(selected.sentenceId, DECOY_SCAN).map { it.text }
        // 0 级多提示：预放最前面两块、不给干扰；1 级少提示：1 个干扰；2 级无提示：2 个干扰。
        val preset = if (selected.level == 0) PRESET_CHUNKS else 0
        val maxDecoys = selected.level.coerceIn(0, 2)
        val board = AssemblyPlan.build(correct, decoys, seed + selected.sentenceId, preset, maxDecoys)
        return SentenceTask(selection = selected, board = board, prior = prior, zh = selected.zh)
    }

    private suspend fun targetTerms(now: Instant, dayStart: Long): List<String> {
        val terms = LinkedHashSet<String>()
        source.dueWords(now.epochSecond, DUE_LIMIT)
            .asSequence()
            .filterNot { it.isNew }
            .mapTo(terms) { wordSurface(it.word) }

        val ids = LinkedHashSet<Long>()
        val weekAgo = dayStart - 7 * 86_400L
        ids += source.learnedIdsSince(weekAgo)
        ids += source.recalledIdsSince(weekAgo)
        wordsByIds(ids.toList()).forEach { terms += wordSurface(it.word) }

        source.trickyWords().forEach { terms += wordSurface(it.word) }
        return terms.filter { it.isNotBlank() }
    }

    private suspend fun fallbackTerms(): List<String> =
        source.upcomingWords(FALLBACK_LIMIT)
            .asSequence()
            .map { wordSurface(it.word) }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

    private suspend fun wordsByIds(ids: List<Long>): List<WordEntity> {
        if (ids.isEmpty()) return emptyList()
        val out = ArrayList<WordEntity>(ids.size)
        for (batch in ids.chunked(BATCH)) out += source.wordsByIds(batch)
        return out
    }

    /** 目标词是词面集合；一句里命中同一词的 surface 与 lemma 只算一次，surface 优先。 */
    private suspend fun matchTokens(terms: List<String>): Map<Long, Hits> {
        if (terms.isEmpty()) return emptyMap()
        val termsSet = terms.toHashSet()
        val out = HashMap<Long, Hits>()
        for (batch in terms.chunked(BATCH)) {
            for (match in source.tokenMatches(batch)) {
                val surface = wordSurface(match.surface)
                val lemma = wordSurface(match.lemma)
                val hit = out.getOrPut(match.sentenceId) { Hits() }
                when {
                    surface in termsSet -> hit.surface += surface
                    lemma in termsSet -> hit.lemma += lemma
                }
            }
        }
        out.values.forEach { it.lemma.removeAll(it.surface) }
        return out
    }

    private class Hits {
        val surface = LinkedHashSet<String>()
        val lemma = LinkedHashSet<String>()
    }

    private companion object {
        const val PRESET_CHUNKS = 2
        /** 今天到期的词最多读这么多；再多也不会带来更值的句子。 */
        const val DUE_LIMIT = 1_000

        /** 近 7 天的记录可能跨成千上万个词，取前一批够用了。 */
        const val FALLBACK_LIMIT = 200

        /** 一次 IN 查询最多带多少个词，远低于 SQLite 变量上限。 */
        const val BATCH = 400

        /** 干扰块池扫多少条：真实块优先，最多只用 4 个。 */
        const val DECOY_SCAN = 60
    }
}
