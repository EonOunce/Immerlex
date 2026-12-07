package com.immerlex.feature.sentence

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.core.corpus.Assembled
import com.immerlex.core.corpus.AssemblySentence
import com.immerlex.core.corpus.CorpusExplainService
import com.immerlex.core.corpus.CorpusSessionService
import com.immerlex.core.corpus.CorpusTranslateService
import com.immerlex.core.corpus.ExplainOutcome
import com.immerlex.core.corpus.LookupTrend
import com.immerlex.core.corpus.SentencePlan
import com.immerlex.core.corpus.SentenceTask
import com.immerlex.core.db.CorpusSentenceTextRow
import com.immerlex.core.material.LookupResult
import com.immerlex.core.material.WordLookup
import com.immerlex.core.material.normalizeSurface
import com.immerlex.core.reward.CelebrationCenter
import com.immerlex.core.reward.StreakRewards
import com.immerlex.core.reward.StudyMoment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SentencePhase { LOADING, EMPTY, QUESTION, ANSWERED, RESULT }

sealed interface ExplainState {
    data object Idle : ExplainState
    data object Loading : ExplainState
    data class Ready(val why: String) : ExplainState
    data object Unavailable : ExplainState
}

data class SentenceState(
    val phase: SentencePhase = SentencePhase.LOADING,
    val plan: SentencePlan = SentencePlan.NoCorpus,
    val index: Int = 0,
    val picks: List<Int> = emptyList(),
    val correct: Boolean? = null,
    val doubted: Boolean = false,
    val solved: List<Boolean> = emptyList(),
    val trends: List<LookupTrend?> = emptyList(),
    val lookedUp: Set<String> = emptySet(),
    val lookup: LookupResult? = null,
    val explain: ExplainState = ExplainState.Idle,
    /** 跨组累计的连对句数与这一组累计到账的小鱼干。 */
    val combo: Int = 0,
    val bestCombo: Int = 0,
    val lastFish: Int = 0,
    val groupFish: Int = 0,
) {
    val tasks: List<SentenceTask> get() = (plan as? SentencePlan.Ready)?.tasks.orEmpty()
    val task: SentenceTask? get() = tasks.getOrNull(index)

    /** 提交那一刻拼出来的那一句：块与块之间照原文补回标点，所以它读起来是一句话。 */
    val assembled: Assembled
        get() = task?.let { AssemblySentence.assemble(it.board, it.selection.text, picks) }
            ?: Assembled("", emptyList())

    /** 答案序列是 [0, 1, …]，所以第 k 个位置放的块 id 不是 k 就是放错了。 */
    val pickWrong: List<Boolean> get() = picks.mapIndexed { position, id -> id != position }

    val solvedTotal: Int get() = solved.count { it }
    val firstVisitCount: Int get() = tasks.count { it.selection.firstVisit }
    val improvedCount: Int get() = trends.count { it?.improved == true }
}

/**
 * 长难句练习的会话状态。一屏一句：题面是中文译文（没有译文时退回英文原句），
 * 下面按顺序点英文词块；答完记账、三句做完给结果。
 *
 * 等级与下次到期由 [CorpusSessionService.recordOutcome] 落库；这里只管屏幕状态。
 */
