package com.immerlex.core.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** v27：长难句跨组连对只留一行；升级后从 0 开始，随整库备份走。 */
@RunWith(AndroidJUnit4::class)
class StudyComboMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ImmerlexDatabase::class.java,
    )

    @Test
    fun v26GainsAnEmptyStudyComboRow() {
        helper.createDatabase(DB_V26, 26).close()
        val db = helper.runMigrationsAndValidate(DB_V26, 27, true, MIGRATION_26_27)
        db.query("SELECT COUNT(*) FROM study_combo").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("升级后还没有连对记录", 0, cursor.getInt(0))
        }
        db.execSQL("INSERT INTO study_combo (id, combo, cycle, updatedAtSec) VALUES (1, 4, 2, 1700000000)")
        db.query("SELECT combo, cycle FROM study_combo WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(4, cursor.getInt(0))
            assertEquals(2, cursor.getInt(1))
        }
        db.close()
    }

    @Test
    fun v1ChainReachesTwentySevenWithoutLosingRows() {
        helper.createDatabase(DB_V1, 1).apply {
            execSQL(
                "INSERT INTO review_logs (wordId, rating, source, reviewEpochSec, elapsedDays, scheduledDays) " +
                    "VALUES (7, 3, 'reader', 1700000000, 0, 2)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(DB_V1, 27, true, *MIGRATIONS)
        db.query("SELECT wordId FROM review_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(7L, cursor.getLong(0))
        }
        db.query("SELECT COUNT(*) FROM study_combo").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        db.close()
    }

    private companion object {
        const val DB_V26 = "study-combo-migration-26.db"
        const val DB_V1 = "study-combo-migration-1.db"
    }
}
