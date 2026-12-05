package com.immerlex.feature.sentence

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.LocalAppearance
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.RootHandledInsets
import com.immerlex.app.ui.capsule
import com.immerlex.app.ui.readingStyle
import com.immerlex.app.ui.textFor
import com.immerlex.core.corpus.CorpusLine

/**
 * 外刊原文页：原句一个字不改地摆出来，长按一句掀开它的译文。
 *
 * 这一页同时是"读过"的唯一出处——滚到哪一段就把那一段落一次读过，而长难句只从这里读过的
 * 句子里挑，所以没读过的文章在练习页根本组不出题。
 */
@Composable
fun ArticleScreen(vm: ArticleViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg -> snackbar.showSnackbar(context.textFor(msg)) }
    }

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
                Text(
                    state.article?.title.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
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
                ArticlePhase.READY -> ArticleBody(state, onToggle = vm::toggle, onSeen = vm::seenParagraph)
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
private fun ArticleBody(state: ArticleState, onToggle: (Long) -> Unit, onSeen: (Int) -> Unit) {
    val listState = rememberLazyListState()
    val paragraphs = state.article?.paragraphs.orEmpty()
    val fontScale = LocalAppearance.current.fontScale

    LaunchedEffect(listState, paragraphs.size) {
        snapshotFlow {
            val first = listState.firstVisibleItemIndex
            val last = (first + listState.layoutInfo.visibleItemsInfo.size - 1)
                .coerceAtMost(paragraphs.size - 1)
            first to last
        }.collect { (first, last) ->
            if (paragraphs.isNotEmpty()) (first..last).forEach(onSeen)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        itemsIndexed(paragraphs, key = { _, paragraph -> paragraph.index }) { _, paragraph ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                paragraph.lines.forEach { line ->
                    ArticleLine(line, state.revealed, fontScale, onToggle)
                }
            }
        }
    }
}

/** 一句一行：译文掀开时落在原句下面，用浅一档的卡面与原句分开，不另弹一张卡。 */
@Composable
private fun ArticleLine(line: CorpusLine, revealed: Set<Long>, fontScale: Float, onToggle: (Long) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(line.sentenceId) {
                detectTapGestures(onLongPress = { onToggle(line.sentenceId) })
            },
    ) {
        Text(
            line.text,
            style = readingStyle(
                TextStyle(fontSize = fontScale.sp, lineHeight = (fontScale * 1.75f).sp),
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (line.sentenceId in revealed && line.zh != null) {
            Text(
                line.zh,
                style = MaterialTheme.typography.bodyMedium,
                color = ImmerlexColors.Body,
                modifier = Modifier.capsule(radius = 14.dp, elevation = 0.dp).padding(10.dp),
            )
        }
    }
}
