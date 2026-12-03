package com.immerlex.feature.sentence

import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.capsule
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

/** 空槽是虚线框；填进去的块点一下就退回去。填满那一刻自动提交，所以槽位只在没填满时能操作。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnswerSlots(state: SentenceState, onToggle: (Int) -> Unit) {
    val task = state.task ?: return
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(task.board.correctCount) { position ->
            val card = state.picks.getOrNull(position)?.let { task.board.cardOf(it) }
            if (card != null) {
                SlotCard(card.text, filled = true, onClick = { onToggle(card.id) })
            } else {
                SlotCard("…", filled = false, onClick = null)
            }
        }
    }
}

@Composable
private fun SlotCard(text: String, filled: Boolean, onClick: (() -> Unit)?) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .then(
                if (filled) {
                    Modifier.capsule(radius = 14.dp, elevation = 2.dp)
                } else {
                    Modifier.clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                },
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (filled) MaterialTheme.colorScheme.onSurface else ImmerlexColors.Meta,
        )
    }
}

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
        Text(text, style = MaterialTheme.typography.bodyLarge)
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
            minLines = 4,
            placeholder = { Text(stringResource(R.string.sentence_self_placeholder)) },
        )
        Button(onClick = onSubmit, enabled = state.typed.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sentence_compare))
        }
    }
}
