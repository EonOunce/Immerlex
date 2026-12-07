package com.immerlex.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.core.corpus.CorpusRepository
import com.immerlex.core.reward.CelebrationCenter
import com.immerlex.core.reward.StreakRewards
import com.immerlex.core.schedule.DayBoundary
import com.immerlex.core.corpus.SentenceSelection
import com.immerlex.core.db.ChapterDao
import com.immerlex.core.quiz.QuizMode
import com.immerlex.core.quiz.QuizResumeStore
import com.immerlex.core.quiz.QuizRound
import com.immerlex.core.quiz.QuizService
import com.immerlex.core.roommate.RoommateService
import com.immerlex.core.schedule.DailyLoopService
import com.immerlex.core.schedule.HeatDay
import com.immerlex.core.schedule.ScheduleService
import com.immerlex.core.settings.Accent
import com.immerlex.core.settings.AppPreferences
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class HomeState(
    val loading: Boolean = true,
    val due: Int = 0,
    val newWords: Int = 0,
    val done: Int = 0,
    val streak: Int = 0,
    /** 手上还有几张补签卡。 */
    val makeupCards: Int = 0,
    /** 今天干满全部任务后自动补回来的那一天（epochDay）；没补回就是 null。 */
    val makeupAutoDay: Long? = null,
    /** 一张卡此刻能补的那一天（最近的一个空档，epochDay）；没有空档就是 null。 */
    val makeupTarget: Long? = null,
    val hasChapter: Boolean = false,
    val chapterNumber: Int = 0,
    val heat: List<HeatDay> = emptyList(),
    /** 今日碰过的词面：分享卡上的数字和词墙都出自这三份，不另算一套。 */
    val learnedToday: List<String> = emptyList(),
    val recalledToday: List<String> = emptyList(),
    val quizzedToday: List<String> = emptyList(),
    val quizCount: Int = 0,
    val quizResumable: Boolean = false,
    val reviewCount: Int = 0,
    val reviewResumable: Boolean = false,
    val earlyCount: Int = 0,
    val trickyCount: Int = 0,
    val matchPairs: Int = 0,
    /** 读过、切得出块、真能进组练的句子数；判断与长难句入口同一把尺（[SentenceSelection.SESSION_SIZE]）。 */
    val sentencePlayable: Int = 0,
    /** 读过一组以上、今天全练完了：入口写「练完啦」。 */
    val sentenceFinished: Boolean = false,
    /** 语料里已经有可练的句子，但读过的不够一组——卡片写「先读一篇」。 */
    val sentenceNeedsReading: Boolean = false,
    val roomMet: Boolean = false,
    val roomName: String = "",
    val roomLine: String = "",
    val roomBalance: Int = 0,
    /** 室友今天那张表情的文件路径；没导入素材时为 null。 */
    val roomAvatarPath: String? = null,
    /** 刚做完一组回到今日页，室友便签要说的一句：存的是那一组的连对数，0 = 不说。 */
    val momentStreak: Int = 0,
    /** 刚到达的连续里程碑；0 = 没有要庆祝的。 */
    val milestoneNode: Int = 0,
    val milestoneFish: Int = 0,
    val milestoneCard: Boolean = false,
)

/**
 * 今日任务页。数字全部来自 [ScheduleService.pendingQueue] 与 [DailyLoopService]：
 * 首页那个"今日到期"只数今天还没碰过的词，测过一轮的当场减掉。
 * 章节生成仍用原始到期队列，两边不是同一个数，也不该是。
 */
