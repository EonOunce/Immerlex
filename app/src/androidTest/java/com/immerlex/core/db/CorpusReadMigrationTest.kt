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
 * v22 只补两列加一张表：老句子拿 `paragraph = 0`、`readAtSec = NULL`，译文表必须是空的。
 *
 * `readAtSec` 留 NULL 而不是 0 是要的口径——升级当天的老文章一句都没"读过"，
 * 「先读一篇」那个提示会真的挡住练习；写成 0 就会被读成"很久以前读过"。
 */
@RunWith(AndroidJUnit4::class)
class CorpusReadMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ImmerlexDatabase::class.java,
    )

    @Test
    fun v21SentencesGainAParagraphZeroAndAReadNull() {
        helper.createDatabase(DB_V21, 21).apply {
            execSQL(
                "INSERT INTO corpus_article (id, sourceType, sourceKey, title, source, url, importedAtSec, " +
                    "licenseNote, contentHash) VALUES (1, 'guardian', 'world/2026/dec/01', '标题', '卫报', '', " +
                    "1700000000, '', 'hash-a')",
            )
            execSQL(
                "INSERT INTO corpus_sentence (id, articleId, seq, text, textHash, tokenCount, " +
                    "hasClause, lastUsedAtSec, updatedAtSec) VALUES " +
                    "(11, 1, 0, 'The corridor was quiet.', 'h-11', 4, 0, NULL, 1700000000), " +
                    "(12, 1, 1, 'Nobody had lit the lantern.', 'h-12', 5, 0, NULL, 1700000000)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V21, 22, true, MIGRATION_21_22)

        db.query("SELECT id, text, paragraph, readAtSec FROM corpus_sentence ORDER BY seq").use { cursor ->
            assertTrue("迁移弄丢了句子", cursor.moveToFirst())
            assertEquals(11L, cursor.getLong(0))
            assertEquals("The corridor was quiet.", cursor.getString(1))
            assertEquals("老句子只能整篇当一个自然段", 0, cursor.getInt(2))
            assertTrue("老句子从没读过，readAtSec 必须是 NULL", cursor.isNull(3))

            assertTrue(cursor.moveToNext())
            assertEquals(12L, cursor.getLong(0))
            assertEquals(0, cursor.getInt(2))
            assertTrue(cursor.isNull(3))
        }
        db.query("SELECT COUNT(*) FROM corpus_translation").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("译文表升级后必须是空的", 0, cursor.getInt(0))
        }

        // 新列真能写：一段两句分到两个段落、只记第一句读过，互不影响。
        db.execSQL("UPDATE corpus_sentence SET paragraph = 1 WHERE id = 12")
        db.execSQL("UPDATE corpus_sentence SET readAtSec = 1700000100 WHERE id = 11")
        db.query("SELECT id, paragraph, readAtSec FROM corpus_sentence ORDER BY seq").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(1))
            assertEquals(1700000100L, cursor.getLong(2))
            assertTrue(cursor.moveToNext())
            assertEquals(1, cursor.getInt(1))
            assertTrue(cursor.isNull(2))
        }
        db.execSQL(
            "INSERT INTO corpus_translation (sentenceId, zh, createdAtSec) " +
                "VALUES (11, '走廊很安静。', 1700000200)",
        )
        db.close()
    }

    @Test
    fun v1ChainReachesTwentyTwoWithoutLosingRows() {
        helper.createDatabase(DB_V1, 1).apply {
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays) " +
                    "VALUES (7, 3, 'reader', 1700000000, 0, 2)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V1, 22, true, *MIGRATIONS)

        db.query("SELECT wordId, preDueEpochSec FROM review_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7L, cursor.getLong(0))
            assertEquals("v1 的老记录没有快照，必须是哨兵值", -1L, cursor.getLong(1))
        }
        for (table in listOf("corpus_sentence", "corpus_translation")) {
            db.query("SELECT COUNT(*) FROM `$table`").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
        db.close()
    }

    private companion object {
        const val DB_V21 = "corpus-read-migration-21.db"
        const val DB_V1 = "corpus-read-migration-1.db"
    }
}
