package com.example.habittracker

import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.entity.*
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    private val date = "2026-12-28"
    private val thresholds = WeeklyPlanThresholds(40, 70, 95)
    private val original = BackupManager.BackupData(
        listOf(HabitEntity(1, "Чтение 📚", "📚", 0xFFEEDDCC, createdDate = "2026-12-01")),
        listOf(HabitEntryEntity(1, 1, date, false, 30)),
        listOf(HabitReminderEntity(1, 1, 10, 15)),
        listOf(HabitPauseEntity(1, 1, "2026-12-29", isArchive = true)),
        listOf(WeeklyPlanEntity(1, date, "2027-01-03", date, "APPROVED", "Итог", "NORMAL", 4)),
        listOf(CategoryPlanEntity(1, 1, "HOBBY", "Хобби")),
        listOf(CategoryPlanTargetEntity(1, 1, "TIME", 30, "min", 30)),
        listOf(CategoryPlanHabitEntity(1, 1, 1, "Чтение", "TIME")),
        listOf(WeeklyPlanEntryEntity(1, 1, 1, date, "TIME", false, 30, 0))
    )

    @Test fun roundTripAllTablesAndThresholds() {
        val copy = BackupManager.decode(BackupManager.encode(original, thresholds).toString())
        assertEquals(original, copy.data)
        assertEquals(thresholds, copy.thresholds)
        assertFalse(copy.defaultThresholds)
    }

    @Test fun oldPauseDoesNotBecomeArchive() {
        val root = BackupManager.encode(original, thresholds).put("version", 5)
        root.getJSONArray("pauses").getJSONObject(0).remove("isArchive")
        assertFalse(BackupManager.decode(root.toString()).data.pauses.single().isArchive)
    }

    @Test fun olderVersionsRestoreOnlyDataTheyContain() {
        for (version in 2..4) {
            val root = BackupManager.encode(original, thresholds).put("version", version)
            root.getJSONArray("habits").getJSONObject(0).remove("createdDate")
            if (version < 4) root.remove("weeklyPlanThresholds")
            if (version == 2) {
                listOf("weeklyPlans", "categoryPlans", "categoryTargets", "categoryHabits",
                    "weeklyPlanEntries", "pauses", "reminders").forEach { root.remove(it) }
            }
            val restored = BackupManager.decode(root.toString())
            assertEquals(date, restored.data.habits.single().createdDate)
            assertEquals(if (version < 4) WeeklyPlanThresholds() else thresholds, restored.thresholds)
            assertEquals(version == 2, restored.data.weeklyPlans.isEmpty())
            assertEquals(if (version == 4) 4 else null, restored.data.weeklyPlans.firstOrNull()?.selfAssessment)
        }
    }

    @Test fun rejectBrokenDataBeforeReplacement() {
        fun reject(change: (org.json.JSONObject) -> Unit) {
            val root = BackupManager.encode(original, thresholds)
            change(root)
            assertThrows(IllegalArgumentException::class.java) { BackupManager.decode(root.toString()) }
        }
        reject { it.put("version", 99) }
        reject { it.remove("entries") }
        reject { it.getJSONArray("entries").getJSONObject(0).put("habitId", 42) }
        reject { it.getJSONArray("weeklyPlans").getJSONObject(0).put("status", "UNKNOWN") }
        reject { it.getJSONArray("weeklyPlanEntries").getJSONObject(0).put("date", "2027-01-04") }
        reject { it.getJSONArray("weeklyPlanEntries").getJSONObject(0).put("habitId", 42) }
        reject { it.getJSONObject("weeklyPlanThresholds").put("partial", 99) }
    }
}
