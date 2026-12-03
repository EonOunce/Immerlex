package com.immerlex.core.corpus

import kotlin.math.abs

/** 同一句的两种练法：拼装（词块）与自写（7 天后凭记忆写整句）。 */
enum class PracticeMode { ASSEMBLY, SELF_WRITE }

/**
 * 选句前的候选：一句可练的原文、它命中了哪些目标词，以及这台机器上的练习进度。
 * `lastAtSec` 为空 = 从没练过；`visits` 只数真正到访过几次。
 */
data class SentenceCandidate(
    val sentenceId: Long,
    val text: String,
    val tokenCount: Int,
    val visits: Int = 0,
    val lastAtSec: Long? = null,
    val surfaceHits: Set<String> = emptySet(),
    val lemmaHits: Set<String> = emptySet(),
)

/**
 * 一组里的一句。`firstVisit` = 这句第一次被练到，组末「其中首次到访 N 句」数它；
 * `targetWords` 是这一句命中的正在学的词，屏上那句「练：work」就取它。
 */
data class SelectedSentence(
    val sentenceId: Long,
    val text: String,
    val tokenCount: Int,
    val mode: PracticeMode,
    val firstVisit: Boolean,
    val hits: Int,
    val targetWords: List<String> = emptyList(),
)

/**
 * 确定性选句（路线文档 §6.2 / §6.3 / §9）。
 *
 * - 今天已经练过的句子直接排除；
 * - 首选 7 天内没碰过的；一组凑不满才拿最近碰过的补位，补位的不再算「首次到访」；
 * - 排序：命中几个目标词（surface 命中优先于 lemma）→ 没练过先 → 距上次更久先 →
 *   句长更接近 25 词 → [sentenceOrderKey] 稳定打散。同一份候选同一天，顺序恒定；
 * - 练法按到访次数的奇偶循环：0 次拼装，第 1 次之后自写，第 2 次之后又回拼装。
 */
object SentenceSelection {
    const val SESSION_SIZE = 3
    const val RECENT_DAYS = 7L
    const val TARGET_TOKENS = 25

    fun recentCutoff(dayStartSec: Long): Long = dayStartSec - RECENT_DAYS * 86_400L

    fun select(
        candidates: List<SentenceCandidate>,
        dayStartSec: Long,
        sevenDayCutoffSec: Long,
        seed: Long,
        size: Int = SESSION_SIZE,
    ): List<SelectedSentence> {
        if (size <= 0) return emptyList()
        val ranked = candidates
            .filter { (it.lastAtSec ?: Long.MIN_VALUE) < dayStartSec }
            .sortedWith(comparator(seed))
        val fresh = ranked.filter { (it.lastAtSec ?: Long.MIN_VALUE) <= sevenDayCutoffSec }
        val recent = ranked.filter { (it.lastAtSec ?: Long.MIN_VALUE) > sevenDayCutoffSec }
        val picked = ArrayList<SentenceCandidate>(size)
        val seen = HashSet<Long>()
        for (candidate in fresh + recent) {
            if (picked.size == size) break
            if (seen.add(candidate.sentenceId)) picked += candidate
        }
        return picked.map(::toSelected)
    }

    fun modeOf(visits: Int): PracticeMode =
        if (visits % 2 == 1) PracticeMode.SELF_WRITE else PracticeMode.ASSEMBLY

    private fun toSelected(candidate: SentenceCandidate) = SelectedSentence(
        sentenceId = candidate.sentenceId,
        text = candidate.text,
        tokenCount = candidate.tokenCount,
        mode = modeOf(candidate.visits),
        firstVisit = candidate.visits == 0,
        hits = candidate.surfaceHits.size + candidate.lemmaHits.size,
        targetWords = candidate.surfaceHits.sorted() + candidate.lemmaHits.sorted(),
    )

    private fun comparator(seed: Long) = Comparator<SentenceCandidate> { a, b ->
        var result = b.surfaceHits.size.compareTo(a.surfaceHits.size)
        if (result != 0) return@Comparator result
        result = b.lemmaHits.size.compareTo(a.lemmaHits.size)
        if (result != 0) return@Comparator result
        result = practiceRank(a).compareTo(practiceRank(b))
        if (result != 0) return@Comparator result
        result = (a.lastAtSec ?: Long.MIN_VALUE).compareTo(b.lastAtSec ?: Long.MIN_VALUE)
        if (result != 0) return@Comparator result
        result = abs(a.tokenCount - TARGET_TOKENS).compareTo(abs(b.tokenCount - TARGET_TOKENS))
        if (result != 0) return@Comparator result
        result = sentenceOrderKey(a.sentenceId, seed).compareTo(sentenceOrderKey(b.sentenceId, seed))
        if (result != 0) return@Comparator result
        a.sentenceId.compareTo(b.sentenceId)
    }

    private fun practiceRank(candidate: SentenceCandidate): Int = if (candidate.visits == 0) 0 else 1
}

/** 同一天同一句的稳定序：只由句子 id 与会话种子决定，不用 `RANDOM()`。 */
internal fun sentenceOrderKey(sentenceId: Long, seed: Long): Long =
    (sentenceId * 1_000_003L + seed) xor (seed shl 7)
