package com.immerlex.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.AccentSwatches
import com.immerlex.app.ui.FishIcon
import com.immerlex.app.ui.CountUp
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.MilestoneCelebration
import com.immerlex.app.ui.Stamp
import com.immerlex.app.ui.LocalAccent
import com.immerlex.app.ui.LocalAppearance
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.capsule
import java.time.LocalDate

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onStartReading: () -> Unit,
    onStartQuiz: () -> Unit,
    onStartReview: () -> Unit,
    onStartEarly: () -> Unit,
    onStartTricky: () -> Unit,
    onStartMatch: () -> Unit,
    onStartSentence: () -> Unit,
    onOpenRoom: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val accent = LocalAccent.current
    val appearance = LocalAppearance.current
    var showShare by rememberSaveable { mutableStateOf(false) }
    // 阅读页打完分回到这一栏，数字必须跟着重算，否则"今日完成"会停在进来时的值。
    LaunchedEffect(Unit) { vm.refresh() }

    Box(Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            AccentSwatches(selected = appearance.accent, onPick = vm::setAccent, size = 22.dp)
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = { showShare = true }, enabled = !state.loading) {
                Icon(painterResource(R.drawable.ic_share), contentDescription = stringResource(R.string.home_share))
            }
        }

        HeroCard(state, accent, onStartReading)

        QuizEntries(
            state = state,
            onStartQuiz = onStartQuiz,
            onStartReview = onStartReview,
            onStartEarly = onStartEarly,
            onStartMatch = onStartMatch,
            onStartSentence = onStartSentence,
        )

        if (state.momentStreak >= 3 && state.roomMet) {
            RoomMomentLine(state.momentStreak, onDone = vm::dismissMoment)
        }
        RoommateNote(state, onOpenRoom)

        SmallStatLine(state)

        MakeupLine(state = state, onUseCard = vm::useMakeupCard)

        TrickyEntry(state, onStartTricky)
    }

    if (showShare) {
        ShareReportDialog(state = state, onDismiss = { showShare = false })
    }
    if (state.milestoneNode > 0) {
        MilestoneCelebration(
            node = state.milestoneNode,
            fish = state.milestoneFish,
            cardGranted = state.milestoneCard,
            castName = state.roomName.takeIf { state.roomMet },
            castPath = state.roomAvatarPath,
            onDismiss = vm::dismissMilestone,
        )
    }
    }
}

/** 答完一组回到今日页：室友便签上方多一行它刚说的话，八秒后自己走。 */
@Composable
private fun RoomMomentLine(streak: Int, onDone: () -> Unit) {
    LaunchedEffect(streak) {
        kotlinx.coroutines.delay(8000)
        onDone()
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Text(
            stringResource(R.string.home_room_streak_line, streak),
            modifier = Modifier
                .widthIn(max = 280.dp)
                .capsule(radius = 12.dp)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Serif,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 整页唯一的主角：一个铺满主色的大圆角块，只回答"今天到期几个词、从哪开始"。
 * 连续天数做成压在右上角的圆形印章，探出去半截——它靠叠压成为第二层，而不是另起一张卡。
 * 卡片恒为亮主色，所以上面的字与药丸一律用固定墨色，深浅色都不跟主题走。
 */
@Composable
private fun HeroCard(state: HomeState, accent: Color, onStartReading: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(6.dp, RoundedCornerShape(30.dp))
                .clip(RoundedCornerShape(30.dp))
                .background(accent)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.home_due),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = ImmerlexColors.Ink.copy(alpha = 0.72f),
                )
                // 连续章压在右上角，这枚「清零」章让开那 74dp，两块不叠。
                if (!state.loading && state.due == 0 && state.done > 0) {
                    Stamp(
                        stringResource(R.string.home_hero_cleared),
                        modifier = Modifier.padding(end = 74.dp),
                        color = ImmerlexColors.Ink,
                        angle = -8f,
                    )
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                if (state.loading) {
                    Text(
                        "—",
                        fontSize = 72.sp,
                        lineHeight = 68.sp,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Black,
                        color = ImmerlexColors.Ink,
                        modifier = Modifier.alignByBaseline(),
                    )
                } else {
                    CountUp(
                        value = state.due,
                        color = ImmerlexColors.Ink,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
                Text(
                    stringResource(R.string.home_hero_unit),
                    fontSize = 24.sp,
                    color = ImmerlexColors.Ink.copy(alpha = 0.8f),
                    modifier = Modifier.padding(start = 8.dp).alignByBaseline(),
                )
            }
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(ImmerlexColors.Ink)
                    .clickable(enabled = !state.loading, onClick = onStartReading)
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(
                        when {
                            state.loading -> R.string.home_loading
                            !state.hasChapter -> R.string.home_start_first
                            else -> R.string.home_hero_start
                        },
                    ) + "  →",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = ImmerlexColors.Paper,
                )
            }
        }
        StreakStamp(state.streak, Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp))
    }
}

