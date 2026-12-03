package com.immerlex.core.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v21 只长六张新表，老数据一个字都不碰——升级当天词库、记录、打卡必须原样还在。
 * 六张表之间的级联删在 [com.immerlex.core.corpus.CorpusRepositoryTest] 里验，
 * 那里开库时显式打开了外键；这里只验迁移本身和索引是否建上。
 */
@RunWith(AndroidJUnit4::class)
class CorpusMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ImmerlexDatabase::class.java,
    )

    @Test
    fun v20DataSurvivesAndTheSixCorpusTablesStartEmpty() {
        helper.createDatabase(DB_V20, 20).apply {
            execSQL(
                "INSERT INTO words (word, phonetic, translation, definition, source, createdAtSec, " +
                    "fsrsState, reps, lapses, intervalDays) " +
                    "VALUES ('ephemeral', '/ɪˈfemərəl/', '短暂的', 'lasting for a very short time', " +
                    "'csv', 1700000000, 1, 4, 1, 12)",
            )
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays, " +
                    "preState, preDueEpochSec) VALUES (1, 3, 'reader', 1700000000, 2, 12, 1, 1699900000)",
            )
            execSQL("INSERT INTO daily_loop (epochDay, dueCleared, makeupConsumed, quizTotal) VALUES (20762, 1, 0, 17)")
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V20, 21, true, MIGRATION_20_21)

        db.query("SELECT word, translation, reps FROM words").use { cursor ->
            assertTrue("迁移弄丢了词库", cursor.moveToFirst())
            assertEquals("ephemeral", cursor.getString(0))
            assertEquals("短暂的", cursor.getString(1))
            assertEquals(4, cursor.getInt(2))
        }
        db.query("SELECT wordId, rating FROM review_logs").use { cursor ->
            assertTrue("迁移弄丢了复习记录", cursor.moveToFirst())
            assertEquals(1L, cursor.getLong(0))
            assertEquals(3, cursor.getInt(1))
        }
        db.query("SELECT dueCleared, quizTotal FROM daily_loop WHERE epochDay = 20762").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
            assertEquals("当天词数快照不能丢", 17, cursor.getInt(1))
        }

        for (table in CORPUS_TABLES) {
            db.query("SELECT COUNT(*) FROM `$table`").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("新表 $table 升级后必须是空的", 0, cursor.getInt(0))
            }
        }

        // 指向句子外键的那条索引：复合主键以 lemma 开头，盖不住 sentenceId，
        // Room 的 schema 校验依赖它存在。
        db.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'idx_corpus_token_sentence'")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }

        db.execSQL(
            "INSERT INTO corpus_article (sourceType, sourceKey, title, source, url, importedAtSec, " +
                "licenseNote, contentHash) VALUES ('guardian', 'world/2026/dec/01', '标题', '卫报', '', " +
                "1700000000, '', 'hash-a')",
        )
        try {
            db.execSQL(
                "INSERT INTO corpus_article (sourceType, sourceKey, title, source, url, importedAtSec, " +
                    "licenseNote, contentHash) VALUES ('guardian', 'world/2026/dec/01', '标题', '卫报', '', " +
                    "1700000001, '', 'hash-b')",
            )
            fail("同一来源的重复导入必须被唯一索引挡住")
        } catch (expected: android.database.sqlite.SQLiteConstraintException) {
            // 覆盖旧文章是先按来源删再加，库里不该同时躺着两条。
        }
        try {
            db.execSQL(
                "INSERT INTO corpus_article (sourceType, sourceKey, title, source, url, importedAtSec, " +
                    "licenseNote, contentHash) VALUES ('url', 'https://example.com/a', '另标题', '', '', " +
                    "1700000002, '', 'hash-a')",
            )
            fail("同一份正文换了个网址也不该重复入库")
        } catch (expected: android.database.sqlite.SQLiteConstraintException) {
            // contentHash 唯一。
        }
        db.close()
    }

    @Test
    fun v1ChainReachesTwentyOneWithoutLosingRows() {
        helper.createDatabase(DB_V1, 1).apply {
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays) " +
                    "VALUES (7, 3, 'reader', 1700000000, 0, 2)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V1, 21, true, *MIGRATIONS)

        db.query("SELECT wordId, preDueEpochSec FROM review_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7L, cursor.getLong(0))
            assertEquals("v1 的老记录没有快照，必须是哨兵值", -1L, cursor.getLong(1))
        }
        for (table in CORPUS_TABLES) {
            db.query("SELECT COUNT(*) FROM `$table`").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
        db.close()
    }

    private companion object {
        const val DB_V20 = "corpus-migration-20.db"
        const val DB_V1 = "corpus-migration-1.db"

        val CORPUS_TABLES = listOf(
            "corpus_article",
            "corpus_sentence",
            "corpus_token",
            "corpus_chunk",
            "corpus_practice",
            "corpus_explain",
        )
    }
}
