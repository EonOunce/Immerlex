package com.immerlex.feature.quiz

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.core.material.LookupResult
import com.immerlex.core.material.WordLookup
import com.immerlex.core.quiz.QuizMaterialPrep
import com.immerlex.core.quiz.QuizMode
import com.immerlex.core.quiz.QuizQuestion
import com.immerlex.core.quiz.QuizResume
import com.immerlex.core.quiz.QuizResumeStore
import com.immerlex.core.quiz.QuizRunRecord
import com.immerlex.core.quiz.QuizRunSaved
import com.immerlex.core.quiz.QuizRunStore
import com.immerlex.core.quiz.QuizService
import com.immerlex.core.quiz.QuizSession
import com.immerlex.core.quiz.QuizStage
import com.immerlex.core.reward.CelebrationCenter
import com.immerlex.core.reward.StreakRewards
import com.immerlex.core.reward.StudyMoment
import com.immerlex.core.quiz.QuizType
import com.immerlex.core.settings.AppPreferences
import com.immerlex.core.tricky.TrickyRepository
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class QuizPhase { LOADING, EMPTY, QUESTION, DONE, ERROR }

data class QuizState(
    val phase: QuizPhase = QuizPhase.LOADING,
    val mode: QuizMode = QuizMode.DUE,
    val stage: QuizStage = QuizStage.COLLECTING,
    /** true 表示当前是答错后的当堂重练：不写记录、不计分。 */
    val practice: Boolean = false,
    val question: QuizQuestion? = null,
    val index: Int = 0,
    val total: Int = 0,
    val chosen: Int? = null,
    val correct: Boolean = false,
    val correctCount: Int = 0,
    val roundTotal: Int = 0,
    val group: Int = 1,
    /** 有答错的词排在末尾重练：最后一题的按钮因此仍写"下一题"，点了不该以为会话结束。 */
    val practiceQueued: Boolean = false,
    /** 按过「不确定」：没选任何一项，答案照样翻开，记账按答错走。 */
    val doubt: Boolean = false,
    /** 这一组里已经标过易错的词：只有没标过的才问那一句"要不要标"。 */
    val trickyIds: Set<Long> = emptySet(),
    /** 连对够次数后，这个词的词面：问一句要不要移出易错；没得问就是 null。 */
    val retirement: String? = null,
    /** 出题前的素材账：库里已有几个词的素材、几个还得问模型；0/0 表示还没算出来。 */
    val materialReady: Int = 0,
    val materialToAsk: Int = 0,
    val materialCanAsk: Boolean = false,
    /** 这组里连对了几个、最长连过一段几个。 */
    val streak: Int = 0,
    val bestStreak: Int = 0,
    /** 结果页那句"破纪录"：这一组留底之后才知道，所以是 null 直到写完。 */
    val record: QuizRunSaved? = null,
    /** 这组答错的词面：结果页下面那一列词墙，写完留底才摆出来。 */
    val missed: List<String> = emptyList(),
    /**
     * 今天测过、还没真认出来的词有几个，决定结果页那颗主按钮是「再过一遍」还是「再测一组」。
     * null 只在到期组与补测组出现：那几个词要查库才知道，数出来之前那颗按钮先不摆。
     */
    val reviewCount: Int? = null,
    /** 答题时点题干里的一个词查到的结果；null 就是没开着。查词只读，不动词库与记录。 */
    val lookup: LookupResult? = null,
    /** 这一组连对换到的小鱼干；结果页那一行只在真到账时出现。 */
    val rewardFish: Int = 0,
) {
    val answered: Boolean get() = chosen != null || doubt
    val isLast: Boolean get() = total > 0 && index >= total - 1
    val showsFinish: Boolean get() = isLast && !practiceQueued

    /** 练习轮只是当堂重练，答对也不计入本组得分，也不算进连对。 */
    fun afterAnswer(index: Int, correct: Boolean): QuizState {
        val run = if (practice) streak else if (correct) streak + 1 else 0
        return copy(
            chosen = index,
            correct = correct,
            correctCount = correctCount + if (correct && !practice) 1 else 0,
            streak = run,
            bestStreak = maxOf(bestStreak, run),
        )
    }

    /** 不确定就是没记住：没有"你选的这一项"可标，只把答案翻开；连对到此为止。 */
    fun afterDoubt(): QuizState = copy(
        doubt = true,
        correct = false,
        streak = if (practice) streak else 0,
    )

    /** 换下一题：上一题的选择、"不确定"与查词结果都该清掉。 */
    fun fresh(): QuizState =
        copy(chosen = null, correct = false, doubt = false, retirement = null, lookup = null)
}

