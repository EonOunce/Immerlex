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
 * v23 只长一张 `makeup_state`：补签卡的余额与发放里程从"现推"变成落库。
 * 升级当天一个字段都不该被改写——`daily_loop` 里的打卡事实全部原样，卡账本从空开始。
 */
@RunWith(AndroidJUnit4::class)
class MakeupStateMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ImmerlexDatabase::class.java,
    )

    @Test
    fun v22RowsSurviveAndTheLedgerStartsEmpty() {
        helper.createDatabase(DB_V22, 22).apply {
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays, " +
                    "preState, preDueEpochSec) VALUES (1, 3, 'reader', 1700000000, 2, 12, 1, 1699900000)",
            )
            execSQL("INSERT INTO daily_loop (epochDay, dueCleared, makeupConsumed, quizTotal) VALUES (20762, 1, 0, 17)")
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V22, 23, true, MIGRATION_22_23)

        db.query("SELECT dueCleared, makeupConsumed, quizTotal FROM daily_loop WHERE epochDay = 20762")
            .use { cursor ->
                assertTrue("升级弄丢了打卡事实", cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
                assertEquals(0, cursor.getInt(1))
                assertEquals("当天词数快照不能丢", 17, cursor.getInt(2))
            }
        db.query("SELECT COUNT(*) FROM review_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("升级弄丢了复习记录", 1, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM makeup_state").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("卡账本升级后必须从空开始", 0, cursor.getInt(0))
        }

        db.execSQL("INSERT INTO makeup_state (id, cards, grantFloor, lastStreak) VALUES (1, 2, 14, 20)")
        db.query("SELECT cards, grantFloor, lastStreak FROM makeup_state WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
            assertEquals(14, cursor.getInt(1))
            assertEquals(20, cursor.getInt(2))
        }
        try {
            db.execSQL("INSERT INTO makeup_state (id, cards, grantFloor, lastStreak) VALUES (1, 0, 0, 0)")
            fail("账本只能一行，主键必须挡住第二行")
        } catch (expected: android.database.sqlite.SQLiteConstraintException) {
            // PRIMARY KEY(id)。
        }
        db.close()
    }

    @Test
    fun v1ChainReachesTwentyThreeWithoutLosingRows() {
        helper.createDatabase(DB_V1, 1).apply {
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays) " +
                    "VALUES (7, 3, 'reader', 1700000000, 0, 2)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB_V1, 23, true, *MIGRATIONS)

        db.query("SELECT wordId, preDueEpochSec FROM review_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7L, cursor.getLong(0))
            assertEquals("v1 的老记录没有快照，必须是哨兵值", -1L, cursor.getLong(1))
        }
        db.query("SELECT COUNT(*) FROM makeup_state").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        db.close()
    }

    private companion object {
        const val DB_V22 = "makeup-state-migration-22.db"
        const val DB_V1 = "makeup-state-migration-1.db"
    }
}
