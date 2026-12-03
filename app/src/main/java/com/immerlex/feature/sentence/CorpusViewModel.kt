package com.immerlex.feature.sentence

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.app.ui.UiMessage
import com.immerlex.app.ui.toUiMessage
import com.immerlex.core.corpus.CorpusArticleSummary
import com.immerlex.core.corpus.CorpusImporter
import com.immerlex.core.corpus.CorpusRepository
import com.immerlex.core.corpus.CorpusStats
import com.immerlex.core.corpus.CorpusSyncOutcome
import com.immerlex.core.secret.GuardianKeyStore
import com.immerlex.core.settings.AppPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CorpusState(
    val stats: CorpusStats = CorpusStats(articles = 0, sentences = 0),
    val articles: List<CorpusArticleSummary> = emptyList(),
    val busy: Boolean = false,
    val guardianKeySaved: Boolean = false,
    val guardianTermsAccepted: Boolean = false,
)

/**
 * 外刊语料管理页。统计与列表都是现读，删一篇之后整份重读（句子数由库现数，不在界面里减）。
 *
 * 三条导入路都走 [CorpusImporter] 那一扇门：界面只负责把标题、正文、链接交出去。
 * Guardian 的 key 只在发请求那一刻现读加密存储，不放进状态、不进日志。
 */
class CorpusViewModel(
    private val repo: CorpusRepository,
    private val importer: CorpusImporter,
    private val guardianKeyStore: GuardianKeyStore,
    private val prefs: AppPreferences,
) : ViewModel() {

    private val _state = MutableStateFlow(
        CorpusState(
            guardianKeySaved = guardianKeyStore.key().isNotBlank(),
            guardianTermsAccepted = prefs.guardianTermsAccepted,
        ),
    )
    val state: StateFlow<CorpusState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>()
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    init {
        refresh()
    }

    fun delete(articleId: Long) {
        viewModelScope.launch {
            repo.delete(articleId)
            refresh()
        }
    }

    /** 从别处复制来的正文。文件读不读得动是界面的事，这里只管这一份文本。 */
    fun importText(title: String, body: String) {
        run { importer.importText(title, body) }
    }

    fun importUrl(url: String) {
        run { importer.importUrl(url) }
    }

    /** 对话框里现填的 key 非空就先存进加密存储——存过一次，下次直接点导入就行。 */
    fun importGuardian(typedKey: String) {
        if (typedKey.isNotBlank()) {
            guardianKeyStore.save(typedKey.trim())
            _state.value = _state.value.copy(guardianKeySaved = true)
        }
        run { importer.importGuardian(guardianKeyStore.key()) }
    }

    /** 那一句说明这台机器只问一次；确认过一次之后就不再挡着。 */
    fun acceptGuardianTerms() {
        prefs.guardianTermsAccepted = true
        _state.value = _state.value.copy(guardianTermsAccepted = true)
    }

    private fun run(block: suspend () -> CorpusSyncOutcome) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true)
        viewModelScope.launch {
            val outcome = block()
            _state.value = _state.value.copy(busy = false)
            // 断了也要重读：半途停下时前面那几篇是真的已经进来了。
            refresh()
            _messages.emit(outcome.toUiMessage())
        }
    }

    private fun refresh() {
        viewModelScope.launch {
            // 先读进本地变量再原子写回：照抄 `_state.value.copy(stats = repo.stats())` 会在挂起前
            // 把整份旧状态（含 busy = true）快照下来、挂起后原样写回，那一次 busy = false 就丢了。
            val stats = repo.stats()
            val articles = repo.summaries()
            _state.update { it.copy(stats = stats, articles = articles) }
        }
    }
}
