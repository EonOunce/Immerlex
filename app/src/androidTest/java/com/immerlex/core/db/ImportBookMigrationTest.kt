package com.immerlex.core.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v25：整本书导入。老章节既不属于任何书、也没有词集戳，两列都必须是默认值；
 * 书表从空开始。升级后一节真能挂到书上、戳真能写。
 */
@RunWith(AndroidJUnit4::class)
class ImportBookMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ImmerlexDatabase::class.java,
    )

    @Test
    fun v24ChaptersGainABookIdZeroAndAnEmptyStamp() {
        helper.createDatabase(DB_V24, 24).apply {
            execSQL(
                "INSERT INTO chapters (number, title, genre, createdAtSec, segmentsJson, summary, kind, " +
                    "toneText, idea, sourceText) VALUES " +
                    "(1, '第一章', '科幻', 1700000000, '{}', '', 'serial', '', '', '')",
            )
            execSQL(
                "INSERT INTO chapters (number, title, genre, createdAtSec, segmentsJson, summary, kind, " +
                    "toneText, idea, sourceText) VALUES " +
                    "(0, '旧的一次性导入', '', 1700000001, '{}', '', 'imported', '', '', '夜色很沉。')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V24, 25, true, MIGRATION_24_25)

        db.query("SELECT title, importBookId, renderWordHash FROM chapters ORDER BY id").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("第一章", cursor.getString(0))
            assertEquals("老章节不属于任何书", 0L, cursor.getLong(1))
            assertEquals("老章节没有词集戳", "", cursor.getString(2))

            assertTrue(cursor.moveToNext())
            assertEquals("旧的一次性导入", cursor.getString(0))
            assertEquals(0L, cursor.getLong(1))
            assertEquals("", cursor.getString(2))
        }
        db.query("SELECT COUNT(*) FROM import_book").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("书表升级后必须是空的", 0, cursor.getInt(0))
        }

        // 新表 / 新列真能写：一本书挂一节，戳写进去读得出来。
        db.execSQL(
            "INSERT INTO import_book (title, format, createdAtSec, lastSectionId) VALUES ('长夜', 'epub', 1700000100, 0)",
        )
        db.execSQL("UPDATE chapters SET importBookId = 1, renderWordHash = '3:1,9:0' WHERE number = 1")
        db.query("SELECT title, format, lastSectionId FROM import_book WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("长夜", cursor.getString(0))
            assertEquals("epub", cursor.getString(1))
            assertEquals(0L, cursor.getLong(2))
        }
        db.query("SELECT importBookId, renderWordHash FROM chapters WHERE number = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals("3:1,9:0", cursor.getString(1))
        }
        db.close()
    }

    @Test
    fun v1ChainReachesTwentyFiveWithoutLosingRows() {
        helper.createDatabase(DB_V1, 1).apply {
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays) " +
                    "VALUES (7, 3, 'reader', 1700000000, 0, 2)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V1, 25, true, *MIGRATIONS)

        db.query("SELECT wordId, preDueEpochSec FROM review_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7L, cursor.getLong(0))
            assertEquals(-1L, cursor.getLong(1))
        }
        db.query("SELECT COUNT(*) FROM import_book").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        db.close()
    }

    private companion object {
        const val DB_V24 = "import-book-migration-24.db"
        const val DB_V1 = "import-book-migration-1.db"
    }
}