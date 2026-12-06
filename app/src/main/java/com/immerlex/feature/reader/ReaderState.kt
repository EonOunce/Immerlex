package com.immerlex.feature.reader

import com.immerlex.core.db.ChapterEntity
import com.immerlex.core.db.ChapterOption
import com.immerlex.core.db.ImportBookCard
import com.immerlex.core.db.ImportedRow
import com.immerlex.core.db.KIND_SERIAL
import com.immerlex.core.db.KIND_SHORT
import com.immerlex.core.db.ShortRow
import com.immerlex.core.db.WordEntity
import com.immerlex.core.corpus.CorpusArticleSummary
import com.immerlex.core.fsrs.Rating
import com.immerlex.core.reader.ReaderSegment
import com.immerlex.core.reader.ReaderWord
import com.immerlex.core.schedule.ReaderMarks
import com.immerlex.core.schedule.WordAccess
import com.immerlex.core.tricky.TrickyCard

enum class ReaderMode { LEARN, REVIEW }

/** 书架上的一本连载书；[chapters] 为 0 表示刚新建、还没写过正文。[lastReadNumber] 为 0 表示没读过。 */
data class BookOption(
    val genre: String,
    val chapters: Int,
    val lastReadNumber: Int = 0,
    val lastReadSec: Long = 0,
)

/** 刚记下的一条，可以撤销几秒；[word] 让按钮写清楚撤的是哪个词。 */
data class UndoPrompt(val logId: Long, val kind: String, val word: String)

/** 点开的那个词在这句里还属于一条已知短语：短语本身与它的中文，给词卡多一行。 */
data class PhraseHint(val phrase: String, val meaning: String)

data class ReaderState(
    val loading: Boolean = true,
    val hasChapter: Boolean = false,
    val chapterId: Long = 0,
    val title: String = "",
    val number: Int = 0,
    val kind: String = KIND_SERIAL,
    /** 这一页属于哪一本连载；读短篇时为空，「写下一章」要续的那本仍留在 prefs 里。 */
    val book: String = "",
    val books: List<BookOption> = emptyList(),
    val shorts: List<ShortRow> = emptyList(),
    /** 书桌上导入的中文小说；正文在章节表里，这里只留标题与导入时间。 */
    val imports: List<ImportedRow> = emptyList(),
    /** 书桌上整本导入的书（TXT / EPUB / AZW3）：书名、格式、节数。 */
    val importBooks: List<ImportBookCard> = emptyList(),
    /** 正在读的这一节属于哪本书；0 = 不是整本导入的书。 */
    val importBookId: Long = 0,
    /** 这本书的书名（顶栏与目录用）；不是书时为空。 */
    val importBookTitle: String = "",
    /** 这一节已经按今天的词集嵌过了（读的按钮显示「已嵌入今天的词」）。 */
    val embeddedToday: Boolean = false,
    /** 书架「外刊」那一组；打开书架那一刻现读一次，正文渲染不看它。 */
    val articles: List<CorpusArticleSummary> = emptyList(),
    val blocks: List<List<ReaderSegment>> = emptyList(),
    val mode: ReaderMode = ReaderMode.LEARN,
    val chapters: List<ChapterOption> = emptyList(),
    val selected: ReaderWord? = null,
    /** 点开的词在这句里认出来的一条已知短语（take measures 这类）；认不出就是 null。 */
    val phrase: PhraseHint? = null,
    /** 键盘上下键停在正文第几个词（第 0 个是最前面那个）；空表示还没用键盘选过。 */
    val cursor: Int? = null,
    val access: WordAccess = WordAccess.ViewOnly,
    val previews: List<Pair<Rating, Int>> = emptyList(),
    val bankWords: Map<String, WordEntity> = emptyMap(),
    /** 正文颜色的依据：阅读页自己记过的词，以及今天已经回忆过的那些。 */
    val marks: ReaderMarks = ReaderMarks(),
    /** 取 [marks] 的那一刻，"今天到期"按它判断，不在组合阶段再读一次表。 */
    val marksAtSec: Long = 0,
    val tricky: TrickyCard? = null,
    /** 刚记下、还在撤销窗口里的那一条；按钮就长在词卡里，直到下一个词评分或窗口过掉。 */
    val pendingUndo: UndoPrompt? = null,
    /** 这一张卡刚记过一条：只留撤销，不再给一遍评分按钮。 */
    val graded: Boolean = false,
    val learned: Int = 0,
    val recalled: Int = 0,
    val generating: Boolean = false,
    /** 正在把导入的中文原文嵌成一篇（问模型挑插入点可能要几十秒）。 */
    val importing: Boolean = false,
) {
    val wordCount: Int get() = blocks.flatten().count { it is ReaderSegment.Word }
    val isShort: Boolean get() = kind == KIND_SHORT

    /** 短篇与导入的中文小说都是"单篇"，没有连载的章号与题材可写。 */
    val isPiece: Boolean get() = kind != KIND_SERIAL

    /** 正文里的词按出现顺序排成一串，键盘上下键与正文下划线都按这个序号走。 */
    val words: List<ReaderWord>
        get() = blocks.flatten().filterIsInstance<ReaderSegment.Word>().map { it.word }
}

