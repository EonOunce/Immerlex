package com.immerlex.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.core.ai.ShortPlan
import com.immerlex.core.ai.ShortTone

/** 写短篇：这篇想写什么（可不填）+ 腔调（三个预设，或自己说一句）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShortComposer(onDismiss: () -> Unit, onWrite: (ShortPlan) -> Unit) {
    var idea by rememberSaveable { mutableStateOf("") }
    var tone by rememberSaveable { mutableStateOf(ShortTone.EVERYMAN) }
    var ownTone by rememberSaveable { mutableStateOf("") }
    var custom by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shelf_short_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = idea,
                    onValueChange = { idea = it.take(MAX_SHORT_IDEA) },
                    label = { Text(stringResource(R.string.short_idea_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ShortTone.entries.forEach { entry ->
                        ToneChip(stringResource(toneLabel(entry)), !custom && entry == tone) {
                            custom = false
                            tone = entry
                        }
                    }
                    ToneChip(stringResource(R.string.short_tone_custom), custom) { custom = true }
                }
                if (custom) {
                    OutlinedTextField(
                        value = ownTone,
                        onValueChange = { ownTone = it.take(MAX_SHORT_TONE) },
                        label = { Text(stringResource(R.string.short_own_tone_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onWrite(
                        ShortPlan(
                            tone = tone,
                            toneText = if (custom) ownTone.trim() else "",
                            idea = idea.trim(),
                        ),
                    )
                },
            ) { Text(stringResource(R.string.short_write_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ToneChip(label: String, picked: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = picked,
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        label = { Text(label) },
    )
}

internal fun toneLabel(tone: ShortTone): Int = when (tone) {
    ShortTone.EVERYMAN -> R.string.short_tone_everyman
    ShortTone.LUSH -> R.string.short_tone_lush
    ShortTone.COLD -> R.string.short_tone_cold
}

private const val MAX_SHORT_IDEA = 120
private const val MAX_SHORT_TONE = 80
