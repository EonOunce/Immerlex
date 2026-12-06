package com.immerlex.core.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v26：句子加「真的读过」时刻，练习记录加提示等级 / 下次到期 / 最高级连对数。
 * 老句子 engaged 必须是 NULL（没读过），老练习记录按 0 级、立刻可练解。
 */
@RunWith(AndroidJUnit4::class)
class EngagedReadingMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ImmerlexDatabase::class.java,
    )

    @Test
    fun v25RowsGainAnEmptyEngagementAndPracticeDefaults() {
        helper.createDatabase(DB_V25, 25).apply {
            execSQL(
                "INSERT INTO corpus_article (id, sourceType, sourceKey, title, source, url, importedAtSec, " +
                    "licenseNote, contentHash) VALUES (1, 'url', 'https://example.com/a', '标题', '', '', " +
                    "1700000000, '', 'hash-a')",
            )
            execSQL(
                "INSERT INTO corpus_sentence (id, articleId, seq, text, textHash, tokenCount, paragraph, " +
                    "readAtSec, hasClause, lastUsedAtSec, updatedAtSec) VALUES " +
                    "(11, 1, 0, 'The corridor was quiet.', 'h-11', 4, 0, 1700000100, 0, NULL, 1700000000)",
            )
            execSQL(
                "INSERT INTO corpus_practice (sentenceId, visits, solves, firstLookupCount, lastLookupCount, " +
                    "firstAtSec, lastAtSec) VALUES (11, 1, 1, 2, 1, 1700000000, 1700000100)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V25, 26, true, MIGRATION_25_26)

        db.query("SELECT readAtSec, engagedAtSec FROM corpus_sentence WHERE id = 11").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("滑过屏幕的老句子仍是「看过」", 1700000100L, cursor.getLong(0))
            assertNull("没点过词也没看过译文，engaged 必须是 NULL", cursor.getLong(1).takeIf { !cursor.isNull(1) })
        }
        db.query("SELECT level, dueAtSec, topStreak FROM corpus_practice WHERE sentenceId = 11").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("老练习记录从 0 级开始", 0, cursor.getInt(0))
            assertEquals("没排过下次，立刻可练", 0L, cursor.getLong(1))
            assertEquals(0, cursor.getInt(2))
        }

        // 新列真能写：动手一次、练一次 2 级、排到两天后。
        db.execSQL("UPDATE corpus_sentence SET engagedAtSec = 1700000200 WHERE id = 11")
        db.execSQL(
            "UPDATE corpus_practice SET level = 2, dueAtSec = 1700172800, topStreak = 2 WHERE sentenceId = 11",
        )
        db.query("SELECT engagedAtSec FROM corpus_sentence WHERE id = 11").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1700000200L, cursor.getLong(0))
        }
        db.query("SELECT level, dueAtSec, topStreak FROM corpus_practice WHERE sentenceId = 11").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
            assertEquals(1700172800L, cursor.getLong(1))
            assertEquals(2, cursor.getInt(2))
        }
        db.close()
    }

    @Test
    fun v1ChainReachesTwentySixWithoutLosingRows() {
        helper.createDatabase(DB_V1, 1).apply {
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays) " +
                    "VALUES (7, 3, 'reader', 1700000000, 0, 2)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V1, 26, true, *MIGRATIONS)

        db.query("SELECT wordId, preDueEpochSec FROM review_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7L, cursor.getLong(0))
            assertEquals(-1L, cursor.getLong(1))
        }
        db.query("SELECT COUNT(*) FROM corpus_practice").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        db.close()
    }

    private companion object {
        const val DB_V25 = "engaged-migration-25.db"
        const val DB_V1 = "engaged-migration-1.db"
    }
}