package com.immerlex.feature.insight

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.capsule

/** 统计页：阅读量在上、学习近况在下。数字都是回到这一页时现读的。 */
@Composable
fun InsightScreen(vm: InsightViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(R.string.insight_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard(
                label = stringResource(R.string.insight_read_articles),
                value = state.readArticles,
                loading = state.loading,
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                label = stringResource(R.string.insight_read_words),
                value = state.readWords,
                loading = state.loading,
                modifier = Modifier.weight(1f),
            )
        }
        LearnedCard(learned = state.learnedWords, mastered = state.masteredWords, loading = state.loading)
        DailyReadingCard(bars = state.dailyBars, todayWords = state.todayWords)
        RecentCard(days = state.heat, trend = state.trend)
        if (state.runs.isNotEmpty()) {
            RecentRunsCard(runs = state.runs)
        }
    }
}

@Composable
private fun LearnedCard(learned: Int, mastered: Int, loading: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().capsule().padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.insight_learned), style = MaterialTheme.typography.labelLarge, color = ImmerlexColors.Body)
        Text(
            if (loading) "—" else learned.toString(),
            fontSize = 34.sp,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!loading) {
            Text(
                stringResource(R.string.insight_mastered, mastered),
                style = MaterialTheme.typography.bodySmall,
                color = ImmerlexColors.Meta,
            )
        }
    }
}

@Composable
private fun MetricCard(label: String, value: Int, loading: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .capsule()
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = ImmerlexColors.Body,
        )
        Text(
            if (loading) "—" else value.toString(),
            fontSize = 34.sp,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
