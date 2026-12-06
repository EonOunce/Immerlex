package com.immerlex.core.corpus

import kotlin.math.abs

/**
 * 选句前的候选：一句可练的原文、它命中了哪些目标词，以及这台机器上的练习进度。
 * `dueAtSec` 为 0 = 还没练过、立刻可练；`level` 是提示等级（0 多提示 / 1 少提示 / 2 无提示）。
 */
data class SentenceCandidate(
    val sentenceId: Long,
    val text: String,
    val tokenCount: Int,
    val visits: Int = 0,
    val lastAtSec: Long? = null,
    val level: Int = 0,
    val dueAtSec: Long = 0,
    val topStreak: Int = 0,
    val surfaceHits: Set<String> = emptySet(),
    val lemmaHits: Set<String> = emptySet(),
)

/**
 * 一组里的一句。`firstVisit` = 这句第一次被练到，组末「其中首次到访 N 句」数它；
 * `targetWords` 是这一句命中的正在学的词，屏上那句「练：work」就取它。
 * `zh` 是题面的中文译文；没译出来时为 null，界面退回"看英文原句按块拼"。
 */
data class SelectedSentence(
    val sentenceId: Long,
    val text: String,
    val tokenCount: Int,
    val level: Int,
    val zh: String?,
    val firstVisit: Boolean,
    val hits: Int,
    val targetWords: List<String> = emptyList(),
)

/**
 * 确定性选句（路线文档 §6.2 / §6.3 / §9，v5.2 改为间隔制）。
 *
 * - 只收**真的读过**（点词查过 / 长按看过译文）的句子；
 * - 只收**到期**的句子：`dueAtSec <= now`；今天已经练过的自然被推到未来，不再进组；
 * - 排序：命中目标词多优先 → 到期更早优先 → 句长更接近 25 词 → `sentenceOrderKey` 稳定打散。
 *   同一份候选同一天，顺序恒定；等级不参与排序——升级是练出来的，不是挑出来的。
 */
object SentenceSelection {
    const val SESSION_SIZE = 3
    const val TARGET_TOKENS = 25

    fun select(
        candidates: List<SentenceCandidate>,
        nowSec: Long,
        dayStartSec: Long,
        seed: Long,
        size: Int = SESSION_SIZE,
    ): List<SelectedSentence> {
        if (size <= 0) return emptyList()
        val due = candidates
            .filter { (it.lastAtSec ?: Long.MIN_VALUE) < dayStartSec }
            .filter { it.dueAtSec <= nowSec }
            .sortedWith(comparator(seed))
        return due.take(size).map(::toSelected)
    }

    private fun toSelected(candidate: SentenceCandidate) = SelectedSentence(
        sentenceId = candidate.sentenceId,
        text = candidate.text,
        tokenCount = candidate.tokenCount,
        level = candidate.level.coerceIn(0, 2),
        zh = null,
        firstVisit = candidate.visits == 0,
        hits = candidate.surfaceHits.size + candidate.lemmaHits.size,
        targetWords = candidate.surfaceHits.sorted() + candidate.lemmaHits.sorted(),
    )

    private fun comparator(seed: Long) = Comparator<SentenceCandidate> { a, b ->
        var result = b.surfaceHits.size.compareTo(a.surfaceHits.size)
        if (result != 0) return@Comparator result
        result = b.lemmaHits.size.compareTo(a.lemmaHits.size)
        if (result != 0) return@Comparator result
        result = a.dueAtSec.compareTo(b.dueAtSec)
        if (result != 0) return@Comparator result
        result = abs(a.tokenCount - TARGET_TOKENS).compareTo(abs(b.tokenCount - TARGET_TOKENS))
        if (result != 0) return@Comparator result
        result = sentenceOrderKey(a.sentenceId, seed).compareTo(sentenceOrderKey(b.sentenceId, seed))
        if (result != 0) return@Comparator result
        a.sentenceId.compareTo(b.sentenceId)
    }
}

/** 同一天同一句的稳定序：只由句子 id 与会话种子决定，不用 `RANDOM()`。 */
internal fun sentenceOrderKey(sentenceId: Long, seed: Long): Long =
    (sentenceId * 1_000_003L + seed) xor (seed shl 7)

/**
 * 一句练完之后的等级与下次到期（纯函数，可单测）。
 *
 * - 答对升一级（最高 2）；答错降一级（最低 0），最高级连对数清零。
 * - 间隔：没到最高级 7 天；第一次到达最高级并答对 14 天；最高级上再连对 30 天。
 * - 答错一律 7 天后再来。
 */
object SentenceSchedule {
    const val MAX_LEVEL = 2
    const val DAY = 86_400L

    data class Next(val level: Int, val topStreak: Int, val dueAtSec: Long)

    fun next(current: SentenceCandidate?, correct: Boolean, nowSec: Long): Next {
        val level = current?.level?.coerceIn(0, MAX_LEVEL) ?: 0
        val top = current?.topStreak ?: 0
        if (!correct) {
            return Next(level = (level - 1).coerceAtLeast(0), topStreak = 0, dueAtSec = nowSec + 7 * DAY)
        }
        val nextLevel = (level + 1).coerceAtMost(MAX_LEVEL)
        if (nextLevel < MAX_LEVEL) return Next(nextLevel, topStreak = 0, dueAtSec = nowSec + 7 * DAY)
        val streak = top + 1
        val days = if (streak >= 2) 30 else 14
        return Next(nextLevel, topStreak = streak, dueAtSec = nowSec + days * DAY)
    }
}