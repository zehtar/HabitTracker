package com.example.habittracker.sync

import org.json.JSONObject
import java.util.UUID

internal data class ManualReport(val text: String = "", val actions: Map<String, String> = emptyMap(),
    val warning: String = "", val blocked: Boolean = false)

internal fun Sample.dayEdit(version: Long, minutes: Int?): Pending {
    require(version >= 2 && (minutes == null || minutes >= 0))
    val op = UUID.randomUUID().toString()
    val body = JSONObject().put("operationId", op).put("baseVersion", version).put("id", day)
        .put("minutesSpent", minutes ?: 0).put("completed", (minutes ?: 0) > 0)
        .put("count", 0).put("deleted", minutes == null)
    return Pending(history = state.history, device = state.device, kind = "DailyEntry",
        remote = day, operation = op, baseVersion = version,
        path = "$ROOT/habits/$habit/days/${card.createdDate}", body = body.toString())
}

internal fun JSONObject.dayLabel() =
    if (getBoolean("deleted")) "удалено" else "${getInt("minutesSpent")} мин"

internal class DayTrial(private val dao: QueueDao, private val sample: Sample) {
    private val id = sample.state.history
    private suspend fun link() = dao.find(id, "DailyEntry", sample.day)

    suspend fun report(text: String, verified: Boolean): ManualReport {
        val day = link() ?: return ManualReport(text)
        val ops = dao.queue(id)
        val head = ops.firstOrNull()
        if (head != null) {
            if (head.remote != sample.day || day.version < 2) return ManualReport(text)
            val conflict = dao.blocked(head.operation)
            if (conflict != null) {
                val local = JSONObject(head.body).dayLabel()
                val server = JSONObject(conflict.serverBody).getJSONObject("payload").dayLabel()
                return ManualReport("$text\nКонфликт · телефон — $local, ПК — $server",
                    mapOf("local" to "Оставить с телефона · $local", "remote" to "Принять с ПК · $server"),
                    blocked = true)
            }
            val warning = if (ops.size == 2 && ops.last().baseVersion == head.baseVersion)
                "Проверка конфликта. На ПК отправится 45 мин, на телефоне останется вариант 60 мин."
            else "Тест недели · 02.03.2026. Новое состояние отметки — ${JSONObject(head.body).dayLabel()}."
            return ManualReport("$text\n$warning", warning = warning)
        }
        if (!verified || day.version < 2) return ManualReport(text)
        val actions = if (day.deleted) mapOf("restore" to "Восстановить отметку · 60 мин")
            else mapOf("race" to "Проверить конфликт", "delete" to "Удалить тестовую отметку")
        return ManualReport("$text\nВерсия отметки — ${day.version}", actions)
    }

    // Called inside one Room transaction. The conflict record retains both original bodies.
    suspend fun prepare(action: String) {
        val day = requireNotNull(link())
        when (action) {
            "race" -> {
                // Both edits intentionally start at the same revision, like two offline clients.
                dao.enqueue(sample.dayEdit(day.version, 45))
                dao.enqueue(sample.dayEdit(day.version, 60))
            }
            "delete" -> dao.enqueue(sample.dayEdit(day.version, null))
            "restore" -> dao.enqueue(sample.dayEdit(day.version, 60))
            "local", "remote" -> {
                val op = dao.queue(id).single()
                val conflict = requireNotNull(dao.blocked(op.operation))
                check(conflict.serverVersion == day.version && op.remote == day.remote)
                check(dao.remove(op) == 1)
                if (action == "local") {
                    val body = JSONObject(op.body)
                    val value = if (body.getBoolean("deleted")) null else body.getInt("minutesSpent")
                    dao.enqueue(sample.dayEdit(day.version, value))
                }
            }
            else -> error("Unknown trial action")
        }
    }
}
