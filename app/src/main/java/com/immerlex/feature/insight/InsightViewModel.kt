package com.immerlex.feature.insight

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.core.corpus.CorpusRepository
import com.immerlex.core.db.WordDao
import com.immerlex.core.schedule.ScheduleService
import com.immerlex.core.quiz.QuizRun
import com.immerlex.core.quiz.QuizRunStore
import com.immerlex.core.schedule.DailyLoopService
import com.immerlex.core.schedule.HeatDay
import com.immerlex.core.schedule.TrendDay
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 统计页：阅读量（原文页读了几篇、几个词、每天多少）＋ 学习近况（热力图、30 天趋势）
 * ＋ 最近测验。全部只读，回到这一栏重读一次。
 */
class InsightViewModel(
    private val dailyLoop: DailyLoopService,
    private val runs: QuizRunStore,
    private val corpus: CorpusRepository,
    private val wordDao: WordDao,
) : ViewModel() {

    private val _state = MutableStateFlow(InsightUi())
    val state: StateFlow<InsightUi> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        val now = Instant.now()
        val read = corpus.readStats(now, DAYS)
        val today = now.atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
        val byDay = read.daily.associate { it.epochDay to it.words }
        _state.value = InsightUi(
            loading = false,
            heat = dailyLoop.heatGrid(now),
            trend = dailyLoop.trend(now),
            runs = runs.recent(RECENT_RUNS),
            learnedWords = wordDao.learnedCount(),
            masteredWords = wordDao.masteredCount(ScheduleService.MASTERED_INTERVAL_DAYS),
            readArticles = read.articles,
            readWords = read.words,
            todayWords = read.todayWords,
            // 库里只有真读过的那几天有行：这里补成一条从 29 天前到今天、一天一格的柱。
            dailyBars = (DAYS - 1 downTo 0).map { back -> byDay[today - back] ?: 0 },
        )
    }

    private companion object {
        const val DAYS = 30
        const val RECENT_RUNS = 5
    }
}

data class InsightUi(
    val loading: Boolean = true,
    val heat: List<HeatDay> = emptyList(),
    val trend: List<TrendDay> = emptyList(),
    val runs: List<QuizRun> = emptyList(),
    val learnedWords: Int = 0,
    val masteredWords: Int = 0,
    val readArticles: Int = 0,
    val readWords: Int = 0,
    val todayWords: Int = 0,
    val dailyBars: List<Int> = emptyList(),
)
