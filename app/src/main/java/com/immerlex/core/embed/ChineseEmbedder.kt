package com.immerlex.core.embed

import com.immerlex.core.ai.Density
import com.immerlex.core.ai.LlmException
import com.immerlex.core.ai.LlmClient
import com.immerlex.core.db.ChapterDao
import com.immerlex.core.db.ChapterEntity
import com.immerlex.core.db.KIND_IMPORTED
import com.immerlex.core.db.WordEntity
import com.immerlex.core.schedule.TodayQueue
import com.immerlex.core.schedule.WordQueue
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 把自己导入的中文小说做成一篇能读的章节：原文一字不改，只在句末按今天的词插入英文。
 *
 * 两种用法：一次性导入（[import]，原文直接嵌好落库），和整本书进来之后的一节
 * （[embedSection]，读的时候再按当天的词嵌、按"词集"缓存——同一节今天与下周嵌的词不同）。
 * 挑位置先问模型（按千字分批），模型不可用、超时、给的东西读不懂时**整批退回本地均匀摊开**——
 * 导入这件事不能因为没配 key 就做不成。
 */
class ChineseEmbedder(
    private val chapterDao: ChapterDao,
    private val queue: WordQueue,
    private val clientFor: () -> LlmClient,
    private val aiUsable: () -> Boolean,
    private val density: () -> Density,
    private val dailyNewLimit: () -> Int,
    private val now: () -> Instant = Instant::now,
) {

    sealed interface EmbedOutcome {
        data class Saved(
            val chapter: ChapterEntity,
            val placed: Int,
            val viaAi: Boolean,
        ) : EmbedOutcome

        data object Empty : EmbedOutcome
        data object TooShort : EmbedOutcome
        data object TooLong : EmbedOutcome
        data object NoWords : EmbedOutcome
        data class Failed(val detail: String) : EmbedOutcome
    }

    sealed interface SectionOutcome {
        data class Saved(val placed: Int) : SectionOutcome

        /** 这一节已经按当前的词集嵌过了，不必再问一次模型。 */
        data object AlreadyToday : SectionOutcome
        data object NoWords : SectionOutcome
        data object Empty : SectionOutcome
        data class Failed(val detail: String) : SectionOutcome
    }

    suspend fun import(title: String, raw: String): EmbedOutcome {
        val text = ImportedChapter.normalize(raw)
        val paragraphs = ImportedChapter.paragraphs(text)
        val han = ImportedChapter.hanCount(text)
        if (paragraphs.isEmpty() || han == 0) return EmbedOutcome.Empty
        if (han < ImportedChapter.MIN_HAN) return EmbedOutcome.TooShort
        if (han > ImportedChapter.MAX_HAN) return EmbedOutcome.TooLong

        val sentenceCount = paragraphs.sumOf { it.size }
        val pool = poolOf(text)
        if (pool.isEmpty()) return EmbedOutcome.NoWords

        val target = ImportedChapter.targetWords(han, pool.size, sentenceCount, density())
        val chosen = pool.take(target)
        val plan = ImportedChapter.plan(paragraphs, chosen)
        val (insertions, viaAi) = place(plan)

        val stamp = now().epochSecond
        val entity = ChapterEntity(
            number = 0,
            title = title.trim(),
            genre = "",
            createdAtSec = stamp,
            segmentsJson = ImportedChapter.buildDoc(title.trim(), paragraphs, insertions),
            kind = KIND_IMPORTED,
            sourceText = text,
        )
        return runCatching {
            val id = chapterDao.insert(entity)
            EmbedOutcome.Saved(entity.copy(id = id), insertions.values.sumOf { it.size }, viaAi)
        }.getOrElse { EmbedOutcome.Failed(it.message.orEmpty()) }
    }

    /**
     * 整本书里的一节：按当天的词现嵌，落回 `chapters` 并盖上词集戳。
     * 同一份词集再点一次直接说 [SectionOutcome.AlreadyToday]，不再花一次请求。
     */
    suspend fun embedSection(chapterId: Long): SectionOutcome = withContext(Dispatchers.IO) {
        val chapter = chapterDao.byId(chapterId) ?: return@withContext SectionOutcome.Empty
        val text = ImportedChapter.normalize(chapter.sourceText)
        val paragraphs = ImportedChapter.paragraphs(text)
        if (paragraphs.isEmpty()) return@withContext SectionOutcome.Empty
        val pool = poolOf(text)
        if (pool.isEmpty()) return@withContext SectionOutcome.NoWords
        val stamp = stampOf(pool)
        if (chapter.renderWordHash == stamp) return@withContext SectionOutcome.AlreadyToday

        val sentenceCount = paragraphs.sumOf { it.size }
        val han = ImportedChapter.hanCount(text)
        val target = ImportedChapter.targetWords(han, pool.size, sentenceCount, density())
        val chosen = pool.take(target)
        val plan = ImportedChapter.plan(paragraphs, chosen)
        val (insertions, _) = place(plan)

        val verdict = runCatching {
            chapterDao.update(
                chapter.copy(
                    segmentsJson = ImportedChapter.buildDoc(chapter.title, paragraphs, insertions),
                    renderWordHash = stamp,
                ),
            )
        }
        verdict.fold(
            onSuccess = { SectionOutcome.Saved(insertions.values.sumOf { it.size }) },
            onFailure = { SectionOutcome.Failed(it.message.orEmpty()) },
        )
    }

    /** 这一节按今天的词集该盖的戳；今天一个可嵌的词都没有时是 null。 */
    suspend fun todayStamp(text: String): String? =
        withContext(Dispatchers.IO) {
            poolOf(ImportedChapter.normalize(text)).takeIf { it.isNotEmpty() }?.let { stampOf(it) }
        }

    private fun stampOf(pool: List<ImportWord>): String =
        pool.sortedBy { it.id }.joinToString(",") { "${it.id}:${it.state}" }

    /** 今天该嵌的词：到期与生词都算，只要有一条中文释义；正文里已经出现过的词不再插。 */
    private suspend fun poolOf(text: String): List<ImportWord> {
        val today: TodayQueue = queue.todaysQueue(now(), dailyNewLimit())
        val present = EnglishTokens.findAll(text).map { it.value.lowercase() }.toSet()
        return (today.reviewWords + today.newWords)
            .asSequence()
            .filter { it.translation.isNotBlank() }
            .filter { it.word.lowercase() !in present }
            .distinctBy { it.word.lowercase() }
            .map { it.embedded() }
            .toList()
    }

    private fun WordEntity.embedded() = ImportWord(
        id = id,
        word = word.trim(),
        zh = translation.trim(),
        ipa = phonetic.trim(),
        def = definition.trim(),
        state = if (isNew) "new" else "review",
    )

    /** 一批一批问位置；某批失败后整篇剩下的都退回本地分布，不再接着花钱。 */
    private suspend fun place(plan: ImportPlan): Pair<Map<Int, List<ImportWord>>, Boolean> {
        val useAi = aiUsable() && plan.batches.size <= ImportedChapter.MAX_AI_BATCHES
        var broken = false
        var viaAi = false
        val insertions = HashMap<Int, List<ImportWord>>()
        plan.batches.forEach { batch ->
            val picked = if (useAi && !broken && batch.words.isNotEmpty()) {
                ask(batch) ?: run {
                    broken = true
                    null
                }
            } else {
                null
            }
            if (!picked.isNullOrEmpty()) viaAi = true
            ImportedChapter.place(batch, picked.orEmpty()).forEach { (index, word) ->
                insertions[index] = insertions[index].orEmpty() + word
            }
        }
        return insertions to viaAi
    }

    /** 问一批；读不懂或请求失败都返回 null，由调用方整批退回本地分布。 */
    private suspend fun ask(batch: EmbedBatch): Map<String, Int>? {
        val numbered = batch.sentences.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
        val words = batch.words.joinToString("\n") { "${it.word} = ${it.zh}" }
        val reply = try {
            clientFor().complete(SYSTEM, "句子：\n$numbered\n\n要插入的词：\n$words", TIMEOUT_MS)
        } catch (e: LlmException) {
            return null
        }
        val allowed = batch.words.map { it.word.lowercase() }.toSet()
        val picked = ImportedChapter.parsePlacements(reply, allowed, batch.sentences.size)
        return if (picked.isEmpty()) null else picked
    }

    private companion object {
        const val TIMEOUT_MS = 45_000L
        val EnglishTokens = Regex("[A-Za-z][A-Za-z'-]*")
        const val SYSTEM =
            "你在给一篇中文小说排版，把英文单词嵌进正文里。用户给出按顺序编号的中文句子，以及一批英文词与中文释义。" +
                "请为每个词挑一个句子，让这个词放在那里读起来自然——优先语义相关、人物动作或场景相称的句子。" +
                "只输出 JSON，不要解释：{\"items\":[{\"word\":\"example\",\"at\":3}]}。at 是句子编号（从 1 开始），每个词只出现一次。"
    }
}