package com.immerlex.feature.insight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.LocalAccent
import com.immerlex.core.schedule.HeatDay
import com.immerlex.core.schedule.TrendDay

/** 统计页的"近况"卡：13 张竖纸条是热力图，下面那条平滑线是近 30 天。 */
@Composable
internal fun RecentCard(days: List<HeatDay>, trend: List<TrendDay>) {
    val accent = LocalAccent.current
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(R.string.insight_recent_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            HeatStrips(days = days, accent = accent, modifier = Modifier.fillMaxWidth().height(72.dp))
            TrendLine(days = trend, accent = accent, modifier = Modifier.fillMaxWidth().height(52.dp))
        }
    }
}

/**
 * 每日英文阅读量：最近 30 天一天一根柱，右端那根是今天。
 * 一根都没有的时候整块换成一句话，不画一排空柱让人以为图坏了。
 */
@Composable
internal fun DailyReadingCard(bars: List<Int>, todayWords: Int) {
    val accent = LocalAccent.current
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
                Text(
                    stringResource(R.string.insight_daily_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.insight_today_read, todayWords),
                    style = MaterialTheme.typography.labelMedium,
                    color = ImmerlexColors.Meta,
                )
            }
            if (bars.none { it > 0 }) {
                Text(
                    stringResource(R.string.insight_daily_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = ImmerlexColors.Meta,
                )
            } else {
                DailyBars(bars = bars, accent = accent, modifier = Modifier.fillMaxWidth().height(76.dp))
            }
        }
    }
}

@Composable
private fun DailyBars(bars: List<Int>, accent: Color, modifier: Modifier = Modifier) {
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier) {
        if (bars.isEmpty()) return@Canvas
        val max = bars.max()
        val gap = 3.dp.toPx()
        val slot = size.width / bars.size
        val width = (slot - gap).coerceAtLeast(1f)
        val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        bars.forEachIndexed { index, words ->
            // 没读的那天留一条矮底线，好数出这 30 天是哪些天读了。
            val ratio = if (words == 0 || max == 0) 0f else words.toFloat() / max
            val barHeight = (size.height * ratio).coerceAtLeast(if (words == 0) 2.dp.toPx() else 4.dp.toPx())
            val color = when {
                words == 0 -> emptyColor
                index == bars.lastIndex -> accent
                else -> accent.copy(alpha = 0.55f)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(index * slot + gap / 2f, size.height - barHeight),
                size = Size(width, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun HeatStrips(days: List<HeatDay>, accent: Color, modifier: Modifier = Modifier) {
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        days.chunked(7).forEach { week ->
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                week.forEach { day ->
                    val color = if (day.level == 0) empty else accent.copy(alpha = 0.25f + 0.19f * day.level)
                    Box(Modifier.fillMaxWidth().weight(1f).background(color, RoundedCornerShape(2.dp)))
                }
                repeat(7 - week.size) {
                    Spacer(Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TrendLine(days: List<TrendDay>, accent: Color, modifier: Modifier = Modifier) {
    val hole = MaterialTheme.colorScheme.surfaceContainer
    Canvas(modifier) {
        if (days.size < 2) return@Canvas
        val max = days.maxOfOrNull { it.words } ?: 0
        val floor = size.height - 1.dp.toPx()
        val step = size.width / (days.size - 1)
        val points = days.mapIndexed { index, day ->
            val ratio = if (max == 0) 0.4f else day.words.toFloat() / max
            Offset(index * step, floor - (floor - 5.dp.toPx()) * ratio)
        }
        val curve = smoothPath(points)
        drawPath(path = fillUnder(curve, points, floor), brush = Brush.verticalGradient(
            colors = listOf(accent.copy(alpha = 0.24f), accent.copy(alpha = 0.02f)),
            startY = 0f,
            endY = size.height,
        ))
        drawPath(curve, color = accent, style = Stroke(width = 1.6.dp.toPx()))
        val today = points.last()
        drawCircle(color = accent, radius = 3.6.dp.toPx(), center = today)
        drawCircle(color = hole, radius = 1.5.dp.toPx(), center = today)
    }
}

private fun smoothPath(points: List<Offset>): Path {
    val path = Path()
    path.moveTo(points.first().x, points.first().y)
    for (i in 0 until points.size - 1) {
        val p0 = points.getOrElse(i - 1) { points.first() }
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = points.getOrElse(i + 2) { points.last() }
        path.cubicTo(
            p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f,
            p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f,
            p2.x, p2.y,
        )
    }
    return path
}

private fun fillUnder(curve: Path, points: List<Offset>, bottom: Float): Path = Path().apply {
    addPath(curve)
    lineTo(points.last().x, bottom)
    lineTo(points.first().x, bottom)
    close()
}