@Composable
private fun StreakStamp(streak: Int, modifier: Modifier = Modifier) {
    val days = stringResource(R.string.home_streak_days, streak)
    Column(
        modifier = modifier
            .rotate(8f)
            .size(74.dp)
            .shadow(4.dp, CircleShape)
            .clip(CircleShape)
            .background(ImmerlexColors.Paper),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(days, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.home_streak_unit),
            style = MaterialTheme.typography.labelSmall,
            color = ImmerlexColors.Meta,
        )
    }
}

/**
 * 今日页的测验入口。
 * 首测与补测是一对略歪、彼此叠靠的白卡——它们是同一天里连着发生的两件事；
 * 连连看考的是首测那一批词，紧跟在这对卡后面，玩的还是同一批词；
 * 提前复习自成一张横卡，它测的根本不是今天到期的词；
 * 易错练习压到整页最底下，隔开一整行，它是"今天还想再多练一点"时才点的东西，
 * 挨着主入口只会被误触。
 */
@Composable
private fun QuizEntries(
    state: HomeState,
    onStartQuiz: () -> Unit,
    onStartReview: () -> Unit,
    onStartEarly: () -> Unit,
    onStartMatch: () -> Unit,
    onStartSentence: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy((-14).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).rotate(-1.4f)) {
                EntryCard(
                    label = stringResource(R.string.home_quiz_card),
                    value = when {
                        state.quizResumable -> stringResource(R.string.home_quiz_card_resume)
                        state.quizCount > 0 -> stringResource(R.string.home_quiz_card_count, state.quizCount)
                        else -> stringResource(R.string.home_quiz_card_empty)
                    },
                    dot = MaterialTheme.colorScheme.primary,
                    enabled = !state.loading && (state.quizCount > 0 || state.quizResumable),
                    onClick = onStartQuiz,
                )
            }
            Box(Modifier.weight(1f).rotate(1.4f)) {
                EntryCard(
                    label = stringResource(R.string.home_review_card),
                    value = when {
                        state.reviewResumable -> stringResource(R.string.home_review_card_resume)
                        state.reviewCount > 0 -> stringResource(R.string.home_review_card_count, state.reviewCount)
                        else -> stringResource(R.string.home_review_card_empty)
                    },
                    dot = ImmerlexColors.Rust,
                    enabled = !state.loading && (state.reviewCount > 0 || state.reviewResumable),
                    onClick = onStartReview,
                )
            }
        }
        EntryCard(
            label = stringResource(R.string.home_match_card),
            value = if (state.matchPairs > 0) {
                stringResource(R.string.home_match_card_count, state.matchPairs)
            } else {
                stringResource(R.string.home_match_card_empty)
            },
            dot = ImmerlexColors.Rust,
            enabled = !state.loading && state.matchPairs > 0,
            onClick = onStartMatch,
        )
        EntryCard(
            label = stringResource(R.string.home_early_card),
            value = if (state.earlyCount > 0) stringResource(R.string.home_early_card_count, state.earlyCount) else stringResource(R.string.home_early_card_none),
            dot = MaterialTheme.colorScheme.primary,
            enabled = !state.loading && state.earlyCount > 0,
            onClick = onStartEarly,
        )
        // 长难句永远可点：语料还没导入时进去看的是空态说明，而不是一张按不动的卡。
        // 卡片数字与练习入口同一把尺：读过的不够一组就写「先读一篇」，不报一个点进去会被拦下的数。
        EntryCard(
            label = stringResource(R.string.home_sentence_card),
            value = when {
                state.sentenceNeedsReading -> stringResource(R.string.home_sentence_card_read_first)
                state.sentenceFinished -> stringResource(R.string.home_sentence_card_finished)
                state.sentencePlayable > 0 ->
                    stringResource(R.string.home_sentence_card_count, state.sentencePlayable)
                else -> stringResource(R.string.home_sentence_card_none)
            },
            dot = ImmerlexColors.Rust,
            enabled = !state.loading,
            onClick = onStartSentence,
        )
    }
}

