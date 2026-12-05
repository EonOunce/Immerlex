package com.immerlex.core.schedule

import com.immerlex.core.db.DailyLoopDao
import com.immerlex.core.db.DailyLoopEntity
import com.immerlex.core.db.LOG_SOURCE_QUIZ
import com.immerlex.core.db.MakeupStateDao
import com.immerlex.core.db.MakeupStateEntity
import com.immerlex.core.db.ReviewLogDao
import com.immerlex.core.db.WordDao
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * 今日碰过的词面，分三种：新学、回忆（阅读与提前复习也算）、测验。
 * 分享卡上的数字和词墙出自同一份记录，不会一个说 12 个、另一个只列 8 个。
 */
data class TodayTally(
    val learned: List<String>,
    val recalled: List<String>,
    val quizzed: List<String>,
)

/**
 * 今日页的唯一取数入口（docs/adr/0006 第 1 条）：把已经存在的事实拼成 [DailyInfo]，
 * 并顺手记下两件过后就查不到的事——今天的到期词清空了、补签卡账本变了。
 *
 * [dueCount] 由调用方从 [ScheduleService.pendingQueue] 传来，而不是在这里另算一遍，
 * 这样阅读页头部和今日页永远说同一个数。它认"今天碰过"，所以测完一组就算清掉一部分到期，
 * 凌晨宽限也就当场结束。
 *
 * v5.0 起打卡只认一件事：**当天到期词清零**（docs/adr/0048）。自动补签是纯推导的，不落库；
 * 手上几张卡、上一张卡发到哪一段里程落在 `makeup_state` 这一行。
 */
class DailyLoopService(
    private val loopDao: DailyLoopDao,
    private val logDao: ReviewLogDao,
    private val wordDao: WordDao,
    private val makeupDao: MakeupStateDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** 凌晨那段算不算前一天由它定；默认与今日页、测验、阅读页用同一套规则。 */
    private val boundary: DayBoundary = DayBoundary(loopDao, logDao, zone),
) {

    suspend fun info(now: Instant, dueCount: Int): DailyInfo {
        val today = boundary.dayOf(now)
        val todayDay = today.toEpochDay()
        val dayStart = today.atStartOfDay(zone).toEpochSecond()
        val moments = logDao.reviewsSince(today.minusDays(STREAK_LOOKBACK_DAYS.toLong()).atStartOfDay(zone).toEpochSecond())
        val rows = loopDao.since(todayDay - STREAK_LOOKBACK_DAYS)
        val stored = makeupDao.get() ?: MakeupStateEntity()
        val info = dailyInfoOf(
            DailyLoopInput(
                today = today,
                // 到期词清零的那一刻，今天就算完成——与 `daily_loop` 里已经落过的行合在一起。
                clearedDays = rows.filter { it.dueCleared }.mapTo(HashSet()) { it.epochDay }
                    .apply { if (dueCount == 0) add(todayDay) },
                cardDays = rows.filter { it.makeupConsumed }.mapTo(HashSet()) { it.epochDay },
                dueCount = dueCount,
                // 宽限里"今天"还是昨天，凌晨刚背的那几个词也一样要算进来。
                reviewedToday = moments.filter { it.reviewEpochSec >= dayStart }
                    .map { it.wordId }.distinct().size,
                ledger = MakeupLedger(stored.cards, stored.grantFloor, stored.lastStreak),
            ),
        )
        if (dueCount == 0) {
            val existing = loopDao.byDay(todayDay)
            if (existing?.dueCleared != true) {
                loopDao.upsert(
                    DailyLoopEntity(
                        epochDay = todayDay,
                        dueCleared = true,
                        makeupConsumed = existing?.makeupConsumed == true,
                        quizTotal = existing?.quizTotal ?: 0,
                    ),
                )
            }
        }
        val previous = MakeupLedger(stored.cards, stored.grantFloor, stored.lastStreak)
        if (info.ledger != previous) {
            makeupDao.upsert(
                MakeupStateEntity(
                    cards = info.ledger.cards,
                    grantFloor = info.ledger.grantFloor,
                    lastStreak = info.ledger.lastStreak,
                ),
            )
        }
        return info
    }

    /**
     * 用一张补签卡补最近的那个缺口（今天往前 7 天内），返回补的是哪一天；没卡或没得补返回 null。
     * 先把那天写成"卡补过"、再扣卡——两步之间被系统杀掉时用户会白赚一次补签，宁可这样也不吞卡。
     */
    suspend fun useCard(now: Instant): Long? {
        val today = boundary.dayOf(now).toEpochDay()
        val rows = loopDao.since(today - STREAK_LOOKBACK_DAYS)
        val cleared = rows.filter { it.dueCleared }.mapTo(HashSet()) { it.epochDay }
        val cardDays = rows.filter { it.makeupConsumed }.mapTo(HashSet()) { it.epochDay }
        val target = cardTargetOf(today, coveredDays(cleared, cardDays)) ?: return null
        val state = makeupDao.get() ?: MakeupStateEntity()
        if (state.cards <= 0) return null
        val existing = loopDao.byDay(target)
        loopDao.upsert(
            DailyLoopEntity(
                epochDay = target,
                dueCleared = existing?.dueCleared == true,
                makeupConsumed = true,
                quizTotal = existing?.quizTotal ?: 0,
            ),
        )
        makeupDao.upsert(state.copy(cards = state.cards - 1))
        return target
    }

    /** 输入与 [info] 同源：都按本机时区把 `review_logs` 的时刻落到日历日上。 */
    suspend fun heatGrid(now: Instant, weeks: Int = HEATMAP_WEEKS): List<HeatDay> {
        val today = now.atZone(zone).toLocalDate()
        val start = today.with(DayOfWeek.MONDAY).minusWeeks((weeks - 1).toLong())
        val since = start.atStartOfDay(zone).toEpochSecond()
        return heatGridOf(logDao.reviewsSince(since), today, weeks, zone)
    }

    /**
     * 分享卡上的今日：数字按不重复词数算，与热力图一个口径；词墙用同一批词，按字母排。
     * 一个词今天既学过又回忆过，会同时出现在两边——这三行回答的是三种动作，不是加法。
     */
    suspend fun todayTally(now: Instant): TodayTally {
        val since = boundary.startOf(now)
        return TodayTally(
            learned = wordsOf(logDao.learnedWordIdsSince(since)),
            recalled = wordsOf(logDao.recalledWordIdsSince(since)),
            quizzed = wordsOf(logDao.recalledWordIdsBySourceSince(LOG_SOURCE_QUIZ, since)),
        )
    }

    /** 词面按字母排；卡片上的数字也数这一份，两边不会各说各的。 */
    private suspend fun wordsOf(ids: List<Long>): List<String> =
        if (ids.isEmpty()) emptyList() else wordDao.findByIds(ids).map { it.word }.sortedBy { it.lowercase() }

    /** 趋势图与热力图同源，只是窗口从整周网格换成最近 [days] 天。 */
    suspend fun trend(now: Instant, days: Int = TREND_DAYS): List<TrendDay> {
        val today = now.atZone(zone).toLocalDate()
        val start = today.minusDays((days - 1).toLong())
        return trendSeriesOf(
            logDao.reviewsSince(start.atStartOfDay(zone).toEpochSecond()),
            today,
            days,
            zone,
        )
    }

    private fun epochDay(epochSec: Long): Long =
        Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate().toEpochDay()
}
