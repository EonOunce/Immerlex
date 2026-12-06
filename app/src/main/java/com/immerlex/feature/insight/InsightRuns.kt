package com.immerlex.feature.insight

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.capsule
import com.immerlex.app.ui.signed
import com.immerlex.core.quiz.QuizMode
import com.immerlex.core.quiz.QuizRun
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** 最近测验从战绩页搬到这里：它是"这段时间练得怎么样"，不是段位。 */
@Composable
internal fun RecentRunsCard(runs: List<QuizRun>, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .capsule()
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.stats_runs_title),
            style = MaterialTheme.typography.labelLarge,
            color = ImmerlexColors.Body,
        )
        runs.forEach { run ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(modeLabel(run.mode)),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        formatted(run.finishedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = ImmerlexColors.Meta,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("${run.correct}/${run.asked}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.stats_run_rate, accuracy(run)),
                        style = MaterialTheme.typography.labelSmall,
                        color = ImmerlexColors.Meta,
                    )
                    run.peakChange?.let {
                        Text(
                            stringResource(R.string.stats_run_peak, signed(it)),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (it < 0) ImmerlexColors.Rust else ImmerlexColors.Meta,
                        )
                    }
                }
            }
        }
    }
}

@StringRes
private fun modeLabel(mode: QuizMode): Int = when (mode) {
    QuizMode.DUE -> R.string.quiz_mode_due
    QuizMode.REVIEW -> R.string.quiz_mode_review
    QuizMode.EARLY -> R.string.quiz_mode_early
    QuizMode.TRICKY -> R.string.quiz_mode_tricky
    QuizMode.NEMESIS -> R.string.quiz_mode_nemesis
    QuizMode.MATCH -> R.string.quiz_mode_match
}

private fun accuracy(run: QuizRun): Int =
    if (run.asked <= 0) 0 else (100.0 * run.correct / run.asked).roundToInt()

private fun formatted(instant: Instant): String = instant
    .atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA))
