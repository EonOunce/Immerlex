package com.immerlex.feature.sentence

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.LocalAppearance
import com.immerlex.app.ui.LookupBottomSheet
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.RootHandledInsets
import com.immerlex.app.ui.capsule
import com.immerlex.app.ui.readingStyle
import com.immerlex.app.ui.textFor
import com.immerlex.core.corpus.CorpusLine
import com.immerlex.core.corpus.CorpusParagraph

/**
 * 外刊原文页：原句一个字不改地摆出来，点词从底部查意思，长按一句掀开译文。
 *
 * 这一页同时是"读过"的唯一出处——滚到哪一段就把那一段落一次读过，而长难句只从这里读过的
 * 句子里挑，所以没读过的文章在练习页根本组不出题。上次读到哪一句记在文章行上，回来接着读。
 */
@Composable
fun ArticleScreen(
    vm: ArticleViewModel,
    onBack: () -> Unit,
    onBarVisibility: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg -> snackbar.showSnackbar(context.textFor(msg)) }
    }
    DisposableEffect(Unit) { onDispose { onBarVisibility(true) } }

    state.lookup?.let { LookupBottomSheet(it, onDismiss = vm::closeLookup) }

    Scaffold(
        contentWindowInsets = RootHandledInsets,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (state.phase == ArticlePhase.READY && !state.allTranslated) {
                    PillChip(
                        text = stringResource(
                            if (state.translating) R.string.article_translating else R.string.article_translate_all,
                            state.translated,
                            state.sentenceCount,
                        ),
                        onClick = vm::translateAll,
                        enabled = !state.translating,
                    )
                }
            }
            when (state.phase) {
                ArticlePhase.LOADING -> ArticleNotice(stringResource(R.string.article_loading))
                ArticlePhase.MISSING -> ArticleNotice(stringResource(R.string.article_missing))
                ArticlePhase.READY -> ArticleBody(
                    state = state,
                    onToggle = vm::toggle,
                    onSeen = vm::seenParagraph,
                    onLookup = vm::lookupAt,
                    onFinish = vm::finishReading,
                    onBarVisibility = onBarVisibility,
                )
            }
        }
    }
}

@Composable
private fun ArticleNotice(text: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = ImmerlexColors.Meta)
    }
}

@Composable
private fun ArticleBody(
    state: ArticleState,
    onToggle: (Long) -> Unit,
    onSeen: (Int) -> Unit,
    onLookup: (Long, String, Int) -> Unit,
    onFinish: () -> Unit,
    onBarVisibility: (Boolean) -> Unit,
) {
    val paragraphs = state.article?.paragraphs.orEmpty()
    val fontScale = LocalAppearance.current.fontScale
    val start = remember(paragraphs) {
        resumeItemIndex(paragraphs, state.article?.lastReadSentenceId ?: 0L)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)

    LaunchedEffect(listState, paragraphs.size) {
        snapshotFlow {
            // 列表第 0 项是标题，段落从第 1 项起。
            val first = (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)
            val last = (listState.firstVisibleItemIndex + listState.layoutInfo.visibleItemsInfo.size - 2)
                .coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
            first to last
        }.collect { (first, last) ->
            if (paragraphs.isNotEmpty()) (first..last).forEach(onSeen)
        }
    }

    // 往下读就把底栏收起来，往回滑一点再放回去；页脚不再靠一格固定高度一直占着。
    LaunchedEffect(listState) {
        var previous = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { now ->
                val down = now.first > previous.first ||
                    (now.first == previous.first && now.second > previous.second)
                val up = now.first < previous.first ||
                    (now.first == previous.first && now.second < previous.second)
                if (down && now.first > 0) onBarVisibility(false) else if (up) onBarVisibility(true)
                previous = now
            }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item(key = "header") { ArticleHeader(state) }
        itemsIndexed(paragraphs, key = { _, paragraph -> paragraph.index }) { _, paragraph ->
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                paragraph.lines.forEach { line ->
                    ArticleLine(line, state.revealed, state.glosses, fontScale, onToggle, onLookup)
                }
            }
        }
        item(key = "done") {
            OutlinedButton(
                onClick = onFinish,
                enabled = !state.finished,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
            ) {
                Text(stringResource(if (state.finished) R.string.article_done_done else R.string.article_done))
            }
        }
    }
}

