package com.immerlex.feature.sentence

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors

/**
 * 另外两条导入路：粘正文、给网址。这里只收字，切句与写库都在 core 那一份 `CorpusImporter` 里。
 * Guardian 那一路自己一张两步对话框（`CorpusGuardian.kt`）。
 */
@Composable
internal fun TextImportDialog(
    title: String,
    body: String,
    busy: Boolean,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.corpus_text_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { onTitleChange(it.take(MAX_TITLE)) },
                    singleLine = true,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.corpus_title_hint)) },
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = body,
                    onValueChange = { onBodyChange(it.take(MAX_BODY)) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    minLines = 6,
                    maxLines = 10,
                    label = { Text(stringResource(R.string.corpus_body_hint)) },
                )
                TextButton(onClick = onPickFile, enabled = !busy) {
                    Text(stringResource(R.string.corpus_from_file))
                }
            }
        },
        confirmButton = {
            Button(onClick = onSubmit, enabled = body.isNotBlank() && !busy) {
                Text(stringResource(if (busy) R.string.corpus_importing else R.string.corpus_action_import))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
internal fun UrlImportDialog(
    url: String,
    busy: Boolean,
    onChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.corpus_url_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { onChange(it.take(MAX_URL).trim()) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.corpus_url_hint)) },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.corpus_url_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = ImmerlexColors.Meta,
                )
            }
        },
        confirmButton = {
            Button(onClick = onSubmit, enabled = url.isNotBlank() && !busy) {
                Text(stringResource(if (busy) R.string.corpus_importing else R.string.corpus_action_import))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private const val MAX_TITLE = 200
private const val MAX_URL = 2_000

/** 一篇外刊万字也就两三万字符；再长的粘贴多半是把整本书倒进来了。 */
internal const val MAX_BODY = 120_000
