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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.capsule

/** 「我的」：战绩 / 统计 / 词库 / 设置各一行，行上只说一句摘要。 */
@Composable
fun MeScreen(
    vm: MeViewModel,
    onOpenStats: () -> Unit,
    onOpenInsight: () -> Unit,
    onOpenBank: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.tab_me),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        val lastBackup = state.lastBackupSec
        MeRow(
            title = stringResource(R.string.me_sync),
            summary = when {
                state.loading -> "—"
                lastBackup == null -> stringResource(R.string.me_sync_never)
                state.lastBackupOk -> stringResource(
                    R.string.me_sync_last,
                    SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(lastBackup * 1000L)),
                )

                else -> stringResource(R.string.me_sync_failed)
            },
            onClick = onOpenSettings,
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
