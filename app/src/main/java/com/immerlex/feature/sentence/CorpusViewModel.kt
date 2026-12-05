package com.immerlex.feature.sentence

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.app.R
import com.immerlex.app.ui.UiMessage
import com.immerlex.app.ui.toUiMessage
import com.immerlex.core.corpus.CorpusArticleSummary
import com.immerlex.core.corpus.CorpusImporter
import com.immerlex.core.corpus.CorpusRepository
import com.immerlex.core.corpus.CorpusStats
import com.immerlex.core.corpus.CorpusSyncOutcome
import com.immerlex.core.corpus.GuardianBrowse
import com.immerlex.core.corpus.GuardianSection
import com.immerlex.core.corpus.GuardianStory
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

/** Guardian 那一栏的两步：先填 key 选一栏，取回来了才挑篇目。 */
enum class GuardianPhase { KEY, LISTED }

data class CorpusState(
    val stats: CorpusStats = CorpusStats(articles = 0, sentences = 0),
    val articles: List<CorpusArticleSummary> = emptyList(),
    val busy: Boolean = false,
    val guardianKeySaved: Boolean = false,
    val guardianTermsAccepted: Boolean = false,
    val guardianPhase: GuardianPhase = GuardianPhase.KEY,
    val guardianSection: GuardianSection = GuardianSection.WORLD,
    val guardianStories: List<GuardianStory> = emptyList(),
    val guardianPicked: Set<String> = emptySet(),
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

    /**
     * 取一栏的篇目：只发一次请求，拿到的是标题与正文，一篇都还没写进库。
     *
     * 对话框里现填的 key 非空就先存进加密存储——存过一次，下次直接选一栏就行。
     * 换一栏得由用户再点一次：开发者档一秒一次，界面不自己刷新。
     */
    fun browseGuardian(typedKey: String, section: GuardianSection) {
        if (_state.value.busy) return
        if (typedKey.isNotBlank()) {
            guardianKeyStore.save(typedKey.trim())
            _state.update { it.copy(guardianKeySaved = true) }
        }
        if (!_state.value.guardianTermsAccepted) {
            prefs.guardianTermsAccepted = true
            _state.update { it.copy(guardianTermsAccepted = true) }
        }
        _state.update { it.copy(busy = true, guardianSection = section) }
        viewModelScope.launch {
            when (val browse = importer.browseGuardian(guardianKeyStore.key(), section)) {
                is GuardianBrowse.Listed -> {
                    _state.update {
                        it.copy(
                            busy = false,
                            guardianPhase = GuardianPhase.LISTED,
                            guardianStories = browse.stories,
                            guardianPicked = emptySet(),
                        )
                    }
                    if (browse.stories.isEmpty()) _messages.emit(UiMessage(R.string.corpus_guardian_none))
                }

                is GuardianBrowse.Failed -> {
                    _state.update { it.copy(busy = false) }
                    _messages.emit(browse.toUiMessage())
                }
            }
        }
    }

    fun toggleGuardian(storyId: String) {
        _state.update {
            it.copy(
                guardianPicked = if (storyId in it.guardianPicked) it.guardianPicked - storyId
                else it.guardianPicked + storyId,
            )
        }
    }

    /** 挑中的那几篇进库——用的就是刚才那一页的正文，不再发第二次请求，取回的那一页也一并丢掉。 */
    fun importGuardianPicked() {
        val picked = _state.value.guardianStories.filter { it.id in _state.value.guardianPicked }
        closeGuardian()
        if (picked.isNotEmpty()) run { importer.importGuardianStories(picked) }
    }

    /** 关上对话框就回到填 key 那一屏：这一页的正文只在内存里留过一次，不留到下次。 */
    fun closeGuardian() {
        _state.update {
            it.copy(guardianPhase = GuardianPhase.KEY, guardianStories = emptyList(), guardianPicked = emptySet())
        }
    }

    /** 填 key 那一屏点栏位只是选它，不发请求——没填 key 时点错一栏不该打出一次网络调用。 */
    fun selectGuardian(section: GuardianSection) {
        _state.update { it.copy(guardianSection = section) }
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

    /** 回到这一页就整份重读：在原文页读过的段落会让"能练几句"当场变。 */
    fun refresh() {
        viewModelScope.launch {
            // 先读进本地变量再原子写回：照抄 `_state.value.copy(stats = repo.stats())` 会在挂起前
            // 把整份旧状态（含 busy = true）快照下来、挂起后原样写回，那一次 busy = false 就丢了。
            val stats = repo.stats()
            val articles = repo.summaries()
            _state.update { it.copy(stats = stats, articles = articles) }
        }
    }
}
