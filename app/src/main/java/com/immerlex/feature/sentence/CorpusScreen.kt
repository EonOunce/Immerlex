package com.immerlex.feature.sentence

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.readPlainText
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.RootHandledInsets
import com.immerlex.app.ui.textFor
import com.immerlex.core.corpus.CorpusArticleSummary
import kotlinx.coroutines.launch

private enum class ImportKind { TEXT, URL, GUARDIAN }

@Composable
fun CorpusScreen(vm: CorpusViewModel, onBack: () -> Unit, onOpenArticle: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    var pendingDelete by remember { mutableStateOf<CorpusArticleSummary?>(null) }
    var sheet by remember { mutableStateOf<ImportKind?>(null) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var guardianKey by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg -> snackbar.showSnackbar(context.textFor(msg)) }
    }
    // 从原文页回来时「可练几句」可能已经变了：读过一段就算数，这一页得重读一遍。
    LaunchedEffect(Unit) { vm.refresh() }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) {
            scope.launch {
                val text = context.readPlainText(picked)
                when {
                    text == null -> snackbar.showSnackbar(context.getString(R.string.corpus_read_failed))
                    text.isBlank() -> snackbar.showSnackbar(context.getString(R.string.corpus_no_body))
                    else -> {
                        body = text.take(MAX_BODY)
                        if (text.length > MAX_BODY) {
                            snackbar.showSnackbar(context.getString(R.string.corpus_file_truncated, MAX_BODY))
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = RootHandledInsets,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
                Text(
                    stringResource(R.string.corpus_page_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                stringResource(R.string.corpus_stats, state.stats.articles, state.stats.sentences, state.stats.readPlayable),
                style = MaterialTheme.typography.labelMedium,
                color = ImmerlexColors.Meta,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ImportKind.entries.forEach { kind ->
                    PillChip(
                        text = stringResource(kind.labelRes()),
                        onClick = { sheet = kind },
                        enabled = !state.busy,
                    )
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.articles, key = { it.id }) { article ->
                    ArticleRow(
                        article,
                        onOpen = { onOpenArticle(article.id) },
                        onDelete = { pendingDelete = article },
                    )
                }
                if (state.articles.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            stringResource(
                                if (state.busy) R.string.corpus_importing else R.string.corpus_page_empty,
                            ),
                            color = ImmerlexColors.Meta,
                            modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                        )
                    }
                }
            }
        }
    }

    when (sheet) {
        ImportKind.TEXT -> TextImportDialog(
            title = title,
            body = body,
            busy = state.busy,
            onTitleChange = { title = it },
            onBodyChange = { body = it },
            onPickFile = { fileLauncher.launch(arrayOf("text/plain", "*/*")) },
            onDismiss = { sheet = null },
            onSubmit = {
                vm.importText(title, body)
                title = ""
                body = ""
                sheet = null
            },
        )

        ImportKind.URL -> UrlImportDialog(
            url = url,
            busy = state.busy,
            onChange = { url = it },
            onDismiss = { sheet = null },
            onSubmit = {
                vm.importUrl(url)
                url = ""
                sheet = null
            },
        )

        ImportKind.GUARDIAN -> GuardianDialog(
            phase = state.guardianPhase,
            key = guardianKey,
            saved = state.guardianKeySaved,
            needTerms = !state.guardianTermsAccepted,
            busy = state.busy,
            section = state.guardianSection,
            stories = state.guardianStories,
            picked = state.guardianPicked,
            onKeyChange = { guardianKey = it },
            onSection = vm::selectGuardian,
            onFetch = {
                vm.browseGuardian(guardianKey, it)
                guardianKey = ""
            },
            onToggle = vm::toggleGuardian,
            onImport = {
                vm.importGuardianPicked()
                sheet = null
            },
            onDismiss = {
                vm.closeGuardian()
                guardianKey = ""
                sheet = null
            },
        )

        null -> Unit
    }

    pendingDelete?.let { article ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.corpus_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.corpus_delete_body,
                        article.title,
                        article.sentenceCount,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    vm.delete(article.id)
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/** 三颗胶囊各写自己那一路，动词都在字面上：贴、取网址、取 Guardian。 */
private fun ImportKind.labelRes(): Int = when (this) {
    ImportKind.TEXT -> R.string.corpus_import_text
    ImportKind.URL -> R.string.corpus_import_url
    ImportKind.GUARDIAN -> R.string.corpus_import_guardian
}

@Composable
private fun ArticleRow(article: CorpusArticleSummary, onOpen: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onOpen)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                article.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (article.source.isBlank()) {
                    stringResource(R.string.corpus_article_lines, article.sentenceCount)
                } else {
                    stringResource(R.string.corpus_article_source, article.source, article.sentenceCount)
                },
                style = MaterialTheme.typography.bodySmall,
                color = ImmerlexColors.Meta,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = stringResource(R.string.action_delete),
                tint = ImmerlexColors.Meta,
            )
        }
    }
}
