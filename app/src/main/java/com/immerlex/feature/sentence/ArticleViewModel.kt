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
import com.immerlex.core.db.WordDao
import com.immerlex.core.dict.EcdictDictionary
import com.immerlex.core.material.LookupResult
import com.immerlex.core.material.WordLookup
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
    val lookup: LookupResult? = null,
    /** 行内浅释：词面（小写）→ 最常用义；只收大纲之外、也不常用的词。 */
    val glosses: Map<String, String> = emptyMap(),
) {
    val lines: List<CorpusLine> get() = article?.paragraphs.orEmpty().flatMap { it.lines }
    val sentenceCount: Int get() = article?.sentenceCount ?: 0
    val translated: Int get() = article?.translated ?: 0
    val allTranslated: Boolean get() = sentenceCount > 0 && translated >= sentenceCount
    /** 整篇每一句都动过手（点词查过 / 看过译文 / 点过「读完了」）。滑过屏幕不算。 */
    val finished: Boolean get() = lines.isNotEmpty() && lines.all { it.engaged }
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
    private val lookup: WordLookup,
    private val dictionary: EcdictDictionary,
    private val wordDao: WordDao,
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
            if (read == null) {
                _state.value = ArticleState(phase = ArticlePhase.MISSING)
                return@launch
            }
            _state.value = ArticleState(phase = ArticlePhase.READY, article = read)
            val glosses = glossesOf(read)
            if (articleId == id) _state.update { it.copy(glosses = glosses) }
        }
    }

    /** 行内浅释：不在词库、也不在大纲 / 常用表里的词才给；每个词只问一次词典。 */
    private suspend fun glossesOf(article: CorpusArticleRead): Map<String, String> {
        val text = article.paragraphs.joinToString("\n") { p -> p.lines.joinToString("\n") { it.text } }
        val tokens = TOKEN.findAll(text).map { it.value.lowercase() }.distinct().toList()
        if (tokens.isEmpty()) return emptyMap()
        val bank = wordDao.allWords().map { it.word.lowercase() }.toSet()
        val out = HashMap<String, String>()
        for (token in tokens) {
            if (token.length < 3 || token in bank) continue
            // 词条本身在词典里就只认它自己：later 存在的词条是常用词，不能拿 "lat"（拉特，货币）来顶。
            val sense = if (dictionary.knows(token)) {
                dictionary.glossSense(token)
            } else {
                lookup.candidatesOf(token).drop(1)
                    .firstOrNull { dictionary.knows(it) }
                    ?.let { dictionary.glossSense(it) }
            } ?: continue
            out[token] = sense
        }
        return out
    }

    /** 「读完了」：整篇一次记成读过（没读过的句子才进当天的阅读量），练习池立刻能选到。 */
    fun finishReading() {
        val id = articleId
        viewModelScope.launch {
            repo.markArticleRead(id, Instant.now())
            reload()
            _messages.emit(UiMessage(R.string.article_finished))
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
        val opening = sentenceId !in _state.value.revealed
        _state.update {
            it.copy(revealed = if (opening) it.revealed + sentenceId else it.revealed - sentenceId)
        }
        // 掀开译文才算真的读过这一句；收起不算。
        if (opening) markEngaged(sentenceId)
    }

    /** 点中一句里的某个字符：认识的短语就整条查，认不出就查那个词。查到了才算读过这一句。 */
    fun lookupAt(sentenceId: Long, text: String, offset: Int) {
        val id = articleId
        viewModelScope.launch {
            val query = lookup.phraseAt(text, offset) ?: return@launch
            markEngaged(sentenceId)
            val result = lookup.lookup(query)
            if (articleId == id) _state.update { it.copy(lookup = result) }
        }
    }

    /** 「读过」= 点词查过或长按看过译文；标记立刻画出来，库里的写入跟着走。 */
    private fun markEngaged(sentenceId: Long) {
        val line = _state.value.lines.firstOrNull { it.sentenceId == sentenceId } ?: return
        if (line.engaged) return
        _state.update { it.copy(article = it.article?.withEngaged(sentenceId)) }
        val id = articleId
        viewModelScope.launch { repo.markEngaged(id, sentenceId, Instant.now()) }
    }

    fun closeLookup() {
        _state.update { it.copy(lookup = null) }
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

private fun CorpusArticleRead.withEngaged(sentenceId: Long): CorpusArticleRead = copy(
    paragraphs = paragraphs.map { p ->
        p.copy(lines = p.lines.map { if (it.sentenceId == sentenceId) it.copy(engaged = true) else it })
    },
)

private val TOKEN = Regex("[A-Za-z][A-Za-z'-]*")

private fun CorpusArticleRead.withRead(paragraph: Int): CorpusArticleRead = copy(
    paragraphs = paragraphs.map { p ->
        if (p.index == paragraph) {
            p.copy(lines = p.lines.map { if (it.read) it else it.copy(read = true) })
        } else {
            p
        }
    },
)
