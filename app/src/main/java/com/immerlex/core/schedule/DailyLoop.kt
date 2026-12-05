package com.immerlex.core.schedule

import java.time.LocalDate

/**
 * 补签卡账本（docs/adr/0048）。`cards` 是手上的卡数；`grantFloor` 是上一张卡发放时的连续天数，
 * `lastStreak` 记上一次算出来的连续天数——连续一断（[ledgerAfter] 里 streak 变小）就从零重算，
 * 免得断了以后靠旧里程再领一张。
 */
data class MakeupLedger(
    val cards: Int = 0,
    val grantFloor: Int = 0,
    val lastStreak: Int = 0,
)

/**
 * 打卡与补签的规则层（docs/adr/0048）。纯函数，输入全是已经存在的事实：
 * 哪些天清空过到期词、哪些天用补签卡补过，来自 `daily_loop`；卡数与发放里程来自 `makeup_state`。
 */
data class DailyLoopInput(
    val today: LocalDate,
    /** 当天把到期词清完了——这才是"完成全部任务"，也是打卡。 */
    val clearedDays: Set<Long>,
    /** 用补签卡补回来的那些天。 */
    val cardDays: Set<Long>,
    val dueCount: Int,
    val reviewedToday: Int,
    val ledger: MakeupLedger = MakeupLedger(),
)

data class DailyInfo(
    val dueCount: Int,
    val reviewedToday: Int,
    val streakDays: Int,
    val clearedToday: Boolean,
    /** 今天这次完成自动补回的那一天，没有就是 null。 */
    val autoFillDay: Long?,
    /** 手上还有几张补签卡。 */
    val cards: Int,
    /** 下一张卡能补的那一天（今天往前 7 天内最近的缺口），没得补就是 null。 */
    val cardTarget: Long?,
    /** 算过这次之后的账本：[DailyLoopService] 拿它决定要不要落库。 */
    val ledger: MakeupLedger,
)

/** 回看上限：连续天数不会真的数到一千天，再多就是数据异常。 */
const val STREAK_LOOKBACK_DAYS = 400

/** 最多攒三张补签卡。 */
const val CARD_MAX = 3

/** 连续完成这么多天送一张补签卡。 */
const val CARD_DAYS = 14

/** 自动补签只往回看 7 天；卡也一样。 */
private const val FILL_WINDOW_DAYS = 7L

fun dailyInfoOf(input: DailyLoopInput): DailyInfo {
    val today = input.today.toEpochDay()
    val fills = autoFillAssignments(input.clearedDays, input.cardDays)
    val covered = input.clearedDays + input.cardDays + fills.keys
    val streak = streakOf(covered, today)
    val ledger = ledgerAfter(streak, input.ledger)
    return DailyInfo(
        dueCount = input.dueCount,
        reviewedToday = input.reviewedToday,
        streakDays = streak,
        clearedToday = today in input.clearedDays,
        autoFillDay = fills.entries.firstOrNull { it.value == today }?.key,
        cards = ledger.cards,
        cardTarget = cardTargetOf(today, covered),
        ledger = ledger,
    )
}

/**
 * 自动补签：每个"完成全部任务"的日子，往回 7 天里挑最近的一个缺口补上，一天只补一天。
 * 所以一周缺了两天、后来只干满一天，也只补回一天。返回 `补回来的那天 -> 干满的那天`。
 *
 * 卡补过的天先算"已有着落"，自动补签不去抢——卡补的是自动补签补不到的地方，
 * 先算自动再算卡，两者的落点都不会因为对方而移动。
 */
fun autoFillAssignments(clearedDays: Set<Long>, cardDays: Set<Long>): Map<Long, Long> {
    if (clearedDays.isEmpty()) return emptyMap()
    val covered = HashSet<Long>(clearedDays.size + cardDays.size)
    covered.addAll(clearedDays)
    covered.addAll(cardDays)
    val first = (clearedDays + cardDays).min()
    val filled = LinkedHashMap<Long, Long>()
    for (done in clearedDays.sorted()) {
        var day = done - 1
        val floor = maxOf(done - FILL_WINDOW_DAYS, first)
        while (day >= floor) {
            if (day !in covered) {
                filled[day] = done
                covered.add(day)
                break
            }
            day--
        }
    }
    return filled
}

/** 打过卡的每一天：清空的 + 卡补的 + 自动补回来的。 */
fun coveredDays(clearedDays: Set<Long>, cardDays: Set<Long>): Set<Long> =
    clearedDays + cardDays + autoFillAssignments(clearedDays, cardDays).keys

/**
 * 从今天往回数连续的天数；今天还没完成就从昨天起数（不算断），历史断在哪就停在哪。
 */
private fun streakOf(covered: Set<Long>, today: Long): Int {
    if (covered.isEmpty()) return 0
    var day = if (today in covered) today else today - 1
    var days = 0
    val floorDay = maxOf(today - STREAK_LOOKBACK_DAYS, covered.min())
    while (day >= floorDay && day in covered) {
        days++
        day--
    }
    return days
}

/**
 * 连续天数每攒够 [CARD_DAYS] 天发一张卡，最多 [CARD_MAX] 张。
 * 连续断了（[streak] 比上次小）就把里程清零重算；[grantFloor] 让发过卡的那段不再重复算。
 */
private fun ledgerAfter(streak: Int, ledger: MakeupLedger): MakeupLedger {
    val floor = if (streak < ledger.lastStreak) 0 else ledger.grantFloor
    val fresh = (streak - floor) / CARD_DAYS
    return MakeupLedger(
        cards = minOf(CARD_MAX, ledger.cards + fresh),
        grantFloor = floor + fresh * CARD_DAYS,
        lastStreak = streak,
    )
}

/** 手工用卡时补哪一天：今天往前 7 天里最近的一个缺口，早于第一天的日子不补。 */
fun cardTargetOf(today: Long, covered: Set<Long>): Long? {
    if (covered.isEmpty()) return null
    val floor = maxOf(today - FILL_WINDOW_DAYS, covered.min())
    var day = today - 1
    while (day >= floor) {
        if (day !in covered) return day
        day--
    }
    return null
}