class HomeViewModel(
    private val dailyLoop: DailyLoopService,
    private val schedule: ScheduleService,
    private val quiz: QuizService,
    private val resume: QuizResumeStore,
    private val chapterDao: ChapterDao,
    private val prefs: AppPreferences,
    private val roommate: RoommateService,
    private val corpus: CorpusRepository,
    private val boundary: DayBoundary,
    private val rewards: StreakRewards,
    private val center: CelebrationCenter,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    // 启动时 init 与界面 LaunchedEffect 会各跑一次 load()；里程碑与室友那句话放在字段里，
    // 否则后完成的那次 load 会用一个空值把先拿到的东西冲掉（账本已经落库，界面却看不到）。
    private var pendingMilestone: StreakRewards.Milestone? = null
    private var momentStreak = 0

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            center.moments.collect { moment ->
                if (_state.value.roomMet && moment.bestStreak >= 3) {
                    momentStreak = moment.bestStreak
                    _state.value = _state.value.copy(momentStreak = momentStreak)
                }
            }
        }
    }

    fun dismissMoment() {
        momentStreak = 0
        _state.value = _state.value.copy(momentStreak = 0)
    }

    fun dismissMilestone() {
        val shown = pendingMilestone ?: return
        pendingMilestone = null
        _state.value = _state.value.copy(milestoneNode = 0, milestoneFish = 0, milestoneCard = false)
        viewModelScope.launch {
            rewards.markMilestoneShown(boundary.dayOf(Instant.now().epochSecond), shown.node)
        }
    }

    /** 从阅读页打分回来时要重算：连续天数和"今日已完成"跟着打分走。 */
    fun refresh() = viewModelScope.launch { load() }

    /** 今日页顶部的两个小圆点直接换主色：走 appearance StateFlow，全 app 当场跟着换。 */
    fun setAccent(value: Accent) {
        prefs.accent = value
    }

    /** 用一张补签卡把最近的那处空档补上，然后重算连续天数与手上剩几张。 */
    fun useMakeupCard() = viewModelScope.launch {
        dailyLoop.useCard(Instant.now())
        load()
    }

    private suspend fun load() {
        val now = Instant.now()
        val limit = prefs.dailyNewLimit
        // 首页那个数是"今天还没碰的"：测过一轮的词当场从到期里减掉，即使它明天照样到期。
        val queue = schedule.pendingQueue(now, limit)
        val info = dailyLoop.info(now, queue.reviewWords.size + queue.newWords.size)
        val tally = dailyLoop.todayTally(now)
        val latest = chapterDao.latest(prefs.genre)
        val room = roommate.hook(now)
        val segments = prefs.quizSegments
        val today = quiz.todayTotal(now, limit)
        val corpusStats = corpus.stats()
        rewards.pendingMilestone(boundary.dayOf(now.epochSecond), info.streakDays)?.let { pendingMilestone = it }
        _state.value = HomeState(
            loading = false,
            due = info.dueCount,
            newWords = queue.newWords.size,
            done = info.reviewedToday,
            streak = info.streakDays,
            makeupCards = info.cards,
            makeupAutoDay = info.autoFillDay,
            makeupTarget = info.cardTarget,
            hasChapter = latest != null,
            chapterNumber = latest?.number ?: 0,
            heat = dailyLoop.heatGrid(now),
            learnedToday = tally.learned,
            recalledToday = tally.recalled,
            quizzedToday = tally.quizzed,
            // 入口数字与测验自己的候选集合同源：今天到期或今天刚学过、且今天还没碰过的词。
            // 一段几道 = 今天总词数 ÷ 设置里的段数，所以入口显示的就是这一组能测多少，不是候选池总数。
            quizCount = quizCount(quiz.dueCandidateIds(now, limit).size, today, segments),
            // 答完最后一题却没点完成时候选已经清零，入口只有靠存下的会话才还能进去。
            quizResumable = resume.has(QuizMode.DUE),
            // 今日复习：今天已经测过、还没真认出来的那些词，和到期组同一批，只是换了扇门。
            reviewCount = quizCount(quiz.reviewCandidates(now).size, today, segments),
            reviewResumable = resume.has(QuizMode.REVIEW),
            // 提前复习与易错练习不跟今天到期绑定：今天没词时按各自的池子除，免得休息日两个入口都空着。
            earlyCount = quizCount(quiz.earlyCandidates(now).size, today, segments),
            // 易错练习没标过的词就整条入口不出现，所以这里只报真实可练的个数。
            trickyCount = quizCount(quiz.trickyCandidates(now).size, today, segments),
            // 连连看与「今日测验」同一批词，数的是这一段能摆几对（凑不满一对就不出现）。
            matchPairs = quiz.matchPairCount(now, limit, segments),
            // 入口报"今天还能练几句"：读过、切得出块、今天还没练过；练完归零就写「练完啦」。
            sentencePlayable = corpus.availablePlayableCount(boundary.startOf(now)),
            // 有可练句但真正读过的凑不满一组：卡片不能报一个点进去就被拦下的数。
            sentenceNeedsReading = corpusStats.playable > 0 &&
                corpusStats.readPlayable < SentenceSelection.SESSION_SIZE,
            sentenceFinished = corpusStats.readPlayable >= SentenceSelection.SESSION_SIZE &&
                corpus.availablePlayableCount(boundary.startOf(now)) == 0,
            roomMet = room.met,
            roomName = room.name,
            roomLine = room.line,
            roomBalance = room.balance,
            roomAvatarPath = room.avatarPath,
            momentStreak = momentStreak,
            milestoneNode = pendingMilestone?.node ?: 0,
            milestoneFish = pendingMilestone?.fish ?: 0,
            milestoneCard = pendingMilestone?.cardGranted ?: false,
        )
    }

    /** 入口说"这一组能做几个"：池子与"今天总词数 ÷ 段数"取小的，和测验里切出来的那一段对齐。 */
    private fun quizCount(pool: Int, todayTotal: Int, segments: Int): Int =
        pool.coerceAtMost(QuizRound.perSegmentOr(todayTotal, pool, segments))
}
