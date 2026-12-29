package com.example.habittracker.sync

import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.entity.*
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.junit.Assert.*
import org.junit.Test

class RehearsalTest {
    private val date = "2026-03-02"
    private val data = BackupManager.BackupData(
        listOf(HabitEntity(2, "Private", "T", 42, createdDate = date),
            HabitEntity(1, "Other", "T", 42, createdDate = date)),
        listOf(HabitEntryEntity(1, 2, date, true, 60)), emptyList(), emptyList(),
        listOf(WeeklyPlanEntity(1, date, "2026-03-08", date, "APPROVED", "Secret", "NORMAL", 4)),
        listOf(CategoryPlanEntity(1, 1, "HOBBY", "Hobby")), emptyList(),
        listOf(CategoryPlanHabitEntity(1, 1, 99, "Historical", "TIME")),
        listOf(WeeklyPlanEntryEntity(1, 1, 99, date, "TIME", true, 90, 0)))
    private val prepared = BackupManager.PreparedImport(6, data, WeeklyPlanThresholds(45, 75, 100), false)

    @Test fun orderDoesNotMatterAndDeletedHabitIsReportedWithoutText() {
        val result = auditCopy(prepared, data.copy(habits = data.habits.reversed()))
        assertTrue(result.contains("совпали 9 таблиц"))
        assertTrue(result.contains("отсутствующие привычки в планах — 1"))
        assertFalse(result.contains("Private") || result.contains("Secret"))
    }

    @Test fun changedSnapshotFailsEvenWithEqualCounts() {
        val changed = data.weeklyPlanEntries.single().copy(minutesSpent = 60)
        assertTrue(auditCopy(prepared, data.copy(weeklyPlanEntries = listOf(changed))).contains("отличается"))
    }
}
