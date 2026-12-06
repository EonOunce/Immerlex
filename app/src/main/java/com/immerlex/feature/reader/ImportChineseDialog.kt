package com.immerlex.feature.reader

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 导入一篇中文：贴正文或从 txt 读。嵌词交给 [com.immerlex.core.embed.ChineseEmbedder]，
 * 原文一个字都不改、词只插在句子之间；没配 key 也能用（本地均分插入）。
 */
@Composable
fun ImportChineseDialog(
    importing: Boolean,
    onDismiss: () -> Unit,
    onImport: (title: String, text: String) -> Unit,
    onImportBook: (fileName: String, bytes: ByteArray) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var reading by rememberSaveable { mutableStateOf(false) }
    var readingBook by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            reading = true
            scope.launch {
                body = withContext(Dispatchers.IO) { readText(context, uri, MAX_FILE_CHARS) }
                reading = false
            }
        }
    }
    val bookPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            readingBook = true
            scope.launch {
                val payload = withContext(Dispatchers.IO) {
                    val name = displayName(context, uri)
                    val bytes = readBytes(context, uri, MAX_BOOK_BYTES)
                    name to bytes
                }
                readingBook = false
                payload.second?.let { onImportBook(payload.first, it) }
            }
        }
    }

    val busy = importing || reading || readingBook
    AlertDialog(
        onDismissRequest = { if (!importing) onDismiss() },
        title = { Text(stringResource(R.string.desk_import)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(MAX_TITLE) },
                    label = { Text(stringResource(R.string.desk_import_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text(stringResource(R.string.desk_import_text)) },
                    minLines = 5,
                    maxLines = 9,
                    enabled = !importing,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !busy, onClick = { picker.launch(arrayOf("text/plain")) }) {
                        Text(stringResource(R.string.desk_import_file))
                    }
                    TextButton(enabled = !busy, onClick = { bookPicker.launch(BOOK_MIME) }) {
                        Text(stringResource(R.string.desk_book_pick))
                    }
                    if (busy) {
                        Text(
                            stringResource(R.string.desk_import_busy),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }
                Text(
                    stringResource(R.string.desk_import_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && body.isNotBlank(),
                onClick = {
                    val name = title.trim().ifBlank { context.getString(R.string.desk_import_untitled) }
                    onImport(name, body)
                },
            ) { Text(stringResource(R.string.desk_import_go)) }
        },
        dismissButton = {
            TextButton(enabled = !importing, onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** 只读上限用于防止一个超大文件把内存撑爆；正文太长时由嵌词那一步照实说「太长」。 */
private fun readText(context: Context, uri: Uri, limit: Int): String = runCatching {
    val builder = StringBuilder()
    context.contentResolver.openInputStream(uri)?.use { input ->
        val reader = input.bufferedReader()
        val buffer = CharArray(8192)
        while (builder.length < limit) {
            val read = reader.read(buffer)
            if (read <= 0) break
            builder.append(buffer, 0, minOf(read, limit - builder.length))
        }
    }
    builder.toString()
}.getOrDefault("")

private fun displayName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) return cursor.getString(0) }
    }
    return uri.lastPathSegment.orEmpty().ifBlank { "book" }
}

/** 只读上限防止一个超大文件把内存撑爆；再多就照实拒绝。 */
private fun readBytes(context: Context, uri: Uri, limit: Int): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n <= 0) break
            if (out.size() + n > limit) return null
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }
}.getOrNull()

private val BOOK_MIME = arrayOf(
    "text/plain",
    "application/epub+zip",
    "application/vnd.amazon.ebook",
    "application/x-mobipocket-ebook",
    "application/octet-stream",
)
private const val MAX_TITLE = 20
private const val MAX_FILE_CHARS = 60_000
private const val MAX_BOOK_BYTES = 40 * 1024 * 1024
