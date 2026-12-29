package com.example.habittracker.sync

import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.entity.*
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

// No file picker or production database is connected to this source.
internal fun artificialDiary(minutes: Int) = BackupManager.BackupData(
    listOf(HabitEntity(1, "Unity", "U", 4294967295L, category = "Skills",
        createdDate = "2025-01-01", streakResetDate = "2026-01-01")),
    listOf(HabitEntryEntity(1, 1, "2026-03-02", true, minutes)),
    listOf(HabitReminderEntity(1, 1, 9, 15, requireCompletion = true)),
    listOf(HabitPauseEntity(1, 1, "2026-02-01", "2026-02-04", true, true),
        HabitPauseEntity(2, 1, "2026-02-10", "2026-02-11")),
    listOf(WeeklyPlanEntity(1, "2026-03-02", "2026-03-08", "2026-03-01T22:15:00",
        "APPROVED", "Пример", "NORMAL", 4)),
    listOf(CategoryPlanEntity(1, 1, "Skills", "Навыки")),
    listOf(CategoryPlanTargetEntity(1, 1, "TIME", 100, "min", 100)),
    listOf(CategoryPlanHabitEntity(1, 1, 1, "Unity", "TIME"),
        CategoryPlanHabitEntity(2, 1, 99, "Удалённая", "TIME")),
    listOf(WeeklyPlanEntryEntity(1, 1, 1, "2026-03-02", "TIME", true, 90, 0),
        WeeklyPlanEntryEntity(2, 1, 99, "2026-03-02", "TIME", true, 10, 0)))



internal class Frozen(val text: String) {
    val bytes = text.toByteArray(Charsets.UTF_8)
    init { if (bytes.size > 16 * 1024 * 1024) stop(Failure.SIZE) }
    val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val request = JSONObject(text)
    val id = request.getString("importId").uuid().toString()
    val data = request.getJSONObject("data")
    val historical = request.getJSONArray("historicalHabitIds").length()
    fun verify(reply: JSONObject, commit: Boolean) {
        val counts = reply.getJSONObject("counts")
        if (reply.getString("importId") != id || reply.getString("sha256") != sha ||
            tables.values.any { counts.getInt(it) != data.getJSONArray(it).length() } ||
            counts.getInt("weeklyPlanThresholds") != 1) stop(Failure.FORMAT)
        if (commit) {
            val events = listOf("habits", "habit_entries", "habit_reminders", "weekly_plans")
                .sumOf { data.getJSONArray(it).length().toLong() } + 1
            if (reply.getLong("version") != 1L || reply.getLong("lastSequence") != events ||
                reply.getString("nextCursor").isBlank()) stop(Failure.FORMAT)
        } else if (!reply.getBoolean("ready") || reply.getInt("historicalHabits") != historical ||
            (reply.optJSONArray("warnings")?.length() ?: 0) > 0) stop(Failure.FORMAT)
    }
}