/** 上次读到的那一句落在第几段；列表第 0 项是标题，所以段落号要往后挪一格。 */
private fun resumeItemIndex(paragraphs: List<CorpusParagraph>, lastReadSentenceId: Long): Int {
    if (lastReadSentenceId == 0L) return 0
    val paragraph = paragraphs.indexOfFirst { p -> p.lines.any { it.sentenceId == lastReadSentenceId } }
    return if (paragraph < 0) 0 else paragraph + 1
}

@Composable
private fun ArticleHeader(state: ArticleState) {
    val article = state.article ?: return
    val meta = listOf(article.source, article.url)
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" · ")
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            article.title,
            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 30.sp, lineHeight = 40.sp),
            fontWeight = FontWeight.SemiBold,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = ImmerlexColors.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(
                stringResource(R.string.article_read_progress, article.engagedCount, article.sentenceCount),
                style = MaterialTheme.typography.labelMedium,
                color = ImmerlexColors.Meta,
            )
        }
    }
}

/** 一句一行：译文掀开时落在原句下面，用浅一档的卡面与原句分开，不另弹一张卡。 */
@Composable
private fun ArticleLine(
    line: CorpusLine,
    revealed: Set<Long>,
    glosses: Map<String, String>,
    fontScale: Float,
    onToggle: (Long) -> Unit,
    onLookup: (Long, String, Int) -> Unit,
) {
    var layout by remember(line.text) { mutableStateOf<TextLayoutResult?>(null) }
    val glossed = remember(line.text, glosses) { ArticleGloss.build(line.text, glosses) }
    val body = remember(glossed, fontScale) {
        buildAnnotatedString {
            glossed.pieces.forEach { piece ->
                if (piece.gloss) {
                    // 浅释比正文小两号、灰一档；不换行空格已经接在词后，不会甩到下一行开头。
                    withStyle(SpanStyle(fontSize = (fontScale * 0.66f).sp, color = ImmerlexColors.Meta)) {
                        append(piece.text)
                    }
                } else {
                    append(piece.text)
                }
            }
        }
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        // 读过的标记：点词查过或看过译文的句子，左边一条浅灰短竖线。
        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .width(3.dp)
                .height(20.dp)
                .background(
                    if (line.engaged) ImmerlexColors.Meta.copy(alpha = 0.55f) else Color.Transparent,
                    RoundedCornerShape(2.dp),
                ),
        )
        Spacer(Modifier.width(7.dp))
        Column(modifier = Modifier.weight(1f)) {
        Text(
            body,
            style = readingStyle(
                TextStyle(
                    fontSize = (fontScale + 2f).sp,
                    lineHeight = ((fontScale + 2f) * 1.95f).sp,
                    letterSpacing = 0.2.sp,
                ),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(line.text, glossed) {
                    detectTapGestures(
                        onTap = { position ->
                            layout?.let { result ->
                                val at = result.getOffsetForPosition(position)
                                onLookup(
                                    line.sentenceId,
                                    line.text,
                                    glossed.map.getOrElse(at) { line.text.lastIndex.coerceAtLeast(0) },
                                )
                            }
                        },
                        onLongPress = { onToggle(line.sentenceId) },
                    )
                },
            onTextLayout = { layout = it },
        )
        if (line.sentenceId in revealed && line.zh != null) {
            Text(
                line.zh,
                style = MaterialTheme.typography.bodyMedium,
                color = ImmerlexColors.Body,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .capsule(radius = 14.dp, elevation = 0.dp)
                    .padding(10.dp)
                    .pointerInput(line.sentenceId) {
                        detectTapGestures(onLongPress = { onToggle(line.sentenceId) })
                    },
            )
        }
        }
    }
}
