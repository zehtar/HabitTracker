package com.example.habittracker.sync

import com.example.habittracker.data.backup.BackupManager

import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONArray
import org.json.JSONObject

import java.util.UUID

internal val tables = mapOf("habits" to "habits", "entries" to "habit_entries",
    "reminders" to "habit_reminders", "pauses" to "habit_pauses", "weeklyPlans" to "weekly_plans",
    "categoryPlans" to "category_plans", "categoryTargets" to "category_plan_targets",
    "categoryHabits" to "category_plan_habits", "weeklyPlanEntries" to "weekly_plan_entries")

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
        return UUID.fromString(links.getString(key)).toString()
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
    require(keys.map { UUID.fromString(links.getString(it)) }.toSet().size == keys.size)
    data.put("weeklyPlanThresholds", input.getJSONObject("weeklyPlanThresholds"))
    return JSONObject().put("schema", 1).put("sourceId", source.toString())
        .put("importId", operation.toString()).put("historicalHabitIds", JSONArray(historical))
        .put("data", data).toString()
}

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }
