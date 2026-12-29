package com.example.habittracker.sync

import com.example.habittracker.data.database.entity.HabitEntity
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val THRESHOLDS = "47db4888-e94a-4473-8dbd-969dedaf1581"
internal const val ROOT = "/api/v1/habit-tracker/sync"

internal fun Pending.validatePath() {
    val id = remote.uuid()
    val expected = when (kind) {
        "Habit" -> "$ROOT/habits/$id"
        "Thresholds" -> "$ROOT/thresholds".also { require(remote == THRESHOLDS) }
        "WeeklyPlan" -> "$ROOT/weeks/$id"
        "DailyEntry", "Reminder" -> {
            val parent = path.removePrefix("$ROOT/habits/").substringBefore('/').uuid()
            if (kind == "Reminder") "$ROOT/habits/$parent/reminders/$id"
            else {
                val date = java.time.LocalDate.parse(path.substringAfterLast('/'))
                require(JSONObject(body).getString("id") == remote)
                "$ROOT/habits/$parent/days/$date"
            }
        }
        else -> stop(Failure.FORMAT)
    }
    require(path == expected)
}

// Repeatable identities per test registration. Dates mirror the completed week in contract v1.
internal class Sample(val state: History) {
    private fun key(label: String) = UUID.nameUUIDFromBytes((state.history + ":" + label).toByteArray()).toString()
    val habit = key("time")
    val day = key("day")
    val reminder = key("reminder")
    val week = key("week")
    val card = HabitEntity(name = "Тест недели", icon = "T", color = 4294967295L,
        category = "PERSONAL_DEVELOPMENT", createdDate = "2026-03-02")
    val ids = mapOf("Habit" to habit, "DailyEntry" to day, "Reminder" to reminder,
        "Thresholds" to THRESHOLDS, "WeeklyPlan" to week)

    fun commands(link: Link): List<Pending> = buildList {
        add(habitSave(card, link, state.device))
        fun command(kind: String, version: Long, path: String, fields: JSONObject) {
            val operation = UUID.randomUUID().toString()
            fields.put("operationId", operation).put("baseVersion", version)
            add(Pending(history = state.history, device = state.device, kind = kind,
                remote = ids.getValue(kind), operation = operation, baseVersion = version,
                path = ROOT + path, body = fields.toString()))
        }
        fun entry(version: Long, minutes: Int) = command("DailyEntry", version,
            "/habits/$habit/days/${card.createdDate}", JSONObject().put("id", day)
                .put("minutesSpent", minutes).put("count", 0).put("completed", true).put("deleted", false))
        entry(0, 90)
        command("Reminder", 0, "/habits/$habit/reminders/$reminder", JSONObject()
            .put("hour", 9).put("minute", 15).put("repeatType", "DAILY").put("enabled", true)
            .put("requireCompletion", true).put("deleted", false))
        command("Thresholds", 0, "/thresholds", JSONObject()
            .put("partial", 45).put("good", 75).put("complete", 100))
        val target = JSONObject().put("type", "TIME").put("value", 60).put("unit", "min")
        val group = JSONObject().put("key", card.category).put("name", "Личное развитие")
            .put("habits", JSONArray().put(habit)).put("targets", JSONArray().put(target))
        command("WeeklyPlan", 0, "/weeks/$week", JSONObject().put("action", "save")
            .put("monday", card.createdDate).put("groups", JSONArray().put(group)))
        command("WeeklyPlan", 1, "/weeks/$week", JSONObject().put("action", "approve")
            .put("note", "Тестовый отчёт").put("selfAssessment", 4))
        listOf("pause", "archive", "restore").forEachIndexed { index, action ->
            command("Habit", index + 1L, "/habits/$habit", JSONObject().put("action", action)
                .put("date", "2026-03-" + (10 + index)))
        }
        // The approved snapshot must still show 90 after the live day becomes 60.
        entry(1, 60)
    }
}
