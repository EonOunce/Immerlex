package com.immerlex.feature.me

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.restartApp
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.backupIssueLabel
import com.immerlex.app.ui.capsule
import com.immerlex.app.ui.downloadWarning
import com.immerlex.app.ui.kiloBytesOf
import com.immerlex.app.ui.textFor
import com.immerlex.core.backup.BackupNaming
import com.immerlex.core.backup.RemoteFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 同步那一格：一行状态、四颗键。上传永远安全；下载先列云端文件再确认，导进导出不联网。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncCard(
    state: MeUi,
    onUpload: () -> Unit,
    onDownload: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    val lastBackup = state.lastBackupSec
    val idle = !state.syncing && !state.busyFile
    Column(
        modifier = Modifier.fillMaxWidth().capsule().padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                stringResource(R.string.me_sync),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                when {
                    state.loading -> "—"
                    lastBackup == null -> stringResource(R.string.me_sync_never)
                    state.lastBackupOk -> stringResource(
                        R.string.me_sync_last,
                        SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(lastBackup * 1000L)),
                    )

                    else -> stringResource(R.string.me_sync_failed)
                },
                style = MaterialTheme.typography.bodySmall,
                color = ImmerlexColors.Meta,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillChip(
                text = stringResource(if (state.syncing) R.string.me_sync_uploading else R.string.me_sync_upload),
                onClick = onUpload,
                enabled = idle,
            )
            PillChip(
                text = stringResource(if (state.syncing) R.string.me_sync_listing else R.string.me_sync_download),
                onClick = onDownload,
                enabled = idle,
            )
            PillChip(
                text = stringResource(R.string.me_export_file),
                onClick = onExport,
                enabled = idle,
            )
            PillChip(
                text = stringResource(R.string.me_import_file),
                onClick = onImport,
                enabled = idle,
            )
        }
    }
}

@Composable
fun SyncDialogs(state: MeUi, vm: MeViewModel) {
    val context = LocalContext.current
    if (state.pickerOpen) {
        AlertDialog(
            onDismissRequest = vm::closePicker,
            title = { Text(stringResource(R.string.backup_pick_title)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    state.remote.forEach { file ->
                        TextButton(onClick = { vm.pick(file.name) }, modifier = Modifier.fillMaxWidth()) {
                            Text(cloudRowLabel(file))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = vm::closePicker) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    state.pending?.let { target ->
        val warning = downloadWarning(target.verdict)
        if (warning == null) {
            AlertDialog(
                onDismissRequest = vm::cancelPending,
                title = { Text(stringResource(R.string.backup_confirm_title)) },
                text = { Text(stringResource(R.string.backup_confirm_body)) },
                confirmButton = {
                    Button(onClick = { vm.restore() }) { Text(stringResource(R.string.backup_action_restore)) }
                },
                dismissButton = {
                    TextButton(onClick = vm::cancelPending) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        } else {
            AlertDialog(
                onDismissRequest = vm::cancelPending,
                title = { Text(stringResource(R.string.backup_conflict_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(context.textFor(warning))
                        Text(stringResource(R.string.backup_confirm_body))
                    }
                },
                confirmButton = {
                    Button(onClick = vm::uploadFirst) { Text(stringResource(R.string.backup_action_upload_first)) }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { vm.restore() }) {
                            Text(stringResource(R.string.backup_action_download_anyway))
                        }
                        TextButton(onClick = vm::cancelPending) { Text(stringResource(R.string.action_cancel)) }
                    }
                },
            )
        }
    }

    state.importPending?.let { target ->
        val warning = downloadWarning(target.verdict)
        val counts = stringResource(R.string.me_import_counts, target.words, target.chapters, target.reviews)
        if (warning == null) {
            AlertDialog(
                onDismissRequest = vm::cancelImport,
                title = { Text(stringResource(R.string.me_import_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(counts)
                        Text(stringResource(R.string.backup_confirm_body))
                    }
                },
                confirmButton = {
                    Button(onClick = { vm.confirmImport() }) { Text(stringResource(R.string.me_import_action)) }
                },
                dismissButton = {
                    TextButton(onClick = vm::cancelImport) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        } else {
            AlertDialog(
                onDismissRequest = vm::cancelImport,
                title = { Text(stringResource(R.string.backup_conflict_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(counts)
                        Text(context.textFor(warning))
                        Text(stringResource(R.string.backup_confirm_body))
                    }
                },
                confirmButton = {
                    // 没配网盘时"先留一份"只能是导出一份到文件；导完这份文件的来历照样对得上。
                    Button(
                        onClick = {
                            if (state.cloudConfigured) vm.uploadFirstForImport() else vm.exportFirstForImport()
                        },
                    ) {
                        Text(
                            stringResource(
                                if (state.cloudConfigured) R.string.backup_action_upload_first else R.string.me_export_first,
                            ),
                        )
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { vm.confirmImport() }) {
                            Text(stringResource(R.string.me_import_action))
                        }
                        TextButton(onClick = vm::cancelImport) { Text(stringResource(R.string.action_cancel)) }
                    }
                },
            )
        }
    }

    if (state.refusedIssues.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = vm::dismissRefused,
            title = { Text(stringResource(R.string.backup_refused)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.refusedIssues.forEach { Text(stringResource(backupIssueLabel(it.kind), it.detail)) }
                }
            },
            confirmButton = {
                TextButton(onClick = vm::dismissRefused) { Text(stringResource(R.string.action_close)) }
            },
        )
    }

    state.restartDetail?.let { detail ->
        AlertDialog(
            onDismissRequest = {},
            title = {
                Text(
                    stringResource(
                        if (detail.isEmpty()) R.string.backup_restart_title else R.string.backup_restart_broken_title,
                    ),
                )
            },
            text = {
                Text(
                    if (detail.isEmpty()) {
                        stringResource(R.string.backup_restart_body)
                    } else {
                        stringResource(R.string.backup_restart_broken, detail)
                    },
                )
            },
            confirmButton = {
                Button(onClick = { context.restartApp() }) { Text(stringResource(R.string.backup_restart_action)) }
            },
        )
    }
}

@Composable
private fun cloudRowLabel(file: RemoteFile): String {
    val kb = kiloBytesOf(file.sizeBytes)
    val key = BackupNaming.keyOf(file.name)
    return when {
        key == null -> stringResource(R.string.backup_file_row, file.name, kb)
        key.isLegacy -> stringResource(R.string.backup_row_legacy, key.day.toString(), kb)
        else -> stringResource(R.string.backup_row_stamped, key.day.toString(), key.hourMinute, key.device, kb)
    }
}
