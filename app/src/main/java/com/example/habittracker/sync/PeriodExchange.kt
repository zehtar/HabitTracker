package com.example.habittracker.sync

import com.example.habittracker.data.database.*
import com.example.habittracker.data.database.entity.HabitPauseEntity
import org.json.JSONObject
import java.util.UUID

internal fun PeriodCommand.operation(version: Long): String {
    require(action in setOf("pause", "resume", "archive", "restore"))
    return JSONObject().put("action", action).put("date", date).put("endDate", end)
        .put("operationId", UUID.randomUUID().toString()).put("baseVersion", version).toString()
}

internal suspend fun SyncMetadataDao.preparePeriod(limit: Long): SyncRecord? {
    val event = nextPeriod(limit) ?: return null
    val card = record("habits", event.habit) ?: stop(Failure.CONFLICT)
    if (dirty("habits", event.habit) != null) stop(Failure.CONFLICT)
    return card.copy(position = event.position, request = event.operation(card.version)).also { saveRecord(it) }
}

internal suspend fun HabitDatabase.applyPeriods(habit: Habit, previous: SyncRecord?, remote: String) {
    val dao = syncMetadata()
    val own = previous?.request?.let { JSONObject(it).getString("action") != "save" } == true
    if (!own && habit.transition == null && habit.finishedPause == null && habit.periods.isNullOrEmpty()) return
    val card = previous ?: stop(Failure.CONFLICT)
    val command = if (own) {
        val event = dao.nextPeriod(requireNotNull(card.position)) ?: stop(Failure.CONFLICT)
        if (event.position != card.position || event.habit != card.localId ||
            (event.finished != null) != (habit.finishedPause != null)) stop(Failure.CONFLICT)
        val period = habit.transition ?: stop(Failure.CONFLICT)
        if ((event.action == "archive" || event.action == "restore") != period.archive ||
            event.action == "archive" && event.completed != period.completedAtStart) stop(Failure.CONFLICT)
        event
    } else {
        if (dao.transitioning(card.localId)) stop(Failure.CONFLICT)
        null
    }
    suspend fun apply(p: Period, expected: Int?) {
        val id = p.id.toString()
        val old = dao.remoteRecord(id)
        if (p.habitId.toString() != remote || p.version != (old?.version ?: 0L) + 1 ||
            old != null && (old.kind != "habit_pauses" || old.baseline != remote) ||
            old != null && expected != null && expected != old.localId) stop(Failure.CONFLICT)
        val row = HabitPauseEntity(old?.localId ?: 0, card.localId, p.start.toString(), p.end?.toString(),
            p.archive, p.completedAtStart)
        val local = when {
            expected != null -> expected
            old == null -> {
                if (p.deleted) stop(Failure.CONFLICT)
                habitPauseDao().insertPause(row).toInt()
            }
            else -> {
                if (p.deleted) habitPauseDao().deletePause(old.localId) else dao.upsertPeriod(row)
                old.localId
            }
        }
        if (old == null) {
            dao.unlink("habit_pauses", local)
            dao.assign(listOf(SyncIdentity("habit_pauses", local, id)))
        }
        dao.saveRecord(SyncRecord("habit_pauses", local, id, p.version, remote))
        dao.confirmRecord("habit_pauses", local, command?.position ?: Long.MAX_VALUE)
        if (p.archive) dao.refreshHabitAlarms(card.localId)
    }
    habit.periods?.forEach { apply(it, null) }
    habit.finishedPause?.let { apply(it, command?.finished) }
    habit.transition?.let { apply(it, command?.local) }
    if (command != null) dao.closePeriods(command.position)
}
