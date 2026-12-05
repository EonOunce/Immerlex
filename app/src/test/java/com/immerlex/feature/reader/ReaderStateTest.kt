package com.immerlex.feature.reader

import com.immerlex.core.db.ChapterEntity
import com.immerlex.core.db.KIND_SERIAL
import com.immerlex.core.db.KIND_SHORT
import com.immerlex.core.reader.ReaderSegment
import com.immerlex.core.reader.ReaderWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderStateTest {

    private fun chapter(kind: String, number: Int, title: String, genre: String) = ChapterEntity(
        id = 7,
        number = number,
        title = title,
        genre = genre,
        createdAtSec = 0,
        segmentsJson = "{}",
        kind = kind,
    )

    private fun show(chapter: ChapterEntity?, book: String) = ReaderState().showing(
        chapter = chapter,
        blocks = emptyList(),
        bank = emptyMap(),
        chapters = emptyList(),
        books = emptyList(),
        shorts = emptyList(),
        articles = emptyList(),
        book = book,
    )

    @Test
    fun aShortNeverBorrowsTheBookItWasReadAfter() {
        val state = show(chapter(KIND_SHORT, 0, "灯下的信", "冷"), book = "宫斗")
        assertEquals("", state.book)
        assertTrue(state.isShort)
        assertEquals("灯下的信", state.title)
    }

    @Test
    fun aSerialChapterKeepsItsOwnBook() {
        val state = show(chapter(KIND_SERIAL, 3, "雨夜的门", "宫斗"), book = "宫斗")
        assertEquals("宫斗", state.book)
        assertFalse(state.isShort)
        assertEquals(3, state.number)
    }

    @Test
    fun aBookWrittenNothingYetIsStillNamed() {
        val state = show(null, book = "科幻")
        assertEquals("科幻", state.book)
        assertFalse(state.hasChapter)
    }

    private fun phrase(lookup: String) =
        ReaderSegment.Word(ReaderWord(lookup = lookup, zh = "", ipa = "", def = "", example = "", wordId = null))

    @Test
    fun thePhraseWindowRebuildsTheParagraphAndLandsInsideTheTappedWord() {
        val state = ReaderState(
            blocks = listOf(
                listOf(
                    ReaderSegment.Text("他 "),
                    phrase(lookup = "take"),
                    ReaderSegment.Text(" "),
                    phrase(lookup = "measures"),
                    ReaderSegment.Text(" 了。"),
                ),
            ),
        )
        val (text, offset) = state.phraseWindow(0)!!
        assertEquals("他 take measures 了。", text)
        assertEquals("落在 take 中间", 2 + 2, offset)

        val (sameText, second) = state.phraseWindow(1)!!
        assertEquals(text, sameText)
        assertEquals(2 + 4 + 1 + 4, second)
    }

    @Test
    fun thePhraseWindowCountsAcrossParagraphsAndGivesUpOutOfRange() {
        val state = ReaderState(
            blocks = listOf(
                listOf(ReaderSegment.Text("一。"), phrase(lookup = "lantern")),
                listOf(phrase(lookup = "harbour"), ReaderSegment.Text(" 了。")),
            ),
        )
        val (text, offset) = state.phraseWindow(1)!!
        assertEquals("harbour 了。", text)
        assertEquals(3, offset)
        assertNull(state.phraseWindow(2))
        assertNull(state.phraseWindow(-1))
    }

    @Test
    fun closingTheCardDropsThePhraseHint() {
        val withHint = ReaderState(
            phrase = PhraseHint("take measures", "采取措施"),
            selected = phrase(lookup = "measures").word,
        )
        assertNull(withHint.cardClosed().phrase)
    }
}
