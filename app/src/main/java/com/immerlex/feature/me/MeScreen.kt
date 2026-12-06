package com.immerlex.feature.me

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.restartApp
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.RootHandledInsets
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

/** 「我的」：同步两颗键 + 战绩 / 统计 / 词库 / 设置各一行，行上只说一句摘要。 */
@Composable
fun MeScreen(
    vm: MeViewModel,
    onOpenStats: () -> Unit,
    onOpenInsight: () -> Unit,
    onOpenBank: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(context.textFor(it)) }
    }

    SyncDialogs(state, vm)

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = RootHandledInsets) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.tab_me),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            SyncCard(state, vm)
            MeRow(
                title = stringResource(R.string.me_stats),
                summary = stringResource(R.string.me_stats_summary),
                onClick = onOpenStats,
            )
            MeRow(
                title = stringResource(R.string.me_insight),
                summary = stringResource(R.string.me_insight_summary),
                onClick = onOpenInsight,
            )
            MeRow(
                title = stringResource(R.string.me_bank),
                summary = if (state.loading) {
                    "—"
                } else {
                    stringResource(R.string.me_bank_summary, state.total, state.newWords, state.due)
                },
                onClick = onOpenBank,
            )
            MeRow(
                title = stringResource(R.string.me_settings),
                summary = stringResource(R.string.me_settings_summary),
                onClick = onOpenSettings,
            )
        }
    }
}

/** 同步那一格：一行状态、两颗键。上传永远安全；下载先列云端文件再确认。 */
@Composable
private fun SyncCard(state: MeUi, vm: MeViewModel) {
    val lastBackup = state.lastBackupSec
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillChip(
                text = stringResource(if (state.syncing) R.string.me_sync_uploading else R.string.me_sync_upload),
                onClick = vm::uploadNow,
                enabled = !state.syncing,
            )
            PillChip(
                text = stringResource(if (state.syncing) R.string.me_sync_listing else R.string.me_sync_download),
                onClick = vm::openDownload,
                enabled = !state.syncing,
            )
        }
    }
}

@Composable
private fun MeRow(title: String, summary: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .capsule()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = ImmerlexColors.Meta)
        }
        Spacer(Modifier.size(8.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = ImmerlexColors.Meta,
        )
    }
}

@Composable
private fun SyncDialogs(state: MeUi, vm: MeViewModel) {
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