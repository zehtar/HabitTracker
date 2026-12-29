package com.example.habittracker.sync

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.data.database.entity.HabitEntity
import org.json.JSONObject
import java.util.UUID

internal fun habitSave(habit: HabitEntity, link: Link, device: String): Pending {
    val operation = UUID.randomUUID().toString()
    val fields = JSONObject().put("name", habit.name).put("icon", habit.icon)
        .put("color", habit.color).put("habitType", habit.habitType)
        .put("createdDate", habit.createdDate).put("priority", habit.priority)
        .put("category", habit.category).put("guideline", habit.guideline)
    val body = JSONObject().put("operationId", operation).put("baseVersion", link.version)
        .put("action", "save").put("fields", fields)
    return Pending(history = link.history, device = device, kind = "Habit", remote = link.remote,
        operation = operation, baseVersion = link.version,
        path = "/api/v1/habit-tracker/sync/habits/" + link.remote, body = body.toString())
}

internal class LocalQueue(private val db: QueueDatabase, private val history: History) {
    private val dao = db.operations()

    suspend fun save(habit: HabitEntity, remote: String = UUID.randomUUID().toString()) = db.withTransaction {
        check(dao.history(history.history)?.device == history.device)
        val link = if (habit.id == 0) {
            val id = dao.insertHabit(habit).toInt()
            Link(history.history, "Habit", id, remote, 0, false).also { dao.link(it) }
        } else {
            val existing = requireNotNull(dao.find(history.history, "Habit", remote))
            check(existing.localId == habit.id && !existing.deleted)
            check(dao.editHabit(habit) == 1)
            existing
        }
        // Each earlier save for this entity advances the server version by one.
        val ahead = dao.queue(link.history).count { it.kind == link.kind && it.remote == link.remote }
        dao.enqueue(habitSave(habit, link.copy(version = link.version + ahead), history.device))
        link
    }

    suspend fun next(): Pending? = db.withTransaction {
        val seen = mutableSetOf<Pair<String, String>>()
        dao.queue(history.history).firstOrNull {
            seen.add(it.kind to it.remote) && it.device == history.device &&
                dao.blocked(it.operation) == null &&
                dao.find(it.history, it.kind, it.remote)?.version == it.baseVersion
        }
    }

    suspend fun conflict(op: Pending, serverBody: String, serverVersion: Long) = db.withTransaction {
        check(next() == op)
        dao.conflict(Conflict(op.operation, op.history, op.body, serverBody, serverVersion))
    }

    // Only the incoming page commits the cursor. A lost send response leaves the original body intact.
    suspend fun commitPage(previous: String?, following: String, applyPage: suspend QueueDao.() -> Unit) =
        db.withTransaction {
            val state = requireNotNull(dao.history(history.history))
            check(state.device == history.device && state.cursor == previous && following.isNotBlank())
            dao.applyPage()
            check(dao.advance(state.copy(cursor = following)) == 1)
        }

    suspend fun confirmOwn(op: Pending, version: Long) = db.withTransaction {
        check(next() == op && version == op.baseVersion + 1)
        val link = requireNotNull(dao.find(op.history, op.kind, op.remote))
        check(dao.updateLink(link.copy(version = version)) == 1)
        check(dao.remove(op) == 1)
    }
}

internal class QueueLab(private val context: Context) {
    private val file = "synthetic_queue.db"
    private val mock = context.getSharedPreferences("synthetic_server", Context.MODE_PRIVATE)
    private val scope = History("synthetic-v1", "simulated-device", null)

    private suspend fun <T> open(action: suspend (QueueDatabase) -> T): T {
        check(context.packageName == "com.example.habittracker.synctest")
        if (!context.getDatabasePath(file).exists()) {
            val old = Room.databaseBuilder(context, HabitDatabase::class.java, file).build()
            try {
                old.habitDao().upsertHabit(HabitEntity(id = 1, name = "Контроль", icon = "A", color = 0))
            } finally { old.close() }
        }
        val db = Room.databaseBuilder(context, QueueDatabase::class.java, file)
            .addMigrations(queueMigration, metricsMigration).build()
        return try { action(db) } finally { db.close() }
    }

    suspend fun count() = if (!context.getDatabasePath(file).exists()) 0 else
        open { it.operations().queue(scope.history).size }

    suspend fun step(): String = open { db ->
        val dao = db.operations()
        check(dao.habit(1)?.name == "Контроль")
        if (dao.history(scope.history) == null) dao.start(scope)
        val queue = LocalQueue(db, scope)
        val op = queue.next()
        if (op == null) {
            check(dao.queue(scope.history).isEmpty())
            queue.save(HabitEntity(name = "Тест очереди", icon = "T", color = 4294967295L))
            return@open "Тестовая привычка и операция сохранены вместе. Следующий шаг имитирует потерю ответа."
        }
        if (mock.getString("operation", null) != op.operation) {
            check(mock.edit().putString("operation", op.operation).putString("body", op.body).commit())
            return@open "Имитатор принял запись, ответ потерян. Закройте приложение и повторите шаг."
        }
        check(mock.getString("body", null) == op.body)
        val cursor = dao.history(scope.history)?.cursor
        val following = UUID.randomUUID().toString()
        // Fail between applying the receipt and advancing the cursor, then replay.
        try {
            queue.commitPage(cursor, following) {
                queue.confirmOwn(op, 1)
                throw SimulatedInterruption()
            }
        } catch (_: SimulatedInterruption) {
            check(dao.history(scope.history)?.cursor == cursor && queue.next() == op)
        }
        queue.commitPage(cursor, following) { queue.confirmOwn(op, 1) }
        check(dao.history(scope.history)?.cursor == following && queue.next() == null)
        // Roll back a synthetic conflicting edit. Neither side may disappear or be sent again.
        try {
            db.withTransaction {
                val link = requireNotNull(dao.find(op.history, op.kind, op.remote))
                val habit = requireNotNull(dao.habit(link.localId))
                queue.save(habit.copy(name = "Локальная правка"), link.remote)
                val edit = requireNotNull(queue.next())
                val other = JSONObject().put("name", "Правка на ПК").toString()
                queue.conflict(edit, other, 2)
                val saved = requireNotNull(dao.blocked(edit.operation))
                check(saved.localBody == edit.body && saved.serverBody == other && queue.next() == null)
                throw SimulatedInterruption()
            }
        } catch (_: SimulatedInterruption) {
            check(dao.queue(scope.history).isEmpty())
        }
        "Повтор совпал по ID и содержимому. Откат, фиксация страницы и блокировка конфликта проверены. Очередь пуста."
    }

    private class SimulatedInterruption : Exception()
}