/** 一个都没标的时候整块不出现，包括隔开它的那一整行空白。 */
@Composable
private fun TrickyEntry(state: HomeState, onStartTricky: () -> Unit) {
    if (state.trickyCount <= 0) return
    Spacer(Modifier.height(26.dp))
    EntryCard(
        label = stringResource(R.string.home_tricky_card),
        value = stringResource(R.string.home_tricky_card_count, state.trickyCount),
        dot = ImmerlexColors.Rust,
        enabled = true,
        onClick = onStartTricky,
    )
}

@Composable
private fun EntryCard(
    label: String,
    value: String,
    dot: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .capsule()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (enabled) dot else ImmerlexColors.Line))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (enabled) ImmerlexColors.Body else ImmerlexColors.Meta)
        }
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else ImmerlexColors.Meta,
        )
    }
}

/** 室友是一张贴在角落的便签，不是一张标准卡：暖底、衬线、歪一点点，只占一行。 */
@Composable
private fun RoommateNote(state: HomeState, onOpenRoom: () -> Unit) {
    val fishColor = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 260.dp)
                .rotate(-0.8f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable(onClick = onOpenRoom)
                .padding(start = 13.dp, end = 13.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(
                text = when {
                    !state.roomMet -> stringResource(R.string.home_room_unmet)
                    state.roomLine.isNotBlank() ->
                        stringResource(R.string.home_room_slip, state.roomName, state.roomLine)
                    else -> state.roomName
                },
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = fishColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.roomMet) {
                FishIcon(Modifier.size(11.dp), fishColor)
                Text(
                    state.roomBalance.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = fishColor,
                )
            }
        }
    }
}

@Composable
private fun SmallStatLine(state: HomeState) {
    val parts = mutableListOf(stringResource(R.string.home_hero_done_count, state.done))
    if (state.newWords > 0) parts += stringResource(R.string.home_new_words, state.newWords)
    Text(
        parts.joinToString("　·　"),
        style = MaterialTheme.typography.bodySmall,
        color = ImmerlexColors.Meta,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * 补签只回答两件事：今天干满把所有任务做完时自动补回了哪一天，以及手上攒的卡能补最近哪一天。
 * 既没有自动补回、手上也没有卡时整行不出现。
 */
@Composable
private fun MakeupLine(state: HomeState, onUseCard: () -> Unit) {
    val autoDay = state.makeupAutoDay
    if (autoDay == null && state.makeupCards == 0) return
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (autoDay != null) {
                Text(
                    stringResource(R.string.home_makeup_auto, dayLabel(autoDay)),
                    style = MaterialTheme.typography.bodySmall,
                    color = ImmerlexColors.Body,
                )
            }
            if (state.makeupCards > 0) {
                Text(
                    stringResource(R.string.home_makeup_cards, state.makeupCards),
                    style = MaterialTheme.typography.bodySmall,
                    color = ImmerlexColors.Body,
                )
            }
        }
        val target = state.makeupTarget
        if (state.makeupCards > 0 && target != null) {
            PillChip(text = stringResource(R.string.home_makeup_use, dayLabel(target)), onClick = onUseCard)
        }
    }
}

@Composable
private fun dayLabel(epochDay: Long): String {
    val date = LocalDate.ofEpochDay(epochDay)
    return stringResource(R.string.home_makeup_date, date.monthValue, date.dayOfMonth)
}
