package com.immerlex.core.embed

import com.immerlex.core.db.ChapterEntity
import com.immerlex.core.db.ImportBookEntity
import com.immerlex.core.db.ImmerlexDatabase
import com.immerlex.core.db.KIND_IMPORTED
import com.immerlex.core.ebook.Ebook
import com.immerlex.core.ebook.EbookFailure
import com.immerlex.core.ebook.EbookResult
import androidx.room.withTransaction
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 整本书导入：解析出来只做"切节 + 落库"，一个字都不嵌。
 *
 * 节本身写成 `chapters` 的一行（`importBookId` 挂回书），正文先是一份纯文字 doc，
 * 读的时候再按当天的词嵌——同一章今天读和一个月后读，嵌进去的词不该一样。
 */
class BookImporter(
    private val db: ImmerlexDatabase,
    private val now: () -> Instant = Instant::now,
) {

    sealed interface Outcome {
        data class Saved(
            val bookId: Long,
            val title: String,
            val sections: Int,
            val firstSectionId: Long,
        ) : Outcome

        data class Failed(val failure: EbookFailure, val detail: String = "") : Outcome
    }

    suspend fun import(fileName: String, bytes: ByteArray): Outcome = withContext(Dispatchers.IO) {
        val parsed = when (val result = Ebook.parse(fileName, bytes)) {
            is EbookResult.Failed -> return@withContext Outcome.Failed(result.failure, result.detail)
            is EbookResult.Parsed -> result.book
        }
        val stamp = now().epochSecond
        runCatching {
            db.withTransaction {
                val bookId = db.importBookDao().insert(
                    ImportBookEntity(title = parsed.title, format = parsed.format, createdAtSec = stamp),
                )
                var first = 0L
                parsed.sections.forEachIndexed { index, section ->
                    val paragraphs = ImportedChapter.paragraphs(section.text)
                    val doc = ImportedChapter.buildDoc(section.title, paragraphs, emptyMap())
                    val id = db.chapterDao().insert(
                        ChapterEntity(
                            number = index + 1,
                            title = section.title.ifBlank { "第 ${index + 1} 节" },
                            genre = "",
                            createdAtSec = stamp,
                            segmentsJson = doc,
                            kind = KIND_IMPORTED,
                            sourceText = section.text,
                            importBookId = bookId,
                        ),
                    )
                    if (index == 0) first = id
                }
                Triple(bookId, first, parsed.sections.size)
            }
        }.fold(
            onSuccess = { (bookId, first, sections) ->
                Outcome.Saved(bookId, parsed.title, sections, first)
            },
            onFailure = { Outcome.Failed(EbookFailure.BROKEN, it.message.orEmpty()) },
        )
    }
}