package com.immerlex.core.reward

import androidx.room.withTransaction
import com.immerlex.core.db.ImmerlexDatabase
import com.immerlex.core.db.MakeupStateEntity
import com.immerlex.core.db.RM_REASON_MILESTONE
import com.immerlex.core.db.RM_REASON_MILESTONE_SEEN
import com.immerlex.core.db.RM_REASON_QUIZ_STREAK
import com.immerlex.core.db.RM_REASON_SENTENCE_STREAK
import com.immerlex.core.db.RoommateLedgerEntity
import com.immerlex.core.db.StudyComboEntity
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 连对与连续里程碑的奖励规则（纯函数，单测用）：
 * - 连对每 5 个换 1 条鱼，不封顶；
 * - 里程碑节点 = 7、30、100、之后每 100、365；
 * - 7 天 3 条鱼，30 天补签卡（满 3 张折 3 条鱼），100 及之后每 100 给 5 条，365 给 10 条。
 */
object StreakMath {
    const val EVERY = 5
    const val CARD_MAX = 3
    const val CARD_FALLBACK_FISH = 3

    fun quizFish(bestStreak: Int): Int = bestStreak.coerceAtLeast(0) / EVERY

    fun isMilestone(streakDays: Int): Boolean =
        streakDays == 7 || streakDays == 30 || streakDays == 365 ||
            (streakDays >= 100 && streakDays % 100 == 0)

    fun milestoneFish(streakDays: Int): Int = when {
        streakDays == 7 -> 3
        streakDays == 365 -> 10
        streakDays >= 100 && streakDays % 100 == 0 -> 5
        else -> 0
    }

    fun milestoneGivesCard(streakDays: Int): Boolean = streakDays == 30
}

/**
 * 把连对与里程碑折成小鱼干，写进室友那张唯一的账本。
 *
 * 去重键就是"这件事只该发生一次"的证明：
 * 测验一组 `qs:<天>:<入口>:<开始秒>`、长难句 `ss:<轮>:<连对数>`、里程碑 `ms:<天>:<节点>`。
 * 因为去重键唯一，重复调用不会重复发钱；`insertIgnore` 返回 -1 就是已经发过。
 */
class StreakRewards(
    private val db: ImmerlexDatabase,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    data class SentenceResult(val combo: Int, val fish: Int)
    data class Milestone(val node: Int, val fish: Int, val cardGranted: Boolean)

    /** 一组测验（含连连看）做完：最长连对每 5 个换 1 条鱼，返回这次实际到账多少。 */
    suspend fun quizGroup(dayKey: Long, mode: String, startedAtSec: Long, bestStreak: Int): Int =
        withContext(Dispatchers.IO) {
            val fish = StreakMath.quizFish(bestStreak)
            if (fish <= 0) return@withContext 0
            val key = "qs:$dayKey:$mode:$startedAtSec"
            val inserted = db.roommateLedgerDao().insertIgnore(
                RoommateLedgerEntity(
                    atSec = now().epochSecond,
                    dayKey = dayKey,
                    amount = fish,
                    reason = RM_REASON_QUIZ_STREAK,
                    dedupeKey = key,
                ),
            )
            if (inserted > 0) fish else 0
        }

    /** 长难句拼对/拼错：连续拼对累计到 5 的倍数时发 1 条鱼；答错清零并进入下一轮。 */
    suspend fun sentence(answeredCorrectly: Boolean): SentenceResult = withContext(Dispatchers.IO) {
        db.withTransaction {
            val prior = db.studyComboDao().get() ?: StudyComboEntity()
            val combo = if (answeredCorrectly) prior.combo + 1 else 0
            val cycle = if (answeredCorrectly) prior.cycle else prior.cycle + 1
            db.studyComboDao().upsert(
                StudyComboEntity(
                    id = 1,
                    combo = combo,
                    cycle = cycle,
                    updatedAtSec = now().epochSecond,
                ),
            )
            var fish = 0
            if (answeredCorrectly && combo % StreakMath.EVERY == 0) {
                val inserted = db.roommateLedgerDao().insertIgnore(
                    RoommateLedgerEntity(
                        atSec = now().epochSecond,
                        dayKey = today(),
                        amount = 1,
                        reason = RM_REASON_SENTENCE_STREAK,
                        dedupeKey = "ss:$cycle:$combo",
                    ),
                )
                if (inserted > 0) fish = 1
            }
            SentenceResult(combo, fish)
        }
    }

    /**
     * 今天该不该放这场庆祝：奖励已经发过也没关系，只要用户还没点掉，"看过"标记就不存在，
     * 页面重建、换一次 ViewModel 都还能把它摆出来。
     */
    suspend fun pendingMilestone(dayKey: Long, streakDays: Int): Milestone? = withContext(Dispatchers.IO) {
        if (!StreakMath.isMilestone(streakDays)) return@withContext null
        val seenKey = "msseen:$dayKey:$streakDays"
        if (db.roommateLedgerDao().countKey(seenKey) > 0) return@withContext null
        val key = "ms:$dayKey:$streakDays"
        val claimed = milestone(dayKey, streakDays)
        val fish = claimed?.fish ?: db.roommateLedgerDao().amountOf(key)
        Milestone(streakDays, fish, claimed?.cardGranted ?: false)
    }

    /** 用户点掉（或它自己走掉）这场庆祝：写一条 0 元标记，之后重开也不再弹。 */
    suspend fun markMilestoneShown(dayKey: Long, node: Int) = withContext(Dispatchers.IO) {
        db.roommateLedgerDao().insertIgnore(
            RoommateLedgerEntity(
                atSec = now().epochSecond,
                dayKey = dayKey,
                amount = 0,
                reason = RM_REASON_MILESTONE_SEEN,
                dedupeKey = "msseen:$dayKey:$node",
            ),
        )
    }

    /** 连续天数到达里程碑：每次到达都发；同一 (天, 节点) 只发一次。 */
    suspend fun milestone(dayKey: Long, streakDays: Int): Milestone? = withContext(Dispatchers.IO) {
        if (!StreakMath.isMilestone(streakDays)) return@withContext null
        db.withTransaction {
            val wantsCard = StreakMath.milestoneGivesCard(streakDays)
            val makeup = if (wantsCard) db.makeupStateDao().get() else null
            val cardFull = wantsCard && (makeup?.cards ?: 0) >= StreakMath.CARD_MAX
            val fish = if (cardFull) StreakMath.CARD_FALLBACK_FISH else StreakMath.milestoneFish(streakDays)
            val inserted = db.roommateLedgerDao().insertIgnore(
                RoommateLedgerEntity(
                    atSec = now().epochSecond,
                    dayKey = dayKey,
                    amount = fish,
                    reason = RM_REASON_MILESTONE,
                    dedupeKey = "ms:$dayKey:$streakDays",
                ),
            )
            if (inserted <= 0) return@withTransaction null
            var cardGranted = false
            if (wantsCard && !cardFull) {
                db.makeupStateDao().upsert(
                    (makeup ?: MakeupStateEntity()).copy(cards = (makeup?.cards ?: 0) + 1),
                )
                cardGranted = true
            }
            Milestone(streakDays, fish, cardGranted)
        }
    }

    private fun today(): Long =
        now().atZone(zone()).toLocalDate().toEpochDay()
}