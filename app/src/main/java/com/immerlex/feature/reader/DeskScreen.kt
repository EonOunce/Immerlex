package com.immerlex.feature.reader

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.app.ui.LocalAppearance
import com.immerlex.app.ui.PillChip
import com.immerlex.app.ui.RootHandledInsets
import com.immerlex.app.ui.textFor
import com.immerlex.core.ai.ShortTone
import com.immerlex.core.db.ShortRow

private val CardShape = RoundedCornerShape(20.dp)

/**
 * 题材名 → 固定色相（0–359 度，`Color.hsl` 要的就是度数）：同一本书永远是同一个颜色，
 * 扫一眼就靠颜色找到它。卡片不画成书脊或封面长条，就是一块色。
 */
internal fun shelfHue(genre: String): Float = ((genre.hashCode() % 360) + 360).toFloat() % 360f

private fun shelfPalette(seed: String, dark: Boolean): Pair<Color, Color> {
    val hue = shelfHue(seed)
    // 饱和度必须撑住：深色下压到 0.3 时，蓝和红的卡片会塌成同一种酱色，题材色就白做了。
    return Color.hsl(hue, if (dark) 0.50f else 0.62f, if (dark) 0.23f else 0.90f) to
        Color.hsl(hue, if (dark) 0.55f else 0.72f, if (dark) 0.82f else 0.26f)
}

