package com.example.habittracker.sync

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONObject
import java.security.MessageDigest
import java.time.OffsetDateTime

@Entity(tableName = "sync_queue", indices = [Index(value = ["operation"], unique = true)])
data class Pending(@PrimaryKey(autoGenerate = true) val position: Long = 0,
    val history: String, val device: String, val kind: String, val remote: String,
    val operation: String, val baseVersion: Long, val path: String, val body: String)

internal interface Exchange {
    fun page(cursor: String?): String
    fun put(cursor: String, op: Pending)
    fun acknowledge(cursor: String): OffsetDateTime
}

internal interface BootstrapApi : Exchange {
    fun post(cursor: String, frozen: Frozen, commit: Boolean): JSONObject
}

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
