package com.immerlex.feature.sentence

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.capsule
import com.immerlex.app.ui.detectTapOnly
import com.immerlex.app.ui.readingStyle
import com.immerlex.core.corpus.AssemblySentence
import com.immerlex.core.corpus.PracticeMode

/**
 * 答题中的一屏（路线文档 §7.2–§7.4）。拼装与自写是同一组里的两种练法：
 * 拼装给词块、填满自动提交；自写给一个输入框，写完自己对一眼。
 * 目标词提示在两处都能点——这里不是测验，目标词本身也可以查。
 */
@Composable
internal fun SentenceQuestion(
    state: SentenceState,
    onToggle: (Int) -> Unit,
    onDoubt: () -> Unit,
    onTyped: (String) -> Unit,
    onSubmitSelfWrite: () -> Unit,
    onLookup: (String) -> Unit,
) {
    val task = state.task ?: return
    when (task.selection.mode) {
        PracticeMode.ASSEMBLY -> AssemblyQuestion(state, onToggle, onDoubt, onLookup)
        PracticeMode.SELF_WRITE -> SelfWriteQuestion(state, onTyped, onSubmitSelfWrite, onLookup)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssemblyQuestion(
    state: SentenceState,
    onToggle: (Int) -> Unit,
    onDoubt: () -> Unit,
    onLookup: (String) -> Unit,
) {
    val task = state.task ?: return
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SentenceBadge(stringResource(R.string.sentence_assembly_badge))
            SentenceProgress(state)
        }
        TargetChips(task.selection.targetWords, onLookup)
        Text(
            stringResource(R.string.sentence_slot_hint),
            style = MaterialTheme.typography.bodySmall,
            color = ImmerlexColors.Meta,
        )
        AnswerSlots(state, onToggle)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            task.board.cards.filter { it.id !in state.picks }.forEach { card ->
                ChunkCard(card.text) { onToggle(card.id) }
            }
        }
        Spacer(Modifier.height(4.dp))
        OutlinedButton(onClick = onDoubt, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.quiz_doubt))
        }
    }
}

/** 题目区上方那排正在学的词：点一下现查，查完关掉还能接着拼。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TargetChips(words: List<String>, onLookup: (String) -> Unit) {
    if (words.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.sentence_practice_label),
            style = MaterialTheme.typography.labelMedium,
            color = ImmerlexColors.Meta,
        )
        Spacer(Modifier.width(8.dp))
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            words.forEach { word -> PillChip(text = word, onClick = { onLookup(word) }) }
        }
    }
}

/**
 * 已选的块连成一句读得通的英文：标点照原文补回来，一块底下一道线，块与块的边界看得出来。
 * 点某一块就把它退回去——没填满时才能点，填满那一刻已经自动交了。
 * 没选满的位置留一条空线，让人知道这句还差几块。
 */
@Composable
private fun AnswerSlots(state: SentenceState, onToggle: (Int) -> Unit) {
    val task = state.task ?: return
    val assembled = state.assembled
    val remaining = (task.board.correctCount - state.picks.size).coerceAtLeast(0)
    val text = assembled.text
    val ink = MaterialTheme.colorScheme.onSurface
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val blocks = buildAnnotatedString {
        var cursor = 0
        assembled.pieces.forEach { piece ->
            if (piece.start > cursor) append(text.substring(cursor, piece.start))
            withStyle(SpanStyle(color = ink, textDecoration = TextDecoration.Underline)) {
                append(text.substring(piece.start, piece.end))
            }
            cursor = piece.end
        }
        if (cursor < text.length) append(text.substring(cursor))
        withStyle(SpanStyle(color = ImmerlexColors.Meta)) {
            repeat(remaining) {
                if (length > 0) append(AssemblySentence.BLANK)
                append(SLOT_BLANK)
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .capsule(radius = 18.dp, elevation = 2.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            blocks,
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(assembled) {
                    detectTapOnly { position ->
                        val offset = layout?.getOffsetForPosition(position) ?: return@detectTapOnly
                        assembled.pieceAt(offset)?.let { onToggle(it.id) }
                    }
                },
            onTextLayout = { layout = it },
            style = readingStyle(MaterialTheme.typography.bodyLarge),
        )
    }
}

private val SLOT_BLANK = "____"

@Composable
private fun ChunkCard(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .capsule(radius = 14.dp, elevation = 2.dp)
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = readingStyle(MaterialTheme.typography.bodyLarge))
    }
}

@Composable
private fun SelfWriteQuestion(
    state: SentenceState,
    onTyped: (String) -> Unit,
    onSubmit: () -> Unit,
    onLookup: (String) -> Unit,
) {
    val task = state.task ?: return
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SentenceBadge(stringResource(R.string.sentence_self_badge))
            SentenceProgress(state)
        }
        TargetChips(task.selection.targetWords, onLookup)
        Text(
            stringResource(R.string.sentence_self_hint),
            style = MaterialTheme.typography.bodySmall,
            color = ImmerlexColors.Meta,
        )
        OutlinedTextField(
            value = state.typed,
            onValueChange = onTyped,
            modifier = Modifier.fillMaxWidth(),
            textStyle = readingStyle(MaterialTheme.typography.bodyLarge),
            minLines = 4,
            placeholder = { Text(stringResource(R.string.sentence_self_placeholder)) },
        )
        Button(onClick = onSubmit, enabled = state.typed.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sentence_compare))
        }
    }
}
