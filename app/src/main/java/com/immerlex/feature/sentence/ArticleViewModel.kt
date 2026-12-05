package com.immerlex.feature.sentence

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.app.R
import com.immerlex.app.ui.UiMessage
import com.immerlex.core.corpus.CorpusArticleRead
import com.immerlex.core.corpus.CorpusLine
import com.immerlex.core.corpus.CorpusRepository
import com.immerlex.core.corpus.CorpusTranslateService
import com.immerlex.core.corpus.TranslateOutcome
import java.time.Instant
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ArticlePhase { LOADING, MISSING, READY }

data class ArticleState(
    val phase: ArticlePhase = ArticlePhase.LOADING,
    val article: CorpusArticleRead? = null,
    val revealed: Set<Long> = emptySet(),
    val translating: Boolean = false,
) {
    val lines: List<CorpusLine> get() = article?.paragraphs.orEmpty().flatMap { it.lines }
    val sentenceCount: Int get() = article?.sentenceCount ?: 0
    val translated: Int get() = article?.translated ?: 0
    val allTranslated: Boolean get() = sentenceCount > 0 && translated >= sentenceCount
}

/**
 * 外刊原文页。正文不单独存库，段落是句子按 `paragraph` 重拼出来的。
 *
 * 滚到哪一段就把那一段落一次"读过"（只写第一次，也不碰同步指纹里那一列）——长难句只练读过的，
 * 所以这一页读没读，决定的是练习页有没有句子可给。
 */
class ArticleViewModel(
    private val repo: CorpusRepository,
    private val translate: CorpusTranslateService,
) : ViewModel() {

    private var articleId: Long = 0L

    private val _state = MutableStateFlow(ArticleState())
    val state: StateFlow<ArticleState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>()
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    fun open(id: Long) {
        if (articleId == id && _state.value.phase != ArticlePhase.LOADING) return
        articleId = id
        _state.value = ArticleState(phase = ArticlePhase.LOADING)
        viewModelScope.launch {
            val read = repo.read(id)
            _state.value = if (read == null) ArticleState(phase = ArticlePhase.MISSING)
            else ArticleState(phase = ArticlePhase.READY, article = read)
        }
    }

    fun seenParagraph(index: Int) {
        val article = _state.value.article ?: return
        val paragraph = article.paragraphs.firstOrNull { it.index == index } ?: return
        if (paragraph.lines.all { it.read }) return
        _state.update { it.copy(article = it.article?.withRead(index)) }
        val id = articleId
        viewModelScope.launch { repo.markParagraphRead(id, index, Instant.now()) }
    }

    /** 长按一句：掀开或收起它的译文。整篇还没译时先说清去哪一步，不弹一张空卡。 */
    fun toggle(sentenceId: Long) {
        val line = _state.value.lines.firstOrNull { it.sentenceId == sentenceId } ?: return
        if (line.zh == null) {
            viewModelScope.launch { _messages.emit(UiMessage(R.string.article_need_translate)) }
            return
        }
        _state.update {
            it.copy(revealed = if (sentenceId in it.revealed) it.revealed - sentenceId else it.revealed + sentenceId)
        }
    }

    fun translateAll() {
        if (_state.value.translating) return
        _state.update { it.copy(translating = true) }
        val id = articleId
        viewModelScope.launch {
            // 每译完一批重读这一篇：整篇要几十秒，句子一句句冒出来比最后一起跳出来更像在做事。
            val outcome = translate.translateAll(id, onProgress = { _, _ -> reload() })
            reload()
            _state.update { it.copy(translating = false) }
            _messages.emit(
                when (outcome) {
                    is TranslateOutcome.Done ->
                        if (outcome.remaining == 0) UiMessage(R.string.article_translated)
                        else UiMessage(
                            R.string.article_translated_part,
                            listOf(outcome.translated, outcome.remaining),
                        )

                    TranslateOutcome.Unavailable -> UiMessage(R.string.article_translate_failed)
                },
            )
        }
    }

    private suspend fun reload() {
        val read = repo.read(articleId) ?: return
        _state.update { it.copy(article = read) }
    }
}

private fun CorpusArticleRead.withRead(paragraph: Int): CorpusArticleRead = copy(
    paragraphs = paragraphs.map { p ->
        if (p.index == paragraph) {
            p.copy(lines = p.lines.map { if (it.read) it else it.copy(read = true) })
        } else {
            p
        }
    },
)
