package com.example.habittracker.sync

import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.entity.*
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

internal val tables = mapOf("habits" to "habits", "entries" to "habit_entries",
    "reminders" to "habit_reminders", "pauses" to "habit_pauses", "weeklyPlans" to "weekly_plans",
    "categoryPlans" to "category_plans", "categoryTargets" to "category_plan_targets",
    "categoryHabits" to "category_plan_habits", "weeklyPlanEntries" to "weekly_plan_entries")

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

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }

internal fun buildSnapshot(source: UUID, operation: UUID, links: JSONObject,
    diary: BackupManager.BackupData, thresholds: WeeklyPlanThresholds): String {
    val input = BackupManager.encode(diary, thresholds)
    require(BackupManager.decode(input.toString()).data == diary)
    val data = JSONObject()
    val refs = mapOf("habitId" to "habits", "weeklyPlanId" to "weekly_plans",
        "categoryPlanId" to "category_plans")
    fun remote(table: String, local: Int): String {
        require(local > 0)
        val key = "$source:$table:$local"
        if (!links.has(key)) links.put(key, UUID.randomUUID().toString())
        return links.getString(key).uuid().toString()
    }
    val historical = sortedSetOf<String>()
    val live = diary.habits.map { it.id }.toSet()
    for ((name, table) in tables) {
        val array = input.getJSONArray(name)
        for (row in array.objects()) {
            row.put("id", remote(table, row.getInt("id")))
            for ((field, parent) in refs) if (row.has(field)) {
                val local = row.getInt(field)
                val uuid = remote(parent, local)
                if (field == "habitId" && local !in live) {
                    require(name == "categoryHabits" || name == "weeklyPlanEntries")
                    historical.add(uuid)
                }
                row.put(field, uuid)
            }
        }
        data.put(table, array)
    }
    val keys = links.keys().asSequence().filter { it.startsWith("$source:") }.toList()
    require(keys.map { links.getString(it).uuid() }.toSet().size == keys.size)
    data.put("weeklyPlanThresholds", input.getJSONObject("weeklyPlanThresholds"))
    return JSONObject().put("schema", 1).put("sourceId", source.toString())
        .put("importId", operation.toString()).put("historicalHabitIds", JSONArray(historical))
        .put("data", data).toString()
}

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
