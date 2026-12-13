package com.immerlex.feature.me

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.RootHandledInsets
import com.immerlex.app.ui.capsule
import com.immerlex.app.ui.textFor

/** 「我的」：同步四颗键 + 战绩 / 统计 / 词库 / 设置各一行，行上只说一句摘要。 */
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
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(context.textFor(it)) }
    }
    ExportToFileEffect(state, vm, snackbar, scope)
    val importFromFile = rememberImportFromFile(vm, snackbar, scope)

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
            SyncCard(
                state = state,
                onUpload = vm::uploadNow,
                onDownload = vm::openDownload,
                onExport = vm::beginExport,
                onImport = importFromFile,
            )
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