class SentenceViewModel(
    private val session: CorpusSessionService,
    private val explain: CorpusExplainService,
    private val lookup: WordLookup,
    private val translator: CorpusTranslateService,
    private val rewards: StreakRewards,
    private val center: CelebrationCenter,
) : ViewModel() {

    private val _state = MutableStateFlow(SentenceState())
    val state: StateFlow<SentenceState> = _state.asStateFlow()

    init {
        load()
    }

    fun again() = load()

    fun toggle(cardId: Int) {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.QUESTION) return
        if (cardId in task.board.presetIds) return
        val picks = if (cardId in current.picks) current.picks - cardId else current.picks + cardId
        _state.update { it.copy(picks = picks) }
        if (task.board.shouldSubmit(picks)) submitAnswer()
    }

    fun doubt() {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.QUESTION) return
        val solved = current.solved.toMutableList().also { it[current.index] = false }
        val trends = current.trends.toMutableList().also {
            it[current.index] = LookupTrend.after(task.prior, current.lookedUp.size)
        }
        _state.update {
            it.copy(
                phase = SentencePhase.ANSWERED,
                correct = false,
                doubted = true,
                solved = solved,
                trends = trends,
                combo = 0,
                lastFish = 0,
            )
        }
        viewModelScope.launch {
            session.recordOutcome(task.selection.sentenceId, current.lookedUp.size, false)
            rewards.sentence(answeredCorrectly = false)
        }
    }

    fun next() {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.ANSWERED) return
        viewModelScope.launch { session.updateLookups(task.selection.sentenceId, current.lookedUp.size) }
        if (current.index + 1 < current.tasks.size) {
            val nextTask = current.tasks[current.index + 1]
            _state.update {
                it.copy(
                    phase = SentencePhase.QUESTION,
                    index = it.index + 1,
                    picks = nextTask.board.presetIds,
                    correct = null,
                    doubted = false,
                    lookedUp = emptySet(),
                    lookup = null,
                    explain = ExplainState.Idle,
                )
            }
        } else {
            val done = _state.value
            _state.update { it.copy(phase = SentencePhase.RESULT, lookup = null, explain = ExplainState.Idle) }
            center.study(
                StudyMoment(
                    mode = "SENTENCE",
                    correct = done.solvedTotal,
                    total = done.tasks.size,
                    bestStreak = done.bestCombo,
                    fish = done.groupFish,
                ),
            )
        }
    }

    /** 目标词提示上点一下就能查：这里不是测验，目标词本身也可以查。 */
    fun lookupWord(word: String) {
        if (normalizeSurface(word).isEmpty()) return
        viewModelScope.launch {
            val result = lookup.lookup(word)
            _state.update { it.copy(lookedUp = it.lookedUp + normalizeSurface(word), lookup = result) }
        }
    }

    /** 答后原文里点词查：先认它所在的多词短语，认不出再查这个词本身。 */
    fun lookupAt(offset: Int) {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.ANSWERED) return
        viewModelScope.launch {
            val query = lookup.phraseAt(task.selection.text, offset) ?: return@launch
            val result = lookup.lookup(query)
            _state.update { it.copy(lookedUp = it.lookedUp + normalizeSurface(query), lookup = result) }
        }
    }

    fun closeLookup() {
        _state.update { it.copy(lookup = null) }
    }

    fun askWhy() {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.ANSWERED || current.correct != false) return
        if (current.explain == ExplainState.Loading) return
        _state.update { it.copy(explain = ExplainState.Loading) }
        viewModelScope.launch {
            val outcome = explain.ask(
                sentenceId = task.selection.sentenceId,
                original = task.selection.text,
                assembled = current.assembled.text,
                picked = current.picks,
            )
            _state.update {
                it.copy(
                    explain = when (outcome) {
                        is ExplainOutcome.Ready -> ExplainState.Ready(outcome.why)
                        ExplainOutcome.Unavailable -> ExplainState.Unavailable
                    },
                )
            }
        }
    }

    private fun submitAnswer() {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.QUESTION) return
        val correct = task.board.judge(current.picks)
        val solved = current.solved.toMutableList().also { it[current.index] = correct }
        val trends = current.trends.toMutableList().also {
            it[current.index] = LookupTrend.after(task.prior, current.lookedUp.size)
        }
        _state.update {
            it.copy(
                phase = SentencePhase.ANSWERED,
                correct = correct,
                doubted = false,
                solved = solved,
                trends = trends,
                explain = ExplainState.Idle,
            )
        }
        viewModelScope.launch {
            session.recordOutcome(task.selection.sentenceId, current.lookedUp.size, correct)
            val combo = rewards.sentence(answeredCorrectly = correct)
            _state.update {
                it.copy(
                    combo = combo.combo,
                    bestCombo = maxOf(it.bestCombo, combo.combo),
                    lastFish = combo.fish,
                    groupFish = it.groupFish + combo.fish,
                )
            }
        }
    }

    private fun load() {
        viewModelScope.launch {
            _state.value = SentenceState(phase = SentencePhase.LOADING)
            val plan = session.plan()
            val ready = when (plan) {
                is SentencePlan.Ready -> plan
                else -> {
                    _state.value = SentenceState(phase = SentencePhase.EMPTY, plan = plan)
                    return@launch
                }
            }
            // 中文题面：现成的译文直接用；缺的这几句一批问一次模型，问不到就退回英文原句。
            val missing = ready.tasks
                .filter { it.zh == null }
                .map { CorpusSentenceTextRow(it.selection.sentenceId, it.selection.text) }
            val fresh = if (missing.isEmpty()) {
                emptyMap()
            } else {
                translator.translateSentences(missing)
            }
            val tasks = ready.tasks.map { task ->
                task.copy(zh = task.zh ?: fresh[task.selection.sentenceId])
            }
            val finalPlan = ready.copy(tasks = tasks)
            _state.value = SentenceState(
                phase = SentencePhase.QUESTION,
                plan = finalPlan,
                picks = tasks.firstOrNull()?.board?.presetIds.orEmpty(),
                solved = List(tasks.size) { false },
                trends = List(tasks.size) { null },
            )
        }
    }
}