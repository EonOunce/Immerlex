package com.immerlex.feature.sentence

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.guardianSectionLabel
import com.immerlex.core.corpus.GuardianSection
import com.immerlex.core.corpus.GuardianStory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Guardian 的两步：先选一栏取回最新一页，再从那一页里挑篇目。
 *
 * 第一次点还得连带确认那一句许可（key 是用户自己的、只非商用），这一台机器确认过一次就不再挡着。
 * 这里只收选择，请求与写库都在 core 那一份 `CorpusImporter` 里；正文只在内存里过一遍。
 */
@Composable
internal fun GuardianDialog(
    phase: GuardianPhase,
    key: String,
    saved: Boolean,
    needTerms: Boolean,
    busy: Boolean,
    section: GuardianSection,
    stories: List<GuardianStory>,
    picked: Set<String>,
    onKeyChange: (String) -> Unit,
    onSection: (GuardianSection) -> Unit,
    onFetch: (GuardianSection) -> Unit,
    onToggle: (String) -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val listed = phase == GuardianPhase.LISTED
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.corpus_guardian_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!listed) {
                    OutlinedTextField(
                        value = key,
                        onValueChange = { onKeyChange(it.take(MAX_KEY).trim()) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !busy,
                        label = { Text(stringResource(R.string.corpus_guardian_key_hint)) },
                        supportingText = if (saved) {
                            { Text(stringResource(R.string.corpus_guardian_key_saved)) }
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    if (needTerms) {
                        Text(
                            stringResource(R.string.corpus_guardian_terms),
                            style = MaterialTheme.typography.labelSmall,
                            color = ImmerlexColors.Meta,
                        )
                    }
                }
                SectionRow(
                    section = section,
                    enabled = !busy,
                    listed = listed,
                    onSelect = onSection,
                    onFetch = onFetch,
                )
                if (listed) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        stories.forEach { story ->
                            StoryRow(story, on = story.id in picked, onToggle = { onToggle(story.id) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (listed) {
                Button(onClick = onImport, enabled = picked.isNotEmpty() && !busy) {
                    Text(stringResource(R.string.corpus_guardian_import_selected, picked.size))
                }
            } else {
                Button(onClick = { onFetch(section) }, enabled = (key.isNotBlank() || saved) && !busy) {
                    Text(
                        stringResource(
                            when {
                                busy -> R.string.corpus_guardian_fetching
                                needTerms -> R.string.corpus_guardian_terms_ok
                                else -> R.string.corpus_guardian_browse
                            },
                        ),
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * 六栏各一枚胶囊。填 key 那一屏点它只是**选定**一栏——取不取由下面那颗键说了算；
 * 已经取回一页时点它才是换一栏并重取，开发者档一秒一次，界面不自己刷新。
 */
@Composable
private fun SectionRow(
    section: GuardianSection,
    enabled: Boolean,
    listed: Boolean,
    onSelect: (GuardianSection) -> Unit,
    onFetch: (GuardianSection) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GuardianSection.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach {
                    PillChip(
                        text = stringResource(guardianSectionLabel(it)),
                        onClick = { if (listed) onFetch(it) else onSelect(it) },
                        modifier = Modifier.weight(1f),
                        active = it == section,
                        enabled = enabled,
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryRow(story: GuardianStory, on: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = on, onCheckedChange = { onToggle() })
        Column(Modifier.weight(1f)) {
            Text(
                story.title.ifBlank { story.url },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            story.publishedAtSec?.let {
                Spacer(Modifier.height(1.dp))
                Text(
                    publishedLabel(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = ImmerlexColors.Meta,
                )
            }
        }
    }
}

private const val MAX_KEY = 200

private val PUBLISHED: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

private fun publishedLabel(epochSec: Long): String =
    Instant.ofEpochSecond(epochSec).atZone(ZoneId.systemDefault()).toLocalDate().format(PUBLISHED)