/**
 * 书桌：正在读的摊在最上面，下面所有书、短篇、外刊按最近碰过的先后排成一张色块方卡，
 * 点一张就进去读。这里只负责挑书和开写；改正文、删章仍留在阅读页。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeskScreen(
    vm: ReaderViewModel,
    onRead: () -> Unit,
    onOpenArticle: (Long) -> Unit,
    onOpenCorpus: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val dark = LocalAppearance.current.darkMode
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var selected by remember { mutableStateOf<List<Long>>(emptyList()) }
    var selectedBooks by remember { mutableStateOf<List<Long>>(emptyList()) }
    var newBookOpen by rememberSaveable { mutableStateOf(false) }
    var composerOpen by rememberSaveable { mutableStateOf(false) }
    var importOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refreshDesk() }
    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(context.textFor(it)) }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = RootHandledInsets) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.tab_desk),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (selected.isNotEmpty() || selectedBooks.isNotEmpty()) {
                    TextButton(onClick = {
                        if (selectedBooks.isNotEmpty()) vm.deleteBooks(selectedBooks) else vm.deleteShorts(selected)
                        selected = emptyList()
                        selectedBooks = emptyList()
                    }) {
                        Text(stringResource(R.string.shelf_delete_count, selected.size + selectedBooks.size))
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillChip(stringResource(R.string.shelf_new_book), onClick = { newBookOpen = true })
                PillChip(stringResource(R.string.shelf_write_short), onClick = { composerOpen = true })
                PillChip(
                    text = stringResource(if (state.importing) R.string.desk_import_busy else R.string.desk_import),
                    onClick = { importOpen = true },
                    enabled = !state.importing,
                )
                PillChip(stringResource(R.string.desk_corpus), onClick = onOpenCorpus)
            }
            Spacer(Modifier.height(12.dp))
            if (state.hasChapter) {
                ReadingNowCard(
                    title = state.title.ifBlank { state.book },
                    subtitle = when {
                        state.isShort -> stringResource(R.string.shelf_short_kind)
                        state.isPiece -> ""
                        else -> stringResource(R.string.shelf_now_reached, state.number)
                    },
                    seed = (if (state.isPiece) state.title else state.book).ifBlank { state.title },
                    tone = when {
                        state.isShort -> shortToneLabel(state.shorts.find { it.id == state.chapterId })
                        state.importBookId != 0L ->
                            state.importBookTitle.ifBlank { stringResource(R.string.shelf_import_kind) }

                        state.isPiece -> stringResource(R.string.shelf_import_kind)
                        else -> state.book
                    },
                    dark = dark,
                    onContinue = onRead,
                )
                Spacer(Modifier.height(14.dp))
            }
            DeskGrid(
                state = state,
                dark = dark,
                selected = selected,
                selectedBooks = selectedBooks,
                onTogglePiece = { id -> selected = selected + id },
                onUnselectPiece = { id -> selected = selected - id },
                onToggleBook = { id -> selectedBooks = selectedBooks + id },
                onUnselectBook = { id -> selectedBooks = selectedBooks - id },
                onOpenPiece = { id -> vm.openPiece(id, onRead) },
                onOpenBook = { genre -> vm.openBook(genre, onRead) },
                onOpenBookCard = { id -> vm.openBookCard(id, onRead) },
                onOpenArticle = onOpenArticle,
            )
        }
    }

    if (newBookOpen) {
        NewBookDialog(
            onDismiss = { newBookOpen = false },
            onCreate = { name ->
                newBookOpen = false
                vm.openBook(name, onRead)
            },
        )
    }
    if (composerOpen) {
        ShortComposer(
            onDismiss = { composerOpen = false },
            onWrite = { plan ->
                composerOpen = false
                vm.generateShort(plan, onRead)
            },
        )
    }
    if (importOpen) {
        ImportChineseDialog(
            importing = state.importing,
            onDismiss = { importOpen = false },
            onImport = { title, text ->
                importOpen = false
                vm.importChinese(title, text, onRead)
            },
            onImportBook = { name, bytes ->
                importOpen = false
                vm.importBook(name, bytes, onRead)
            },
        )
    }
}

@Composable
private fun DeskGrid(
    state: ReaderState,
    dark: Boolean,
    selected: List<Long>,
    selectedBooks: List<Long>,
    onTogglePiece: (Long) -> Unit,
    onUnselectPiece: (Long) -> Unit,
    onToggleBook: (Long) -> Unit,
    onUnselectBook: (Long) -> Unit,
    onOpenPiece: (Long) -> Unit,
    onOpenBook: (String) -> Unit,
    onOpenBookCard: (Long) -> Unit,
    onOpenArticle: (Long) -> Unit,
) {
    val cards = buildList {
        state.books.forEach { book ->
            add(
                DeskCard(
                    label = book.genre,
                    meta = bookMeta(book),
                    seed = book.genre,
                    current = !state.isShort && book.genre == state.book,
                    sortAt = book.lastReadSec,
                    onClick = { onOpenBook(book.genre) },
                ),
            )
        }
        state.shorts.forEach { short ->
            add(
                DeskCard(
                    label = short.title,
                    meta = shortToneLabel(short),
                    seed = short.title,
                    current = state.isShort && short.id == state.chapterId,
                    sortAt = short.createdAtSec,
                    pieceId = short.id,
                    onClick = { onOpenPiece(short.id) },
                ),
            )
        }
        state.importBooks.forEach { book ->
            add(
                DeskCard(
                    label = book.title,
                    meta = stringResource(R.string.shelf_book_sections, book.sections),
                    seed = book.title,
                    current = state.importBookId == book.id,
                    sortAt = book.createdAtSec,
                    bookId = book.id,
                    onClick = { onOpenBookCard(book.id) },
                ),
            )
        }
        state.imports.forEach { imported ->
            add(
                DeskCard(
                    label = imported.title,
                    meta = stringResource(R.string.shelf_import_kind),
                    seed = imported.title,
                    current = state.isPiece && !state.isShort && imported.id == state.chapterId,
                    sortAt = imported.createdAtSec,
                    pieceId = imported.id,
                    onClick = { onOpenPiece(imported.id) },
                ),
            )
        }
        state.articles.forEach { article ->
            add(
                DeskCard(
                    label = article.title,
                    meta = stringResource(R.string.shelf_article_meta, article.sentenceCount),
                    seed = article.title,
                    current = false,
                    sortAt = article.importedAtSec,
                    onClick = { onOpenArticle(article.id) },
                ),
            )
        }
    }.sortedByDescending { it.sortAt }

    if (cards.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
            Text(
                stringResource(R.string.desk_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = ImmerlexColors.Meta,
            )
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(112.dp),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        items(cards, key = { it.key }) { card ->
            val pieceId = card.pieceId
            val bookId = card.bookId
            val checked = (pieceId != null && pieceId in selected) ||
                (bookId != null && bookId in selectedBooks)
            ShelfCard(
                label = card.label,
                meta = card.meta,
                seed = card.seed,
                dark = dark,
                current = card.current,
                checked = checked,
                onClick = {
                    when {
                        pieceId != null -> when {
                            checked -> onUnselectPiece(pieceId)
                            selected.isEmpty() && selectedBooks.isEmpty() -> card.onClick()
                            else -> onTogglePiece(pieceId)
                        }

                        bookId != null -> when {
                            checked -> onUnselectBook(bookId)
                            selected.isEmpty() && selectedBooks.isEmpty() -> card.onClick()
                            else -> onToggleBook(bookId)
                        }

                        selected.isEmpty() && selectedBooks.isEmpty() -> card.onClick()
                    }
                },
                onLongClick = pieceId?.let { { onTogglePiece(it) } }
                    ?: bookId?.let { { onToggleBook(it) } },
            )
        }
    }
}

private class DeskCard(
    val label: String,
    val meta: String,
    val seed: String,
    val current: Boolean,
    val sortAt: Long,
    val pieceId: Long? = null,
    val bookId: Long? = null,
    val onClick: () -> Unit,
) {
    val key: String = when {
        pieceId != null -> "piece:$pieceId"
        bookId != null -> "book:$bookId"
        else -> "$seed:$sortAt"
    }
}

/** 正在读的这本：卡片本身就是"回到这儿"，所以只需要一个继续读的按钮。 */
@Composable
private fun ReadingNowCard(
    title: String,
    subtitle: String,
    seed: String,
    tone: String,
    dark: Boolean,
    onContinue: () -> Unit,
) {
    val (fill, ink) = shelfPalette(seed, dark)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(fill, CardShape)
            .padding(18.dp),
    ) {
        if (tone.isNotBlank()) {
            Text(
                tone,
                style = MaterialTheme.typography.labelMedium,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            title.ifBlank { stringResource(R.string.shelf_untitled) },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = ink)
        }
        Spacer(Modifier.height(14.dp))
        Button(onClick = onContinue, shape = RoundedCornerShape(12.dp)) {
            Text(stringResource(R.string.shelf_continue))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfCard(
    label: String,
    meta: String,
    seed: String,
    dark: Boolean,
    current: Boolean,
    checked: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val (fill, ink) = shelfPalette(seed, dark)
    val shape = if (current || checked) {
        Modifier.border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), CardShape)
    } else {
        Modifier
    }
    Box(
        modifier = shape
            .aspectRatio(1f)
            .background(fill, CardShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(meta, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 2)
        }
        if (checked) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = ink,
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
            )
        }
    }
}

@Composable
private fun bookMeta(book: BookOption): String = when {
    book.chapters == 0 -> stringResource(R.string.shelf_book_empty)
    book.lastReadNumber > 0 -> stringResource(
        R.string.shelf_book_read,
        book.lastReadNumber,
        DateUtils.getRelativeTimeSpanString(
            book.lastReadSec * 1000L,
            System.currentTimeMillis(),
            DateUtils.DAY_IN_MILLIS,
        ),
    )

    else -> stringResource(R.string.shelf_book_meta, book.chapters)
}

@Composable
private fun shortToneLabel(short: ShortRow?): String = when {
    short == null -> ""
    short.toneText.isNotBlank() -> short.toneText
    else -> stringResource(toneLabel(ShortTone.of(short.genre)))
}
