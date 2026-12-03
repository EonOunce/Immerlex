package com.immerlex.feature.sentence

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.SpeechProblem
import com.immerlex.app.ui.capsule
import com.immerlex.app.ui.rememberWordSpeaker
import com.immerlex.core.corpus.PracticeMode

/**
 * 答完那一屏（路线文档 §7.3–§7.5）：你拼的 / 你写的与原文并排，原文可长按复制、可点词查。
 * 拼错了才给「问为什么」——放弃（不确定）与自写都不问，因为错在哪儿无从谈起。
 * 翻页走下面那颗按钮，不再靠点答题区：答后的原文要留给查词手势。
 */
@Composable
internal fun SentenceAnswered(
    state: SentenceState,
    onNext: () -> Unit,
    onLookupAt: (Int) -> Unit,
    onAskWhy: () -> Unit,
) {
    val task = state.task ?: return
    val assembly = task.selection.mode == PracticeMode.ASSEMBLY
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SentenceBadge(
                stringResource(if (assembly) R.string.sentence_assembly_badge else R.string.sentence_self_badge),
            )
            SentenceProgress(state)
        }
        Verdict(state, assembly)
        if (assembly) {
            AssemblyCompare(state, onLookupAt)
        } else {
            SelfWriteCompare(state, onLookupAt)
        }
        TrendLine(state)
        if (assembly && state.correct == false && !state.doubted) {
            ExplainRow(state.explain, onAskWhy)
        }
        Spacer(Modifier.height(4.dp))
        Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(
                    if (state.index + 1 >= state.tasks.size) R.string.quiz_finish else R.string.sentence_next,
                ),
            )
        }
    }
}

@Composable
private fun Verdict(state: SentenceState, assembly: Boolean) {
    val text = when {
        !assembly -> stringResource(R.string.sentence_self_verdict)
        state.correct == true -> stringResource(R.string.sentence_correct)
        state.correct == false && !state.doubted -> stringResource(R.string.sentence_wrong)
        else -> stringResource(R.string.sentence_doubt_result)
    }
    val color = when {
        !assembly -> ImmerlexColors.Body
        state.correct == true -> MaterialTheme.colorScheme.primary
        state.correct == false && !state.doubted -> MaterialTheme.colorScheme.error
        else -> ImmerlexColors.Body
    }
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
}

/** 你拼的那句：放错位置的块标红，其余照常；原文在下面同一套排版里对照。 */
@Composable
private fun AssemblyCompare(state: SentenceState, onLookupAt: (Int) -> Unit) {
    val task = state.task ?: return
    val wrongColor = MaterialTheme.colorScheme.error
    val normalColor = MaterialTheme.colorScheme.onSurface
    val typed = buildAnnotatedString {
        state.picks.forEachIndexed { position, id ->
            val text = task.board.cardOf(id)?.text ?: return@forEachIndexed
            if (position > 0) append(" ")
            withStyle(SpanStyle(color = if (state.pickWrong.getOrNull(position) == true) wrongColor else normalColor)) {
                append(text)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.sentence_yours), style = MaterialTheme.typography.labelMedium, color = ImmerlexColors.Meta)
        Text(typed, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.sentence_original), style = MaterialTheme.typography.labelMedium, color = ImmerlexColors.Meta)
        OriginalBlock(task.selection.text, onLookupAt)
    }
}

@Composable
private fun SelfWriteCompare(state: SentenceState, onLookupAt: (Int) -> Unit) {
    val task = state.task ?: return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.sentence_you_wrote), style = MaterialTheme.typography.labelMedium, color = ImmerlexColors.Meta)
        Text(
            state.typed.ifBlank { stringResource(R.string.sentence_you_wrote_blank) },
            style = MaterialTheme.typography.bodyLarge,
            color = if (state.typed.isBlank()) ImmerlexColors.Meta else MaterialTheme.colorScheme.onSurface,
        )
        state.diff?.let { diff ->
            Text(
                stringResource(R.string.sentence_words_matched, diff.matchedCount, diff.total),
                style = MaterialTheme.typography.bodySmall,
                color = ImmerlexColors.Meta,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.sentence_original), style = MaterialTheme.typography.labelMedium, color = ImmerlexColors.Meta)
        OriginalBlock(task.selection.text, onLookupAt)
    }
}

/**
 * 原文：可长按选中复制（`SelectionContainer`），轻点某处查那个词或它所在的短语。
 * 朗读键住在一个固定大小的槽里，有词没词都不让正文换行。
 */
@Composable
private fun OriginalBlock(text: String, onLookupAt: (Int) -> Unit) {
    val speaker = rememberWordSpeaker()
    val unusable = speaker.problem == SpeechProblem.NoEngine || speaker.problem == SpeechProblem.NoEnglish
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Row(verticalAlignment = Alignment.Top) {
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Text(
                text,
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(text) {
                        detectTapOnly { position ->
                            layout?.let { onLookupAt(it.getOffsetForPosition(position)) }
                        }
                    },
                onTextLayout = { layout = it },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Box(modifier = Modifier.size(width = SPEAK_SLOT_WIDTH, height = SPEAK_SLOT_HEIGHT)) {
            if (!unusable) {
                TextButton(onClick = { speaker.speak(text) }, modifier = Modifier.fillMaxSize()) {
                    Text(stringResource(R.string.reader_speak))
                }
            }
        }
    }
}

/** 同一句第二次起才有这一行：第一次查了几个、这次查了几个，变少了就是真的读懂了。 */
@Composable
private fun TrendLine(state: SentenceState) {
    val trend = state.trends.getOrNull(state.index) ?: return
    if (trend.first == 0 && trend.last == 0) return
    Text(
        stringResource(R.string.sentence_lookup_trend, trend.first, trend.last),
        style = MaterialTheme.typography.bodySmall,
        color = ImmerlexColors.Meta,
    )
}

@Composable
private fun ExplainRow(explain: ExplainState, onAskWhy: () -> Unit) {
    when (explain) {
        is ExplainState.Ready -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .capsule(radius = 14.dp, elevation = 0.dp)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(explain.why, style = MaterialTheme.typography.bodyMedium, color = ImmerlexColors.Body)
            }
        }
        ExplainState.Loading -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sentence_asking))
        }
        ExplainState.Unavailable -> OutlinedButton(onClick = onAskWhy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sentence_ask_why_failed))
        }
        ExplainState.Idle -> OutlinedButton(onClick = onAskWhy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sentence_ask_why))
        }
    }
}

private val SPEAK_SLOT_WIDTH = 64.dp
private val SPEAK_SLOT_HEIGHT = 40.dp

/**
 * 只认一次轻点。长按交给文字选中（选择器吃掉后续事件，这里就取消），
 * 所以压住复制时不会顺手触发查词。与测验题干同一套写法。
 */
private suspend fun PointerInputScope.detectTapOnly(onTap: (androidx.compose.ui.geometry.Offset) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
        up.consume()
        onTap(up.position)
    }
}
