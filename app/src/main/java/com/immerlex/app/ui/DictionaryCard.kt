package com.immerlex.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.core.dict.DictEntry
import com.immerlex.core.material.LookupResult
import com.immerlex.core.material.MaterialEntry

/**
 * 词典卡：一个词在词库里长什么样、素材里还有什么。词库页与测验页共用一张，
 * 素材随开随读。[onAdd] 为 null 时不摆「加入词库」（测验里只查，不动词库）。
 */
@Composable
fun DictionaryCardDialog(
    entry: DictEntry,
    loadMaterial: suspend (String) -> MaterialEntry?,
    onAdd: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var material by remember(entry.word) { mutableStateOf<MaterialEntry?>(null) }
    LaunchedEffect(entry.word) { material = loadMaterial(entry.word) }
    val definition = entry.definition.ifBlank { material?.definition.orEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.word, style = MaterialTheme.typography.titleLarge)
                if (entry.phonetic.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(entry.phonetic, color = ImmerlexColors.Meta)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
                if (entry.translation.isNotEmpty()) {
                    Text(entry.translation)
                    Spacer(Modifier.height(8.dp))
                }
                if (definition.isNotEmpty()) {
                    Text(
                        definition,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                material?.let { MaterialLines(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = onAdd ?: onDismiss) {
                Text(stringResource(if (onAdd == null) R.string.action_close else R.string.bank_dict_add))
            }
        },
        dismissButton = if (onAdd == null) {
            null
        } else {
            { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
        },
    )
}

@Composable
private fun MaterialLines(material: MaterialEntry) {
    if (material.example.isNotEmpty()) {
        Text(material.example, style = MaterialTheme.typography.bodyMedium)
        if (material.exampleZh.isNotEmpty()) {
            Text(
                material.exampleZh,
                style = MaterialTheme.typography.bodyMedium,
                color = ImmerlexColors.Meta,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
    if (material.collocations.isNotEmpty()) {
        Text(
            stringResource(
                R.string.bank_dict_collocations,
                material.collocations.joinToString(" · ") { it.en },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = ImmerlexColors.Meta,
        )
        Spacer(Modifier.height(8.dp))
    }
    if (material.confusables.isNotEmpty()) {
        Text(
            stringResource(
                R.string.bank_dict_confusables,
                material.confusables.joinToString(" · ") { it.word },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = ImmerlexColors.Meta,
        )
    }
}

/**
 * 查词卡：测验里点了题干的一个词（或它所在的那条短语）之后看到的那一张。
 * 词库、ECDICT、素材三处已经由 [com.immerlex.core.material.WordLookup] 合成一份结果，
 * 这里只管摆出来；查不到就直说，不弹一张空白卡。
 */
@Composable
fun LookupCardDialog(result: LookupResult, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { LookupTitle(result) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                LookupDetails(result)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

/**
 * 原文页的查词：从底部升起来，盖住的那一块比整页对话框小，正文还看得见。
 * 内容与 [LookupCardDialog] 同一份，只是标题跟着铺到正文上面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookupBottomSheet(result: LookupResult, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            LookupTitle(result)
            Spacer(Modifier.height(8.dp))
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                LookupDetails(result)
            }
        }
    }
}

@Composable
private fun LookupTitle(result: LookupResult) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(result.query, style = MaterialTheme.typography.titleLarge)
        if (result.phonetic.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(result.phonetic, color = ImmerlexColors.Meta)
        }
    }
}

@Composable
private fun LookupDetails(result: LookupResult) {
    if (!result.found) {
        Text(stringResource(R.string.lookup_not_found, result.query), color = ImmerlexColors.Meta)
        return
    }
    if (result.translation.isNotEmpty()) {
        Text(result.translation)
        Spacer(Modifier.height(8.dp))
    }
    if (result.definition.isNotEmpty()) {
        Text(
            result.definition,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
    }
    if (result.example.isNotEmpty()) {
        Text(result.example, style = MaterialTheme.typography.bodyMedium)
        if (result.exampleZh.isNotEmpty()) {
            Text(result.exampleZh, style = MaterialTheme.typography.bodyMedium, color = ImmerlexColors.Meta)
        }
        Spacer(Modifier.height(8.dp))
    }
    if (result.collocations.isNotEmpty()) {
        Text(
            stringResource(
                R.string.bank_dict_collocations,
                result.collocations.joinToString(" · ") { it.en },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = ImmerlexColors.Meta,
        )
        Spacer(Modifier.height(8.dp))
    }
    if (result.confusables.isNotEmpty()) {
        Text(
            stringResource(
                R.string.bank_dict_confusables,
                result.confusables.joinToString(" · ") { it.word },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = ImmerlexColors.Meta,
        )
    }
}