/**
 * 换一章正文：词卡、撤销、当日计数与颜色依据一起作废，颜色等 [marks] 重读回来再点亮。
 * 传进来的 [chapter] 为空表示这一章不存在或正文读坏了，阅读页退回空态。
 */
internal fun ReaderState.showing(
    chapter: ChapterEntity?,
    blocks: List<List<ReaderSegment>>,
    bank: Map<String, WordEntity>,
    chapters: List<ChapterOption>,
    books: List<BookOption>,
    shorts: List<ShortRow>,
    articles: List<CorpusArticleSummary>,
    book: String,
    imports: List<ImportedRow> = emptyList(),
    importBooks: List<ImportBookCard> = emptyList(),
    importBookId: Long = 0,
    importBookTitle: String = "",
    embeddedToday: Boolean = false,
): ReaderState = copy(
    loading = false,
    hasChapter = chapter != null,
    chapterId = chapter?.id ?: 0,
    title = chapter?.title.orEmpty(),
    number = chapter?.number ?: 0,
    kind = chapter?.kind ?: KIND_SERIAL,
    // 短篇与导入的小说没有"书"：读它的时候 prefs.genre 还指着上一本连载（那是「写下一章」该续的那本），
    // 直接递给界面就会让顶栏挂上别的书的题材。
    book = if (chapter != null && chapter.kind != KIND_SERIAL) "" else book,
    books = books,
    shorts = shorts,
    imports = imports,
    importBooks = importBooks,
    importBookId = importBookId,
    importBookTitle = importBookTitle,
    embeddedToday = embeddedToday,
    articles = articles,
    chapters = chapters,
    blocks = blocks,
    bankWords = bank,
    selected = null,
    cursor = null,
    access = WordAccess.ViewOnly,
    previews = emptyList(),
    phrase = null,
    marks = ReaderMarks(),
    marksAtSec = 0,
    tricky = null,
    pendingUndo = null,
    graded = false,
    learned = 0,
    recalled = 0,
)

/** 键盘上下键的落点：还没选过时上下都落在第一个词，到头就停在头尾，不会绕回另一端。 */
internal fun nextCursor(current: Int?, delta: Int, size: Int): Int? =
    if (size <= 0) null else if (current == null) 0 else (current + delta).coerceIn(0, size - 1)

/** 词卡收起：释义预览与易混卡一起清掉，评分按钮不再亮着。 */
internal fun ReaderState.cardClosed() = copy(
    selected = null,
    access = WordAccess.ViewOnly,
    previews = emptyList(),
    phrase = null,
    tricky = null,
    graded = false,
)

/**
 * 第 [index] 个词所在段落的纯文本，以及它在段落里的字符偏移（落在词中间）。
 * 短语识别要拿整句上下文：只给一个词，认不出它前面那两个词是不是搭配。
 */
internal fun ReaderState.phraseWindow(index: Int): Pair<String, Int>? {
    var seen = -1
    for (paragraph in blocks) {
        val text = buildString {
            paragraph.forEach { segment ->
                when (segment) {
                    is ReaderSegment.Text -> append(segment.value)
                    is ReaderSegment.Word -> append(segment.word.lookup)
                }
            }
        }
        var offset = 0
        for (segment in paragraph) {
            when (segment) {
                is ReaderSegment.Text -> offset += segment.value.length
                is ReaderSegment.Word -> {
                    seen += 1
                    if (seen == index) return text to (offset + segment.word.lookup.length / 2)
                    offset += segment.word.lookup.length
                }
            }
        }
    }
    return null
}
