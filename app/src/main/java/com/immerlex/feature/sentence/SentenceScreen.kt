package com.immerlex.feature.sentence

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.LocalAccent
import com.immerlex.app.ui.LookupCardDialog
import com.immerlex.app.ui.RootHandledInsets
import com.immerlex.core.corpus.SentencePlan

/**
 * 长难句练习的一屏。开屏先选句：挑不到就直说缺的是哪一环（没有语料 / 没有能对上的词 /
 * 语料里没有可练的句 / 今天练过了），绝不弹一张空白页。练的过程中一屏一句，答完停下等
 * 用户自己决定下一句——答后的原文可以点词查，若还靠"再点答题区"翻页会与查词抢手势。
 */
@Composable
fun SentenceScreen(vm: SentenceViewModel, onExit: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()

    Scaffold(contentWindowInsets = RootHandledInsets) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onExit) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                    )
                }
                Text(
                    stringResource(R.string.sentence_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                val task = state.task
                when {
                    state.phase == SentencePhase.LOADING ->
                        SentenceNotice(stringResource(R.string.sentence_loading), onExit)
                    state.phase == SentencePhase.EMPTY ->
                        SentenceNotice(stringResource(planMessage(state.plan)), onExit)
                    state.phase == SentencePhase.RESULT ->
                        SentenceResult(state, onAgain = vm::again, onExit = onExit)
                    state.phase == SentencePhase.QUESTION && task != null ->
                        SentenceQuestion(
                            state = state,
                            onToggle = vm::toggle,
                            onDoubt = vm::doubt,
                            onTyped = vm::setTyped,
                            onSubmitSelfWrite = vm::submitSelfWrite,
                            onLookup = vm::lookupWord,
                        )
                    state.phase == SentencePhase.ANSWERED && task != null ->
                        SentenceAnswered(
                            state = state,
                            onNext = vm::next,
                            onLookupAt = vm::lookupAt,
                            onAskWhy = vm::askWhy,
                        )
                    else -> SentenceNotice(stringResource(planMessage(state.plan)), onExit)
                }
            }
        }
    }

    state.lookup?.let { result -> LookupCardDialog(result, onDismiss = vm::closeLookup) }
}

/** 每一种选不出句子的原因各说各的，不让用户去猜是该导入、该读书还是明天再来。 */
internal fun planMessage(plan: SentencePlan): Int = when (plan) {
    SentencePlan.NoCorpus -> R.string.sentence_empty_corpus
    SentencePlan.NoMatchingWords -> R.string.sentence_empty_words
    SentencePlan.NoPlayableMatches -> R.string.sentence_empty_playable
    SentencePlan.NoTargetInPlayable -> R.string.sentence_empty_target
    SentencePlan.NoMoreToday -> R.string.sentence_empty_done
    is SentencePlan.NotReadEnough -> R.string.sentence_empty_read
    is SentencePlan.Ready -> R.string.sentence_empty_done
}

@Composable
internal fun SentenceNotice(text: String, onExit: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center, color = ImmerlexColors.Body)
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onExit) { Text(stringResource(R.string.action_back)) }
    }
}

/**
 * 一组做完的结果页：和四选一、连连看同一套——一个主色大卡当主角，一句小字，两个按钮。
 * 拼装那一组数"拼对了几句"，全是自写的那一组数"复现了几句"（自写不判对错）。
 */
@Composable
private fun SentenceResult(state: SentenceState, onAgain: () -> Unit, onExit: () -> Unit) {
    val accent = LocalAccent.current
    val assembly = state.assemblyTotal > 0
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(6.dp, RoundedCornerShape(30.dp))
                .clip(RoundedCornerShape(30.dp))
                .background(accent)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(
                    if (assembly) R.string.sentence_result_label else R.string.sentence_result_self_label,
                ),
                style = MaterialTheme.typography.titleMedium,
                color = ImmerlexColors.Ink.copy(alpha = 0.72f),
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    if (assembly) state.solvedTotal.toString() else state.tasks.size.toString(),
                    fontSize = 72.sp,
                    lineHeight = 68.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Black,
                    color = ImmerlexColors.Ink,
                    modifier = Modifier.alignByBaseline(),
                )
                Text(
                    if (assembly) {
                        stringResource(R.string.sentence_result_of, state.assemblyTotal)
                    } else {
                        stringResource(R.string.sentence_result_sentences)
                    },
                    fontSize = 24.sp,
                    color = ImmerlexColors.Ink.copy(alpha = 0.8f),
                    modifier = Modifier.padding(start = 8.dp).alignByBaseline(),
                )
            }
        }
        val notes = buildList {
            if (state.firstVisitCount > 0) add(stringResource(R.string.sentence_result_first, state.firstVisitCount))
            if (state.improvedCount > 0) add(stringResource(R.string.sentence_result_improved, state.improvedCount))
        }
        if (notes.isNotEmpty()) {
            Text(
                notes.joinToString("　·　"),
                style = MaterialTheme.typography.bodySmall,
                color = ImmerlexColors.Meta,
            )
        }
        Button(onClick = onAgain, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sentence_again))
        }
        OutlinedButton(onClick = onExit, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.quiz_finish))
        }
    }
}

@Composable
internal fun SentenceBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun SentenceProgress(state: SentenceState) {
    Text(
        stringResource(R.string.sentence_progress, state.index + 1, state.tasks.size),
        style = MaterialTheme.typography.labelMedium,
        color = ImmerlexColors.Meta,
    )
}
