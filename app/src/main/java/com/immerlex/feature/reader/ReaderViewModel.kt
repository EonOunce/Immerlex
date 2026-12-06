package com.immerlex.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.app.R
import com.immerlex.app.ui.UiMessage
import com.immerlex.app.ui.toUiMessage
import com.immerlex.core.ai.AiConfig
import com.immerlex.core.ai.ChapterGenerator
import com.immerlex.core.ai.ChapterParser
import com.immerlex.core.ai.GenerateOutcome
import com.immerlex.core.ai.Segment
import com.immerlex.core.ai.ShortPlan
import com.immerlex.core.corpus.CorpusRepository
import com.immerlex.core.db.ChapterDao
import com.immerlex.core.db.ImportBookDao
import com.immerlex.core.db.ChapterEntity
import com.immerlex.core.db.KIND_SERIAL
import com.immerlex.core.db.ReadingPositionDao
import com.immerlex.core.db.ReviewLogDao
import com.immerlex.core.db.WordDao
import com.immerlex.core.ebook.EbookFailure
import com.immerlex.core.embed.BookImporter
import com.immerlex.core.embed.ChineseEmbedder
import com.immerlex.core.fsrs.Rating
import com.immerlex.core.material.WordLookup
import com.immerlex.core.material.normalizeSurface
import com.immerlex.core.notify.GenerationNotifier
import com.immerlex.core.reader.ChapterResolver
import com.immerlex.core.reader.ReaderWord
import com.immerlex.core.schedule.DayBoundary
import com.immerlex.core.schedule.ScheduleService
import com.immerlex.core.schedule.WordAccess
import com.immerlex.core.settings.AppPreferences
import com.immerlex.core.tricky.TrickyCard
import com.immerlex.core.tricky.TrickyRepository
import com.immerlex.core.tricky.TrickyWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReaderViewModel(
    private val chapterDao: ChapterDao,
    private val wordDao: WordDao,
    private val logDao: ReviewLogDao,
    private val positionDao: ReadingPositionDao,
    private val schedule: ScheduleService,
    private val trickyRepository: TrickyRepository,
    private val prefs: AppPreferences,
    private val generator: ChapterGenerator,
    private val aiConfig: () -> AiConfig,
    private val notifier: GenerationNotifier,
    private val lookup: WordLookup,
    private val corpus: CorpusRepository,
    private val embedder: ChineseEmbedder,
    private val bookDao: ImportBookDao,
    private val bookImporter: BookImporter,
    boundary: DayBoundary,
) : ViewModel() {

    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>()
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val bookmarks = ShelfBookmarks(chapterDao, positionDao, prefs)

    private val grading = ReaderGrading(
        scope = viewModelScope,
        state = _state,
        messages = _messages,
        wordDao = wordDao,
        logDao = logDao,
        schedule = schedule,
        boundary = boundary,
    )

    init {
        viewModelScope.launch { load() }
    }

    fun reload() = viewModelScope.launch { load() }

    /** 上书桌那一刻重读三份列表：刚导入、刚生成、刚删掉的东西不必等换章才出现。 */
    fun refreshDesk() = viewModelScope.launch {
        _state.value = _state.value.copy(
            books = bookmarks.books(prefs.genre),
            shorts = chapterDao.shortStories(),
            imports = chapterDao.importedStories(),
            importBooks = bookDao.cards(),
            articles = corpus.summaries(),
        )
    }

    fun generate() = writing {
        notifier.runTracked { generator.generate(prefs.genre, prefs.density, prefs.dailyNewLimit) }
    }

    /** 短篇：单篇自足，不读也不写故事档案；成功就停在写好的这一篇上。 */
    fun generateShort(plan: ShortPlan, onRead: (() -> Unit)? = null) =
        writing(after = {
            load(it.chapter.id)
            onRead?.invoke()
        }) {
            notifier.runTracked { generator.generateShort(plan, dailyNewLimit = prefs.dailyNewLimit) }
        }

    /**
     * 导入一篇中文：嵌词走 [ChineseEmbedder]——AI 按千字一批挑插入点，没配 key 或某批失败就本地均分，
     * 原文一个字都不改。写完就停在导进来的这一篇上，[onRead] 负责把用户送到阅读页。
     */
    fun importChinese(title: String, text: String, onRead: () -> Unit = {}) = viewModelScope.launch {
        if (_state.value.importing) return@launch
        _state.value = _state.value.copy(importing = true)
        try {
            when (val outcome = withContext(Dispatchers.IO) { embedder.import(title, text) }) {
                is ChineseEmbedder.EmbedOutcome.Saved -> {
                    _messages.emit(UiMessage(R.string.desk_import_done, listOf(outcome.placed)))
                    load(outcome.chapter.id)
                    onRead()
                }

                ChineseEmbedder.EmbedOutcome.Empty -> _messages.emit(UiMessage(R.string.desk_import_empty))
                ChineseEmbedder.EmbedOutcome.TooShort -> _messages.emit(UiMessage(R.string.desk_import_short))
                ChineseEmbedder.EmbedOutcome.TooLong -> _messages.emit(UiMessage(R.string.desk_import_long))
                ChineseEmbedder.EmbedOutcome.NoWords -> _messages.emit(UiMessage(R.string.desk_import_nowords))
                is ChineseEmbedder.EmbedOutcome.Failed -> _messages.emit(UiMessage(R.string.desk_import_fail))
            }
        } finally {
            _state.value = _state.value.copy(importing = false)
        }
    }

    /** 整本书导入：解析出来只切节落库，读的时候再嵌词；成功后停在第一节。 */
    fun importBook(fileName: String, bytes: ByteArray, onRead: () -> Unit = {}) = viewModelScope.launch {
        if (_state.value.importing) return@launch
        _state.value = _state.value.copy(importing = true)
        try {
            when (val outcome = withContext(Dispatchers.IO) { bookImporter.import(fileName, bytes) }) {
                is BookImporter.Outcome.Saved -> {
                    _messages.emit(
                        UiMessage(R.string.desk_book_done, listOf(outcome.title, outcome.sections)),
                    )
                    load(outcome.firstSectionId)
                    onRead()
                }

                is BookImporter.Outcome.Failed -> _messages.emit(outcome.failure.toMessage())
            }
        } finally {
            _state.value = _state.value.copy(importing = false)
        }
    }

    /** 点开书桌上的一本书：回到上次读到的那一节，没读过就落在第一节。 */
    fun openBookCard(bookId: Long, onOpened: () -> Unit = {}) = viewModelScope.launch {
        val book = bookDao.byId(bookId)
        val remembered = book?.lastSectionId?.takeIf { it != 0L }?.let { chapterDao.byId(it) }
        render(remembered ?: chapterDao.firstOfBook(bookId) ?: bookmarks.remembered())
        onOpened()
    }

    /** 删掉一本导入的书：节与书各删一行，学习记录一条不动。 */
    fun deleteBooks(ids: List<Long>) = viewModelScope.launch {
        if (ids.isEmpty()) return@launch
        val currentBook = _state.value.importBookId
        ids.forEach { bookId ->
            chapterDao.deleteByBook(bookId)
            bookDao.deleteById(bookId)
        }
        val next = if (currentBook in ids) {
            chapterDao.shortStories().firstOrNull()?.id
                ?: chapterDao.importedStories().firstOrNull()?.id
                ?: bookDao.cards().firstOrNull()?.lastSectionId?.takeIf { it != 0L }
        } else {
            _state.value.chapterId
        }
        load(next)
        _messages.emit(UiMessage(R.string.reader_shorts_deleted, listOf(ids.size)))
    }

    /** 给这一节嵌上"今天的词"：同一份词集已经嵌过就直接说，不再花一次请求。 */
    fun embedToday() = viewModelScope.launch {
        val id = _state.value.chapterId
        if (id == 0L || _state.value.importing) return@launch
        _state.value = _state.value.copy(importing = true)
        try {
            when (val outcome = withContext(Dispatchers.IO) { embedder.embedSection(id) }) {
                is ChineseEmbedder.SectionOutcome.Saved -> {
                    _messages.emit(UiMessage(R.string.desk_embed_ok, listOf(outcome.placed)))
                    load(id)
                }

                ChineseEmbedder.SectionOutcome.AlreadyToday ->
                    _messages.emit(UiMessage(R.string.desk_embed_already))

                ChineseEmbedder.SectionOutcome.NoWords ->
                    _messages.emit(UiMessage(R.string.desk_import_nowords))

                ChineseEmbedder.SectionOutcome.Empty ->
                    _messages.emit(UiMessage(R.string.desk_import_empty))

                is ChineseEmbedder.SectionOutcome.Failed ->
                    _messages.emit(UiMessage(R.string.desk_import_fail))
            }
        } finally {
            _state.value = _state.value.copy(importing = false)
        }
    }

    /** 重写本章：换一批同词的正文，编号与词的复习状态都不动。 */
    fun rewrite() {
        val chapterId = _state.value.chapterId
        if (chapterId == 0L) return
        writing(
            after = { load(chapterId) },
            note = { UiMessage(R.string.reader_rewritten, listOf(it.chapter.number, it.chapter.title)) },
        ) {
            notifier.runTracked { generator.rewrite(chapterId, prefs.density) }
        }
    }

    /** 生成、短篇、重写共用一套闸门：正在写就先退，没配 key 就提示，进度挂 generating。 */
    private fun writing(
        after: suspend (GenerateOutcome.Saved) -> Unit = { load() },
        note: (GenerateOutcome.Saved) -> UiMessage = { it.toUiMessage() },
        action: suspend () -> GenerateOutcome,
    ) = viewModelScope.launch {
        if (_state.value.generating) return@launch
        if (!aiConfig().isUsable) {
            _messages.emit(UiMessage(R.string.settings_need_config))
            return@launch
        }
        _state.value = _state.value.copy(generating = true)
        try {
            val outcome = action()
            if (outcome is GenerateOutcome.Saved) {
                _messages.emit(note(outcome))
                after(outcome)
            } else {
                _messages.emit(outcome.toUiMessage())
            }
        } finally {
            _state.value = _state.value.copy(generating = false)
        }
    }

    /** 删掉正文不等于删掉学习进度：这里只动 chapters 与阅读位置，一个词都不碰。 */
    fun deleteChapter(id: Long) = viewModelScope.launch {
        val before = _state.value
        val number = before.chapters.find { it.id == id }?.number ?: chapterDao.byId(id)?.number ?: 0
        chapterDao.deleteById(id)
        load(before.chapterId.takeIf { it != id })
        _messages.emit(UiMessage(R.string.reader_chapter_deleted, listOf(number)))
    }

    /** 书桌上批量删单篇（短篇与导入的中文小说）：连载章节仍要走本章目录逐章删。 */
    fun deleteShorts(ids: List<Long>) = viewModelScope.launch {
        if (ids.isEmpty()) return@launch
        val current = _state.value.chapterId
        ids.forEach {
            chapterDao.deleteById(it)
            positionDao.clearShortByChapter(it)
        }
        val next = if (current in ids) {
            chapterDao.shortStories().firstOrNull()?.id ?: chapterDao.importedStories().firstOrNull()?.id
        } else {
            current
        }
        load(next)
        _messages.emit(UiMessage(R.string.reader_shorts_deleted, listOf(ids.size)))
    }

    fun openChapter(id: Long) = viewModelScope.launch { load(id) }

    /**
     * 从书桌点开一本连载：优先回到这本书上次读到的那一章，没有就读它的最后一章。
     * [onOpened] 在阅读位置写好之后才调——先换页再落库，书桌点另一本书会被旧的落点拉回去。
     */
    fun openBook(genre: String, onOpened: () -> Unit = {}) = viewModelScope.launch {
        val name = genre.trim().take(MAX_BOOK_NAME)
        if (name.isEmpty()) return@launch
        prefs.genre = name
        render(bookmarks.lastChapterOf(name))
        onOpened()
    }

    fun openPiece(id: Long, onOpened: () -> Unit = {}) = viewModelScope.launch {
        load(id)
        onOpened()
    }

    fun setMode(mode: ReaderMode) {
        _state.value = _state.value.copy(mode = mode)
    }

    /** [index] 是点中的词在正文里第几个出现；键盘上下键从这里接着走，别的入口传 null 不动光标。 */
    fun select(word: ReaderWord, index: Int? = null) = viewModelScope.launch { selectNow(word, index) }

    private suspend fun selectNow(word: ReaderWord, index: Int? = null) {
        val entity = word.wordId?.let { wordDao.findById(it) }
        val access = entity?.let {
            schedule.accessFor(it, answersHidden = _state.value.mode == ReaderMode.REVIEW)
        } ?: WordAccess.ViewOnly
        val previews = entity?.takeIf { access != WordAccess.ViewOnly }
            ?.let { word -> Rating.entries.map { it to schedule.preview(word, it) } }
            .orEmpty()
        _state.value = _state.value.copy(
            selected = word,
            cursor = index ?: _state.value.cursor,
            access = access,
            previews = previews,
            phrase = null,
            tricky = null,
            graded = false,
        )
        val key = word.lookup.trim().lowercase()
        val card = trickyRepository.card(key)
        if (_state.value.selected?.lookup?.trim()?.lowercase() == key) {
            _state.value = _state.value.copy(tricky = card)
        }
        // 短语识别要整句：index 为空（从易混卡跳过来的词）就没有原位上下文，认不出也好。
        val hint = index?.let { at -> phraseHintAt(at, word) }
        if (hint != null && _state.value.selected?.lookup?.trim()?.lowercase() == key) {
            _state.value = _state.value.copy(phrase = hint)
        }
    }

    /** 点中的词如果落在某条已知短语里（take measures 这类），把那一条连同它的中文捞出来。 */
    private suspend fun phraseHintAt(index: Int, word: ReaderWord): PhraseHint? {
        val (text, offset) = _state.value.phraseWindow(index) ?: return null
        val query = lookup.phraseAt(text, offset) ?: return null
        // 就是一个词、没有短语：词卡上已经写着它自己的释义，再挂一行是重复。
        if (normalizeSurface(query) == normalizeSurface(word.lookup)) return null
        val result = lookup.lookup(query)
        val meaning = result.translation.ifBlank { result.definition }
        return if (meaning.isBlank()) null else PhraseHint(result.query, meaning)
    }

    fun toggleTricky() {
        val word = _state.value.selected ?: return
        viewModelScope.launch {
            applyTricky(word.lookup, trickyRepository.toggle(word.lookup, word.zh, word.ipa))
        }
    }

    fun linkTricky(other: TrickyWord) {
        val word = _state.value.selected ?: return
        viewModelScope.launch {
            applyTricky(word.lookup, trickyRepository.link(baseOf(word), other))
        }
    }

    fun unlinkTricky(other: TrickyWord) {
        val word = _state.value.selected ?: return
        viewModelScope.launch {
            applyTricky(word.lookup, trickyRepository.unlink(word.lookup, other.word))
        }
    }

    fun addTrickyManual(typed: String) {
        val word = _state.value.selected ?: return
        viewModelScope.launch {
            val result = trickyRepository.addManual(baseOf(word), typed)
            applyTricky(word.lookup, result.card)
            if (!result.added) _messages.emit(UiMessage(R.string.tricky_duplicate))
        }
    }

    /** 点开一个易混词：它可能不在本章正文里，但词卡照样能开。 */
    fun openTricky(other: TrickyWord) = viewModelScope.launch {
        val detail = trickyRepository.detail(other.word)
        selectNow(
            ReaderWord(
                lookup = detail.word,
                zh = detail.gloss,
                ipa = detail.ipa,
                def = detail.definition,
                example = "",
                wordId = detail.wordId,
            ),
        )
    }

    private fun applyTricky(raw: String, card: TrickyCard) {
        val selected = _state.value.selected ?: return
        if (selected.lookup.trim().lowercase() != raw.trim().lowercase()) return
        _state.value = _state.value.copy(tricky = card)
    }

    private fun baseOf(word: ReaderWord) =
        TrickyWord(word.lookup.trim().lowercase(), word.zh, word.ipa)

    fun grade(rating: Rating) {
        val selected = _state.value.selected ?: return
        grading.grade(selected, _state.value.access, rating)
    }

    /** 方向键上下：先收起词卡，再挪到相邻的词；还没选过时上下都落在第一个词。 */
    fun stepWord(delta: Int) {
        val words = _state.value.words
        val next = nextCursor(_state.value.cursor, delta, words.size) ?: return
        _state.value = _state.value.cardClosed().copy(cursor = next)
    }

    /** 空格：卡片开着就收起，否则打开光标处那个词的卡片；还没选过就从第一个词开始。 */
    fun toggleCard() {
        val state = _state.value
        if (state.selected != null) {
            closeCard()
            return
        }
        val index = state.cursor ?: 0
        state.words.getOrNull(index)?.let { select(it, index) }
    }

    /**
     * 键盘 1–4 只对开着的词卡生效，按 [WordAccess] 分档：学习/复习四档照常记；
     * 提前复习只有 4（忘了）记一条，1–3 与卡片上的「想起来了」一样只是走开。
     */
    fun gradeFromKey(rating: Rating) {
        val state = _state.value
        if (state.selected == null || state.graded) return
        when (state.access) {
            WordAccess.Learn, WordAccess.Recall -> grade(rating)
            WordAccess.Early -> if (rating == Rating.AGAIN) grade(Rating.AGAIN) else dismissCard()
            WordAccess.ViewOnly -> Unit
        }
    }

    fun undo() = grading.undo()

    /** 词卡的收起与评分后的收起走同一套：预览与易混卡一起清掉。 */
    fun dismissCard() = closeCard()

    private fun closeCard() {
        _state.value = _state.value.cardClosed()
    }

    private suspend fun load(chapterId: Long? = null) {
        val chapter = if (chapterId != null) {
            chapterDao.byId(chapterId) ?: bookmarks.remembered()
        } else {
            bookmarks.remembered()
        }
        render(chapter)
    }

    private suspend fun render(chapter: ChapterEntity?) {
        grading.cancelTimers()
        if (chapter != null && chapter.kind == KIND_SERIAL) prefs.genre = chapter.genre
        val books = bookmarks.books(prefs.genre)
        val shorts = chapterDao.shortStories()
        val imports = chapterDao.importedStories()
        val importBooks = bookDao.cards()
        val articles = corpus.summaries()
        val parsed = chapter?.segmentsJson?.let { ChapterParser.parse(it) }
        if (chapter == null || parsed == null) {
            bookmarks.remember(null)
            _state.value = _state.value.showing(
                chapter = null,
                blocks = emptyList(),
                bank = emptyMap(),
                chapters = emptyList(),
                books = books,
                shorts = shorts,
                articles = articles,
                imports = imports,
                importBooks = importBooks,
                book = prefs.genre,
            )
            return
        }
        bookmarks.remember(chapter)
        val lookups = parsed.paragraphs.flatten()
            .filterIsInstance<Segment.Embedded>()
            .map { it.word.lookup }
            .distinct()
        val bank = ChapterResolver.bankIndex(wordDao.findByWords(lookups))
        val importBook = chapter.importBookId.takeIf { it != 0L }?.let { bookDao.byId(it) }
        if (importBook != null) bookDao.setLastSection(importBook.id, chapter.id)
        val chapters = when {
            chapter.kind == KIND_SERIAL -> chapterDao.titlesForGenre(chapter.genre)
            importBook != null -> chapterDao.titlesForBook(importBook.id)
            else -> emptyList()
        }
        val embeddedToday = importBook != null &&
            chapter.renderWordHash.isNotEmpty() &&
            embedder.todayStamp(chapter.sourceText) == chapter.renderWordHash
        _state.value = _state.value.showing(
            chapter = chapter,
            blocks = ChapterResolver.resolve(parsed, bank),
            bank = bank,
            chapters = chapters,
            books = books,
            shorts = shorts,
            articles = articles,
            imports = imports,
            importBooks = importBooks,
            importBookId = importBook?.id ?: 0,
            importBookTitle = importBook?.title.orEmpty(),
            embeddedToday = embeddedToday,
            book = prefs.genre,
        )
        grading.refreshMarks()
    }

    private fun EbookFailure.toMessage(): UiMessage = UiMessage(
        when (this) {
            EbookFailure.DRM -> R.string.desk_book_drm
            EbookFailure.BROKEN -> R.string.desk_book_broken
            EbookFailure.EMPTY -> R.string.desk_book_empty
            EbookFailure.TOO_LARGE -> R.string.desk_book_large
            EbookFailure.UNSUPPORTED -> R.string.desk_book_unsupported
        },
    )

    private companion object {
        const val MAX_BOOK_NAME = 20
    }
}
