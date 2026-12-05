package com.immerlex.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.KeyCapture
import com.immerlex.app.ui.RootHandledInsets
import com.immerlex.app.ui.textFor
import com.immerlex.core.fsrs.Rating
import com.immerlex.core.reader.ReaderWord
import com.immerlex.core.settings.KeyAction
import com.immerlex.core.settings.KeyContext
import com.immerlex.core.settings.KeyMap

/** 阅读页上那几层浮层各自开没开。放在一处，免得六个 rememberSaveable 把页面编排挤没了。 */
private class ReaderOverlays {
    var chaptersOpen by mutableStateOf(false)
    var shelfOpen by mutableStateOf(false)
    var newBookOpen by mutableStateOf(false)
    var composerOpen by mutableStateOf(false)
    var rewriteOpen by mutableStateOf(false)
    var deleteTarget by mutableStateOf<Long?>(null)
}

@Composable
fun ReaderScreen(
    vm: ReaderViewModel,
    keyMap: KeyMap,
    onOpenSettings: () -> Unit,
    onOpenArticle: (Long) -> Unit,
    onOpenCorpus: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val widthDp = LocalConfiguration.current.screenWidthDp
    val panes = remember(widthDp) { readerPanesOf(widthDp) }
    val layoutState = remember { mutableStateOf<TextLayoutResult?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val overlays = remember { ReaderOverlays() }
    var englishOnly by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            snackbar.showSnackbar(context.textFor(msg))
        }
    }

    // 书架是同一扇窗里的整页覆盖，键不能再穿透到下面的正文；词卡抽屉与对话框各自成窗，天然收不到。
    val keyHandler: (Int) -> Boolean = { code ->
        if (overlays.shelfOpen) {
            false
        } else {
            when (keyMap.actionFor(KeyContext.READER, code)) {
                KeyAction.READER_PREV_WORD -> { vm.stepWord(-1); true }
                KeyAction.READER_NEXT_WORD -> { vm.stepWord(1); true }
                KeyAction.READER_OPEN_WORD -> { vm.toggleCard(); true }
                KeyAction.READER_EASY -> { vm.gradeFromKey(Rating.EASY); true }
                KeyAction.READER_GOOD -> { vm.gradeFromKey(Rating.GOOD); true }
                KeyAction.READER_HARD -> { vm.gradeFromKey(Rating.HARD); true }
                KeyAction.READER_AGAIN -> { vm.gradeFromKey(Rating.AGAIN); true }
                else -> false
            }
        }
    }

    KeyCapture(
        onKey = keyHandler,
        requestOn = listOf(state.chapterId, state.selected, state.cursor, overlays.shelfOpen),
        modifier = Modifier.fillMaxSize(),
    ) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = RootHandledInsets) { padding ->
            ReaderPanes(
                vm = vm,
                state = state,
                panes = panes,
                layoutState = layoutState,
                englishOnly = englishOnly,
                overlays = overlays,
                padding = padding,
                onOpenSettings = onOpenSettings,
                onToggleEnglish = { englishOnly = !englishOnly },
                onOpenArticle = onOpenArticle,
                onOpenCorpus = onOpenCorpus,
                onKey = keyHandler,
            )
        }
    }

    if (!panes.card) {
        state.selected?.let { word -> ReaderWordCard(vm, state, asPane = false, word = word, onKey = keyHandler) }
    }
    ReaderSheets(overlays, vm, state, onOpenArticle, onOpenCorpus)
    ReaderDialogs(overlays, vm, state)
}

@Composable
private fun ReaderPanes(
    vm: ReaderViewModel,
    state: ReaderState,
    panes: ReaderPanes,
    layoutState: MutableState<TextLayoutResult?>,
    englishOnly: Boolean,
    overlays: ReaderOverlays,
    padding: PaddingValues,
    onOpenSettings: () -> Unit,
    onToggleEnglish: () -> Unit,
    onOpenArticle: (Long) -> Unit,
    onOpenCorpus: () -> Unit,
    onKey: (Int) -> Boolean,
) {
    Row(modifier = Modifier.fillMaxSize().padding(padding)) {
        if (panes.chapters) {
            ReaderChapterRail(
                chapters = state.chapters,
                currentId = state.chapterId,
                generating = state.generating,
                onPick = vm::openChapter,
                onDelete = { overlays.deleteTarget = it },
                onRewrite = { overlays.rewriteOpen = state.chapterId != 0L },
            )
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Column(
                modifier = Modifier.widthIn(max = READER_BODY_MAX_WIDTH_DP.dp)
                    .fillMaxHeight()
                    .align(Alignment.TopCenter),
            ) {
                ReaderHeader(
                    title = state.title,
                    book = state.book,
                    number = state.number,
                    mode = state.mode,
                    wordCount = state.wordCount,
                    learned = state.learned,
                    recalled = state.recalled,
                    loading = state.loading,
                    hasChapter = state.hasChapter,
                    isShort = state.isShort,
                    generating = state.generating,
                    englishOnly = englishOnly,
                    chaptersAsSheet = !panes.chapters,
                    onSelectMode = vm::setMode,
                    onToggleEnglish = onToggleEnglish,
                    onGenerate = vm::generate,
                    onOpenChapters = { overlays.chaptersOpen = true },
                    onOpenShelf = {
                        vm.refreshShelf()
                        overlays.shelfOpen = true
                    },
                    onRewrite = { overlays.rewriteOpen = state.chapterId != 0L },
                    onDelete = { overlays.deleteTarget = state.chapterId },
                )
                when {
                    state.loading -> CenteredNote(stringResource(R.string.reader_loading))
                    !state.hasChapter -> EmptyChapter(
                        generating = state.generating,
                        onGenerate = vm::generate,
                        onOpenSettings = onOpenSettings,
                    )
                    else -> ChapterBody(
                        state = state,
                        layoutState = layoutState,
                        englishOnly = englishOnly,
                        onWordTapped = { word, index -> vm.select(word, index) },
                    )
                }
            }
        }
        if (panes.card) {
            // 宽度一直占着：词卡开合时正文不重新折行，刚点过的词不会跳走。
            Box(Modifier.width(READER_CARD_PANE_DP.dp + 24.dp).fillMaxHeight()) {
                state.selected?.let { word ->
                    ReaderWordCard(vm, state, asPane = true, word = word, onKey = onKey)
                }
            }
        }
    }
}

@Composable
private fun ReaderSheets(
    overlays: ReaderOverlays,
    vm: ReaderViewModel,
    state: ReaderState,
    onOpenArticle: (Long) -> Unit,
    onOpenCorpus: () -> Unit,
) {
    if (overlays.chaptersOpen) {
        ChapterSheet(
            chapters = state.chapters,
            currentId = state.chapterId,
            generating = state.generating,
            onPick = { id ->
                overlays.chaptersOpen = false
                vm.openChapter(id)
            },
            onDismiss = { overlays.chaptersOpen = false },
            onRewrite = {
                overlays.chaptersOpen = false
                overlays.rewriteOpen = state.chapterId != 0L
            },
            onDelete = { id ->
                overlays.chaptersOpen = false
                overlays.deleteTarget = id
            },
        )
    }
    if (overlays.shelfOpen) {
        ShelfPage(
            state = state,
            onSelectBook = vm::switchBook,
            onOpenShort = vm::openChapter,
            onNewBook = { overlays.newBookOpen = true },
            onWriteShort = { overlays.composerOpen = true },
            onOpenArticle = onOpenArticle,
            onOpenCorpus = onOpenCorpus,
            onRequestDeleteShorts = { ids ->
                overlays.shelfOpen = false
                vm.deleteShorts(ids)
            },
            onBack = { overlays.shelfOpen = false },
        )
    }
    if (overlays.newBookOpen) {
        NewBookDialog(
            onDismiss = { overlays.newBookOpen = false },
            onCreate = { name ->
                overlays.newBookOpen = false
                vm.switchBook(name)
            },
        )
    }
    if (overlays.composerOpen) {
        ShortComposer(
            onDismiss = { overlays.composerOpen = false },
            onWrite = { plan ->
                overlays.composerOpen = false
                overlays.shelfOpen = false
                vm.generateShort(plan)
            },
        )
    }
}

@Composable
private fun ReaderDialogs(overlays: ReaderOverlays, vm: ReaderViewModel, state: ReaderState) {
    if (overlays.rewriteOpen) {
        ConfirmDialog(
            title = stringResource(R.string.reader_rewrite),
            body = stringResource(R.string.reader_rewrite_body, state.wordCount),
            confirmLabel = stringResource(R.string.reader_rewrite_action),
            onConfirm = {
                overlays.rewriteOpen = false
                vm.rewrite()
            },
            onDismiss = { overlays.rewriteOpen = false },
        )
    }
    overlays.deleteTarget?.let { id ->
        ConfirmDialog(
            title = stringResource(R.string.reader_chapter_delete),
            body = stringResource(R.string.reader_delete_body, state.chapters.find { it.id == id }?.number ?: 0),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = {
                overlays.deleteTarget = null
                vm.deleteChapter(id)
            },
            onDismiss = { overlays.deleteTarget = null },
        )
    }
}

@Composable
private fun ReaderWordCard(
    vm: ReaderViewModel,
    state: ReaderState,
    asPane: Boolean,
    word: ReaderWord,
    onKey: (Int) -> Boolean,
) {
    WordCardHost(
        asPane = asPane,
        onKey = onKey,
        word = word,
        phrase = state.phrase,
        access = state.access,
        previews = state.previews,
        tricky = state.tricky,
        graded = state.graded,
        undo = state.pendingUndo,
        onGrade = vm::grade,
        onUndo = vm::undo,
        onToggleTricky = vm::toggleTricky,
        onLinkTricky = vm::linkTricky,
        onUnlinkTricky = vm::unlinkTricky,
        onOpenTricky = vm::openTricky,
        onAddTricky = vm::addTrickyManual,
        onDismiss = vm::dismissCard,
    )
}
