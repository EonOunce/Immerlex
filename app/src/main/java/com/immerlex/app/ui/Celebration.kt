package com.immerlex.app.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Movie
import android.graphics.Paint
import android.view.View
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.immerlex.app.R
import com.immerlex.core.reward.StreakMath
import java.io.File
import kotlin.math.max

/** 系统把动画关掉时整段跳过：该出现的章还是会出现，只是不再动。 */
fun motionEnabled(): Boolean = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)

/** 结果页的大数字：从 0 数到目标值；动画关掉时直接给结果。 */
@Composable
fun CountUp(
    value: Int,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontSize: Int = 72,
    lineHeight: Int = 68,
) {
    val animated by animateIntAsState(
        targetValue = if (motionEnabled()) value else value,
        animationSpec = if (motionEnabled()) tween(520, easing = FastOutSlowInEasing) else tween(0),
        label = "countUp",
    )
    val shown = if (motionEnabled()) animated else value
    Text(
        shown.toString(),
        modifier = modifier,
        fontSize = fontSize.sp,
        lineHeight = lineHeight.sp,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Black,
        color = color,
    )
}

/** 一枚盖下去的章：出现时从 1.12 缩回 1，颜色用当前文字色。 */
@Composable
fun Stamp(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    angle: Float = -6f,
) {
    val appear by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(if (motionEnabled()) 260 else 0, easing = FastOutSlowInEasing),
        label = "stamp",
    )
    Box(
        modifier = modifier
            .scale(if (motionEnabled()) 1.12f - 0.12f * appear else 1f)
            .rotate(angle)
            .border(2.dp, color.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, color = color.copy(alpha = 0.82f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

/** 连对胶囊：3 连起出现，每满 5 连轻跳一次。 */
@Composable
fun ComboChip(streak: Int, modifier: Modifier = Modifier) {
    if (streak < 3) return
    val pulse by animateFloatAsState(
        targetValue = if (streak % StreakMath.EVERY == 0) 1.08f else 1f,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "comboPulse",
    )
    Row(
        modifier = modifier
            .scale(if (motionEnabled()) pulse else 1f)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(R.string.celebration_combo, streak),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        if (streak % StreakMath.EVERY == 0) {
            Text(stringResource(R.string.celebration_fish_mark), style = MaterialTheme.typography.labelSmall, color = ImmerlexColors.Meta)
        }
    }
}

/** 奖励那一行：只在真的到账时出现。 */
@Composable
fun FishRewardLine(fish: Int, modifier: Modifier = Modifier) {
    if (fish <= 0) return
    Text(
        stringResource(R.string.celebration_fish_reward, fish),
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
    )
}

/** 全屏里程碑：一张纸卡、一枚大印章、一行奖励；1.5 秒后自己走，也可以点掉。 */
@Composable
fun MilestoneCelebration(
    node: Int,
    fish: Int,
    cardGranted: Boolean,
    castName: String?,
    castPath: String?,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(node) { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    LaunchedEffect(node) {
        kotlinx.coroutines.delay(if (motionEnabled()) 1600 else 2400)
        onDismiss()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 32.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(ImmerlexColors.Paper)
                    .padding(horizontal = 28.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.celebration_milestone_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = ImmerlexColors.Ink.copy(alpha = 0.6f),
                )
                Text(
                    stringResource(R.string.celebration_days, node),
                    fontSize = 56.sp,
                    lineHeight = 60.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Black,
                    color = ImmerlexColors.Ink,
                )
                Stamp(stringResource(R.string.celebration_seal, node), color = ImmerlexColors.Ink)
                val reward = when {
                    cardGranted -> stringResource(R.string.celebration_card_reward)
                    fish > 0 -> stringResource(R.string.celebration_fish_reward, fish)
                    else -> ""
                }
                if (reward.isNotEmpty()) {
                    Text(reward, style = MaterialTheme.typography.bodyMedium, color = ImmerlexColors.Ink.copy(alpha = 0.78f))
                }
                CastCameo(castName, castPath)
            }
    }
}

/** 客串位：有室友就放它表情的第一帧，没有就放一枚干笔圆环，绝不留一块空白。 */
@Composable
private fun CastCameo(name: String?, path: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (path != null && File(path).exists()) {
            GifFirstFrame(path = path, size = 64.dp)
        } else {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .border(2.dp, ImmerlexColors.Ink.copy(alpha = 0.35f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("·", color = ImmerlexColors.Ink.copy(alpha = 0.45f))
            }
        }
        if (!name.isNullOrBlank()) {
            Text(name, style = MaterialTheme.typography.bodySmall, color = ImmerlexColors.Ink.copy(alpha = 0.55f))
        }
    }
}

/** 表情文件的第一帧：不解码整段动画，只画第 0 毫秒。 */
@Composable
private fun GifFirstFrame(path: String, size: Dp) {
    AndroidView(
        modifier = Modifier.size(size).clip(CircleShape),
        factory = { context ->
            object : View(context) {
                private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                private val movie: Movie? = runCatching { Movie.decodeFile(path) }.getOrNull()

                init {
                    // Movie 只能画在软件画布上；这里一帧就够，不为它单开渲染路径。
                    setLayerType(LAYER_TYPE_SOFTWARE, null)
                }

                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    val m = movie ?: return
                    val scale = minOf(width.toFloat() / m.width(), height.toFloat() / m.height())
                    val dx = (width - m.width() * scale) / 2f
                    val dy = (height - m.height() * scale) / 2f
                    canvas.save()
                    canvas.translate(dx, dy)
                    canvas.scale(scale, scale)
                    m.setTime(0)
                    m.draw(canvas, 0f, 0f, paint)
                    canvas.restore()
                }
            }
        },
    )
}