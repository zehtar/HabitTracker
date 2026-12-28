package com.example.habittracker

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.data.database.entity.HabitEntity
import com.example.habittracker.data.repository.WeeklyPlanRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class BackupRoomTest {
    @Test fun rollbackThenReplaceWithLegacyBackup() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, HabitDatabase::class.java).build()
        try {
            db.habitDao().upsertHabit(HabitEntity(1, "Old", "", 0, category = "HOBBY"))
            WeeklyPlanRepository(db).getOrCreateDraft(LocalDate.parse("2026-12-28"))
            val before = BackupManager.snapshot(db)
            assertTrue(before.categoryHabits.isNotEmpty())
            val copy = BackupManager.decode("""
                {"version":2,"habits":[{"id":1,"name":"New","icon":"","color":0}],"entries":[]}
            """.trimIndent())
            // Force an insertion failure after clearing the tables, bypassing input validation.
            db.openHelper.writableDatabase.execSQL("""
                CREATE TRIGGER reject_new BEFORE INSERT ON habits
                BEGIN SELECT RAISE(ABORT, 'test failure'); END
            """.trimIndent())
            assertTrue(runCatching { BackupManager.replace(db, copy) }.isFailure)
            assertEquals(before, BackupManager.snapshot(db))
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_new")
            BackupManager.replace(db, copy)
            assertEquals(copy.data, BackupManager.snapshot(db))
        } finally {
            db.close()
        }
    }
}