/**
 * 一次测验会话的状态机：出题 → 逐题作答（提交即记账）→ 答错的词换题型重练（不计分）
 * → 结果页。提前复习在结果页可以"再来一组"。
 * 记账全部交给 [QuizService]，这里只决定"现在给用户看哪一屏"。
 */
class QuizViewModel(
    private val quiz: QuizService,
    private val prefs: AppPreferences,
    private val resume: QuizResumeStore,
    private val tricky: TrickyRepository,
    private val runs: QuizRunStore,
    private val lookup: WordLookup,
    private val rewards: StreakRewards,
    private val center: CelebrationCenter,
) : ViewModel() {

    private val _state = MutableStateFlow(QuizState())
    val state: StateFlow<QuizState> = _state.asStateFlow()

    private var questions: List<QuizQuestion> = emptyList()
    private var alternatives: Map<Long, QuizQuestion> = emptyMap()
    private val wrong = mutableListOf<QuizQuestion>()
    private var practiceQuestions: List<QuizQuestion> = emptyList()
    private var excluded: Set<Long> = emptySet()
    private var started = false
    /** 这一组是哪一秒开始摆到面前的：留底时按它把这一组自己写的几笔从历史里认出来。 */
    private var startedAtSec = 0L
    private val saveLock = Mutex()

    /** 路由进入时调用一次；配置变更后重复调用不能把进度清掉。 */
    fun start(mode: QuizMode) {
        if (started) return
        started = true
        _state.value = QuizState(phase = QuizPhase.LOADING, mode = mode)
        viewModelScope.launch {
            val saved = try {
                resume.load(mode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 读不到就当没存过：重排一组，不能因为一行坏数据把用户卡在"正在准备题目"。
                null
            }
            if (saved != null && restore(saved)) return@launch
            plan(mode)
        }
    }

    fun answer(index: Int) {
        val current = _state.value
        val question = current.question ?: return
        if (current.answered || index !in question.options.indices) return
        val correct = question.options[index].correct
        _state.value = current.afterAnswer(index, correct)
        if (!current.practice) {
            if (!correct) markMissed(question)
            viewModelScope.launch {
                quiz.record(question, correct)
                if (correct) offerRetirement(question)
            }
        }
        persist()
    }

    /**
     * 点题干里的某一段文字：认出它是不是一个已知短语，再查一次。
     * 只有句子挖空与英文释义选词开放这件事——这两种题的考点是那个空、是目标词，
     * 题干里其余的英文默认是看得懂的，答之前就该能查；其余题型的题干本身就是考点。
     * 目标词面整段挡掉：点它等于把答案递到眼前。查不到也弹一张卡，明说"没查到"。
     */
    fun lookupAt(offset: Int) {
        val current = _state.value
        if (current.phase != QuizPhase.QUESTION) return
        val question = current.question ?: return
        if (question.type != QuizType.CLOZE && question.type != QuizType.DEFINITION) return
        viewModelScope.launch {
            val query = lookup.phraseAt(question.prompt, offset, listOf(question.word)) ?: return@launch
            val result = lookup.lookup(query)
            if (_state.value.question?.wordId == question.wordId) {
                _state.value = _state.value.copy(lookup = result)
            }
        }
    }

    fun closeLookup() {
        _state.value = _state.value.copy(lookup = null)
    }

    /** 「不确定」按答错走：翻开答案、排进末尾重练、记一次忘了。 */
    fun doubt() {
        val current = _state.value
        val question = current.question ?: return
        if (current.answered) return
        _state.value = current.afterDoubt()
        if (!current.practice) {
            markMissed(question)
            viewModelScope.launch { quiz.record(question, correct = false) }
        }
        persist()
    }

    /** 答错或不确定时问一句要不要标成易错词：只打标记，不替用户挂易混。 */
    fun markTricky() {
        val current = _state.value
        val question = current.question ?: return
        if (question.wordId in current.trickyIds) return
        _state.value = current.copy(trickyIds = current.trickyIds + question.wordId)
        viewModelScope.launch { tricky.mark(question.word) }
    }

    /** 标了易错的词连对够了次数，才问那一句"要不要移出"：这一题还摆在面前时问才有意义。 */
    private suspend fun offerRetirement(question: QuizQuestion) {
        val name = quiz.retirementCandidate(question.wordId) ?: return
        if (_state.value.question?.wordId == question.wordId) {
            _state.value = _state.value.copy(retirement = name)
        }
    }

    /** 移出易错只清易错这两张表上的标记与连线，复习记录一条不动。 */
    fun retire() {
        val current = _state.value
        val name = current.retirement ?: return
        _state.value = current.copy(retirement = null)
        viewModelScope.launch { tricky.deleteWord(name) }
    }

    private fun markMissed(question: QuizQuestion) {
        wrong += question
        if (alternatives.containsKey(question.wordId)) {
            _state.value = _state.value.copy(practiceQueued = true)
        }
    }

    fun next() {
        val current = _state.value
        if (!current.answered) return
        if (current.practice) {
            if (!current.isLast) showPractice(current.index + 1) else finish()
            return
        }
        if (!current.isLast) {
            _state.value = current.fresh().copy(question = questions[current.index + 1], index = current.index + 1)
            persist()
            return
        }
        startPracticeOrFinish()
    }

    /** 提前复习结果页的"再来一组"：避开刚考过的词；到期组也用它把剩余的到期词分批测完。 */
    fun again() {
        val current = _state.value
        if (current.phase != QuizPhase.DONE) return
        excluded = excluded + questions.map { it.wordId }
        startGroup(current.mode, current.group + 1)
    }

    /**
     * 到期组结果页那句"把今天测过的词再过一遍"：就地换成今日复习那一组。
     * 这些词今天已经测过一轮，认出闸门还差着次数，再过一遍正是它们今天该做的事。
     */
    fun review() {
        val current = _state.value
        if (current.phase != QuizPhase.DONE || (current.reviewCount ?: 0) <= 0) return
        startGroup(QuizMode.REVIEW, current.group + 1)
    }

    private fun startGroup(mode: QuizMode, group: Int) {
        _state.value = QuizState(
            phase = QuizPhase.LOADING,
            mode = mode,
            stage = QuizStage.COLLECTING,
            group = group,
        )
        plan(mode)
    }

    /** 出题失败后重试同一组；不能把用户永远停在"正在准备题目"。 */
    fun retry() {
        val current = _state.value
        if (current.phase != QuizPhase.ERROR) return
        startGroup(current.mode, current.group)
    }

    private fun plan(mode: QuizMode) = viewModelScope.launch {
        val session = try {
            withContext(Dispatchers.Default) {
                val now = Instant.now()
                val limit = prefs.dailyNewLimit
                val segments = prefs.quizSegments
                when (mode) {
                    QuizMode.DUE -> quiz.planDue(
                        now = now,
                        dailyNewLimit = limit,
                        segments = segments,
                        onStage = ::publishStage,
                        onMaterial = ::publishMaterial,
                    )
                    QuizMode.REVIEW -> quiz.planReview(
                        now = now,
                        dailyNewLimit = limit,
                        segments = segments,
                        onStage = ::publishStage,
                        onMaterial = ::publishMaterial,
                    )
                    QuizMode.EARLY -> quiz.planEarly(
                        now = now,
                        excludeWordIds = excluded,
                        dailyNewLimit = limit,
                        segments = segments,
                        onStage = ::publishStage,
                        onMaterial = ::publishMaterial,
                    )
                    QuizMode.TRICKY -> quiz.planTricky(
                        now = now,
                        dailyNewLimit = limit,
                        segments = segments,
                        onStage = ::publishStage,
                        onMaterial = ::publishMaterial,
                    )
                    QuizMode.NEMESIS -> quiz.planNemesis(
                        now = now,
                        dailyNewLimit = limit,
                        segments = segments,
                        onStage = ::publishStage,
                        onMaterial = ::publishMaterial,
                    )
                    // 连连看有自己的页面与状态机（MatchViewModel），这里只为穷尽，永远不会进来。
                    QuizMode.MATCH -> QuizSession(QuizMode.MATCH, emptyList())
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = _state.value.copy(phase = QuizPhase.ERROR, question = null)
            return@launch
        }
        if (session.isEmpty) {
            _state.value = _state.value.copy(phase = QuizPhase.EMPTY, question = null)
            clearSaved(mode)
            return@launch
        }
        questions = session.questions
        alternatives = session.alternatives
        practiceQuestions = emptyList()
        startedAtSec = Instant.now().epochSecond
        wrong.clear()
        _state.value = QuizState(
            phase = QuizPhase.QUESTION,
            mode = mode,
            question = questions.first(),
            total = questions.size,
            roundTotal = questions.size,
            group = _state.value.group,
            trickyIds = session.trickyIds,
        )
        persist()
    }

    private fun publishStage(stage: QuizStage) {
        _state.value = _state.value.copy(stage = stage)
    }

    private fun publishMaterial(prep: QuizMaterialPrep) {
        _state.value = _state.value.copy(
            materialReady = prep.ready,
            materialToAsk = prep.toAsk,
            materialCanAsk = prep.canAsk,
        )
    }

    private fun startPracticeOrFinish() {
        val practice = wrong.mapNotNull { alternatives[it.wordId] }
        if (practice.isEmpty()) {
            finish()
            return
        }
        practiceQuestions = practice
        _state.value = _state.value.fresh().copy(
            phase = QuizPhase.QUESTION,
            practice = true,
            question = practice.first(),
            index = 0,
            total = practice.size,
            practiceQueued = false,
        )
        persist()
    }

    private fun showPractice(index: Int) {
        _state.value = _state.value.fresh().copy(question = practiceQuestions[index], index = index)
        persist()
    }

    private fun finish() {
        val current = _state.value
        val asksReview = current.mode == QuizMode.DUE || current.mode == QuizMode.REVIEW
        _state.value = current.copy(
            phase = QuizPhase.DONE,
            question = null,
            practice = false,
            lookup = null,
            missed = wrong.map { it.word }.sortedBy { it.lowercase() },
            record = null,
            reviewCount = if (asksReview) null else 0,
        )
        clearSaved(current.mode)
        val record = QuizRunRecord(
            mode = current.mode,
            asked = current.roundTotal,
            correct = current.correctCount,
            wrong = wrong.size,
            bestStreak = current.bestStreak,
            startedAtSec = startedAtSec,
        )
        viewModelScope.launch {
            // 只有还停在同一组的结果页才改这块界面：中途已经去下一组了，就没什么可报的。
            fun stillOnResult() = _state.value.phase == QuizPhase.DONE && _state.value.mode == current.mode
            // 先数"今天测过、还没真认出来"的几个，让主按钮在第一帧就摆对；
            // 留底要把整段记录重放一遍算巅峰涨跌，慢一步，所以那一行照旧晚一拍出现。
            if ((current.mode == QuizMode.DUE || current.mode == QuizMode.REVIEW) && stillOnResult()) {
                val left = quiz.reviewCandidates(Instant.now()).size
                if (stillOnResult()) _state.value = _state.value.copy(reviewCount = left)
            }
            val saved = runs.save(record, Instant.now())
            if (stillOnResult()) _state.value = _state.value.copy(record = saved)
            val dayKey = Instant.now().atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()
            val fish = rewards.quizGroup(dayKey, current.mode.name, startedAtSec, current.bestStreak)
            if (fish > 0 && stillOnResult()) _state.value = _state.value.copy(rewardFish = fish)
            center.study(
                StudyMoment(
                    mode = current.mode.name,
                    correct = current.correctCount,
                    total = current.roundTotal,
                    bestStreak = current.bestStreak,
                    fish = fish,
                ),
            )
        }
    }

    /** 回到上次没做完的那一组：题目与进度原样复原，作答记录早已写过，不重考不重记。 */
    private fun restore(saved: QuizResume): Boolean {
        if (saved.questions.isEmpty()) return false
        questions = saved.questions
        alternatives = saved.alternatives
        practiceQuestions = if (saved.inPractice) {
            saved.wrongIds.mapNotNull { alternatives[it] }
        } else {
            emptyList()
        }
        wrong.clear()
        wrong += saved.wrongIds.mapNotNull { id -> saved.questions.firstOrNull { it.wordId == id } }
        excluded = saved.excludedIds
        startedAtSec = saved.startedAtSec
        val current = if (saved.inPractice) practiceQuestions[saved.index] else questions[saved.index]
        _state.value = QuizState(
            phase = QuizPhase.QUESTION,
            mode = saved.mode,
            question = current,
            index = saved.index,
            total = if (saved.inPractice) practiceQuestions.size else questions.size,
            chosen = saved.chosen,
            correct = saved.correct,
            correctCount = saved.correctCount,
            roundTotal = questions.size,
            group = saved.group,
            practice = saved.inPractice,
            practiceQueued = !saved.inPractice && wrong.any { alternatives.containsKey(it.wordId) },
            doubt = saved.doubt,
            trickyIds = saved.trickyIds,
            streak = saved.streak,
            bestStreak = saved.bestStreak,
        )
        return true
    }

    private fun snapshot(): QuizResume? {
        val current = _state.value
        if (current.phase != QuizPhase.QUESTION) return null
        return QuizResume(
            mode = current.mode,
            questions = questions,
            alternatives = alternatives,
            wrongIds = wrong.map { it.wordId },
            excludedIds = excluded,
            index = current.index,
            inPractice = current.practice,
            chosen = current.chosen,
            correct = current.correct,
            correctCount = current.correctCount,
            group = current.group,
            doubt = current.doubt,
            trickyIds = current.trickyIds,
            streak = current.streak,
            bestStreak = current.bestStreak,
            startedAtSec = startedAtSec,
        )
    }

    /** 按提问顺序排队写库：后一次状态一定盖住前一次，不会出现旧进度把新进度写回去。 */
    private fun persist() {
        val saved = snapshot() ?: return
        viewModelScope.launch { saveLock.withLock { resume.save(saved) } }
    }

    private fun clearSaved(mode: QuizMode) {
        viewModelScope.launch { saveLock.withLock { resume.clear(mode) } }
    }
}
