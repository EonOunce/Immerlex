package com.immerlex.feature.sentence

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.core.corpus.Assembled
import com.immerlex.core.corpus.AssemblySentence
import com.immerlex.core.corpus.CorpusExplainService
import com.immerlex.core.corpus.CorpusSessionService
import com.immerlex.core.corpus.ExplainOutcome
import com.immerlex.core.corpus.LookupTrend
import com.immerlex.core.corpus.PracticeMode
import com.immerlex.core.corpus.SelfWriteDiff
import com.immerlex.core.corpus.SentencePlan
import com.immerlex.core.corpus.SentenceTask
import com.immerlex.core.corpus.WordDiff
import com.immerlex.core.material.LookupResult
import com.immerlex.core.material.WordLookup
import com.immerlex.core.material.normalizeSurface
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
    val typed: String = "",
    val diff: WordDiff? = null,
    val correct: Boolean? = null,
    val doubted: Boolean = false,
    val solved: List<Boolean> = emptyList(),
    val trends: List<LookupTrend?> = emptyList(),
    val lookedUp: Set<String> = emptySet(),
    val lookup: LookupResult? = null,
    val explain: ExplainState = ExplainState.Idle,
) {
    val tasks: List<SentenceTask> get() = (plan as? SentencePlan.Ready)?.tasks.orEmpty()
    val task: SentenceTask? get() = tasks.getOrNull(index)
    val selfWrite: Boolean get() = task?.selection?.mode == PracticeMode.SELF_WRITE

    /** 提交那一刻拼出来的那一句：块与块之间照原文补回标点，所以它读起来是一句话。 */
    val assembled: Assembled
        get() = task?.let { AssemblySentence.assemble(it.board, it.selection.text, picks) }
            ?: Assembled("", emptyList())

    /** 答案序列是 [0, 1, …]，所以第 k 个位置放的块 id 不是 k 就是放错了。 */
    val pickWrong: List<Boolean> get() = picks.mapIndexed { position, id -> id != position }

    val assemblyTotal: Int get() = tasks.count { it.selection.mode == PracticeMode.ASSEMBLY }
    val solvedTotal: Int
        get() = tasks.indices.count { it < solved.size && solved[it] && tasks[it].selection.mode == PracticeMode.ASSEMBLY }
    val firstVisitCount: Int get() = tasks.count { it.selection.firstVisit }
    val improvedCount: Int get() = trends.count { it?.improved == true }
}

/**
 * 长难句练习的会话状态（路线文档 §7）。选句与记账都在 [CorpusSessionService] 里，
 * 这里只按屏幕阶段推进：一屏一句，答完记账，三句做完给结果。
 *
 * 自写模式不判对错、不计拼对、不给词块，只做逐词对照；两种模式都只写 `corpus_practice`。
 */
class SentenceViewModel(
    private val session: CorpusSessionService,
    private val explain: CorpusExplainService,
    private val lookup: WordLookup,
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
        if (current.phase != SentencePhase.QUESTION || task.selection.mode != PracticeMode.ASSEMBLY) return
        val picks = if (cardId in current.picks) current.picks - cardId else current.picks + cardId
        _state.update { it.copy(picks = picks) }
        if (task.board.shouldSubmit(picks)) submitAnswer()
    }

    fun doubt() {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.QUESTION || task.selection.mode != PracticeMode.ASSEMBLY) return
        val solved = current.solved.toMutableList().also { it[current.index] = false }
        val trends = current.trends.toMutableList().also {
            it[current.index] = LookupTrend.after(task.prior, current.lookedUp.size)
        }
        _state.update {
            it.copy(phase = SentencePhase.ANSWERED, correct = false, doubted = true, solved = solved, trends = trends)
        }
        viewModelScope.launch { session.recordVisit(task.selection.sentenceId, current.lookedUp.size, false) }
    }

    fun setTyped(text: String) {
        _state.update { it.copy(typed = text) }
    }

    fun submitSelfWrite() {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.QUESTION || task.selection.mode != PracticeMode.SELF_WRITE) return
        val trends = current.trends.toMutableList().also {
            it[current.index] = LookupTrend.after(task.prior, current.lookedUp.size)
        }
        _state.update {
            it.copy(
                phase = SentencePhase.ANSWERED,
                diff = SelfWriteDiff.compare(task.selection.text, current.typed),
                correct = null,
                doubted = false,
                trends = trends,
            )
        }
        viewModelScope.launch { session.recordVisit(task.selection.sentenceId, current.lookedUp.size, null) }
    }

    fun next() {
        val current = _state.value
        val task = current.task ?: return
        if (current.phase != SentencePhase.ANSWERED) return
        viewModelScope.launch { session.updateLookups(task.selection.sentenceId, current.lookedUp.size) }
        if (current.index + 1 < current.tasks.size) {
            _state.update {
                it.copy(
                    phase = SentencePhase.QUESTION,
                    index = it.index + 1,
                    picks = emptyList(),
                    typed = "",
                    diff = null,
                    correct = null,
                    doubted = false,
                    lookedUp = emptySet(),
                    lookup = null,
                    explain = ExplainState.Idle,
                )
            }
        } else {
            _state.update { it.copy(phase = SentencePhase.RESULT, lookup = null, explain = ExplainState.Idle) }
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
        if (task.selection.mode != PracticeMode.ASSEMBLY) return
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
        viewModelScope.launch { session.recordVisit(task.selection.sentenceId, current.lookedUp.size, correct) }
    }

    private fun load() {
        viewModelScope.launch {
            _state.value = SentenceState(phase = SentencePhase.LOADING)
            val plan = session.plan()
            _state.value = when (plan) {
                is SentencePlan.Ready -> SentenceState(
                    phase = SentencePhase.QUESTION,
                    plan = plan,
                    solved = List(plan.tasks.size) { false },
                    trends = List(plan.tasks.size) { null },
                )
                else -> SentenceState(phase = SentencePhase.EMPTY, plan = plan)
            }
        }
    }
}
