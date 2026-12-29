package com.example.habittracker.sync

import android.content.Context
import com.example.habittracker.data.database.*
import com.example.habittracker.data.database.entity.HabitEntity
import com.example.habittracker.data.database.entity.HabitReminderEntity
import com.example.habittracker.notification.HabitReminderScheduler
import org.json.JSONObject
import java.util.UUID

private const val CARD = "habits"
private const val ALARM = "habit_reminders"

internal suspend fun SyncMetadataDao.seedSnapshotRecords(body: Frozen) {
    val ids = links().associateBy { it.remote }
    saveRecord(SyncRecord(SETTINGS, 1, THRESHOLDS, 1, body.data.getJSONObject(SETTINGS).toString()))
    for (kind in listOf(CARD, ALARM, "habit_pauses", "weekly_plans")) {
        seedRecords(body.data.getJSONArray(kind).objects().map { row ->
            val remote = row.getString("id")
            val identity = ids.getValue(remote)
            check(identity.kind == kind)
            SyncRecord(kind, identity.localId, remote, 1,
                if (kind == "habit_pauses") row.getString("habitId") else row.toString())
        })
    }
}

private fun HabitEntity.fields() = JSONObject().put("name", name).put("icon", icon)
    .put("color", color).put("habitType", habitType).put("createdDate", createdDate)
    .put("priority", priority).put("guideline", guideline ?: JSONObject.NULL)
    .put("category", category ?: JSONObject.NULL)

private fun HabitReminderEntity.fields() = JSONObject().put("hour", hour).put("minute", minute)
    .put("repeatType", repeatType).put("enabled", enabled).put("requireCompletion", requireCompletion)

private fun SyncRecord.freeze(key: DirtyKey, payload: JSONObject) = copy(position = key.position,
    request = payload.put("operationId", UUID.randomUUID().toString()).put("baseVersion", version).toString())

internal fun SyncRecord.cardEdit(key: DirtyKey, card: HabitEntity): SyncRecord {
    val old = JSONObject(baseline)
    if (version > 0 && (old.getString("habitType") != card.habitType ||
            old.getString("createdDate") != card.createdDate)) stop(Failure.CONFLICT)
    if ((if (old.isNull("streakResetDate")) "" else old.getString("streakResetDate")) != card.streakResetDate.orEmpty()) stop(Failure.MORE)
    return freeze(key, JSONObject().put("action", "save").put("fields", card.fields()))
}

internal fun SyncRecord.alarmEdit(key: DirtyKey, alarm: HabitReminderEntity?): SyncRecord {
    if (key.removed != (alarm == null)) stop(Failure.CONFLICT)
    val old = JSONObject(baseline)
    val fields = alarm?.fields() ?: JSONObject().apply {
        for (name in listOf("hour", "minute", "repeatType", "enabled", "requireCompletion")) put(name, old.get(name))
    }
    return freeze(key, fields.put("deleted", key.removed))
}

internal fun SyncRecord.pending(state: SyncCheckpoint): Pending {
    val (type, path) = when (kind) {
        CARD -> "Habit" to "$ROOT/habits/$remote"
        ALARM -> "Reminder" to "$ROOT/habits/${JSONObject(baseline).getString("habitId")}/reminders/$remote"
        "weekly_plans" -> "WeeklyPlan" to "$ROOT/weeks/$remote"
        SETTINGS -> "Thresholds" to "$ROOT/thresholds"
        else -> stop(Failure.FORMAT)
    }
    val body = requireNotNull(request)
    return Pending(history = state.source, device = state.device, kind = type,
        remote = remote, operation = JSONObject(body).getString("operationId"),
        baseVersion = version, path = path, body = body)
}

internal class RecordExchange(private val db: HabitDatabase, private val state: SyncCheckpoint) {
    private val dao = db.syncMetadata()
    private val reminders = db.habitReminderDao()

    private suspend fun parent(remote: String): Int {
        val link = dao.parent(remote) ?: stop(Failure.CONFLICT)
        if (dao.card(link.localId) == null || dao.dirty(CARD, link.localId) != null) stop(Failure.CONFLICT)
        return link.localId
    }

    suspend fun prepare(limit: Long): Pending? {
        dao.pendingRecord()?.let { return it.pending(state) }
        while (true) {
            val key = dao.nextRecord(limit) ?: return null
            val prior = dao.record(key.kind, key.localId)
            if (key.removed && prior == null && dao.identity(key.kind, key.localId) == null) {
                dao.confirmRecord(key.kind, key.localId, key.position)
                continue
            }
            if (key.kind == CARD && key.removed) stop(Failure.MORE)
            val alarm = if (key.kind == ALARM) reminders.getReminderById(key.localId) else null
            val baseline = prior?.let { JSONObject(it.baseline) } ?: JSONObject()
            if (key.kind == ALARM) {
                val remote = alarm?.let { dao.identity(CARD, it.habitId)?.remote }
                    ?: baseline.optString("habitId", "")
                val local = parent(remote)
                if ((alarm != null && local != alarm.habitId) ||
                    (prior != null && baseline.getString("habitId") != remote)) stop(Failure.CONFLICT)
                baseline.put("habitId", remote)
            }
            val row = prior ?: run {
                val identity = dao.identity(key.kind, key.localId) ?: SyncIdentity(key.kind, key.localId,
                    UUID.randomUUID().toString()).also { dao.assign(listOf(it)) }
                SyncRecord(key.kind, key.localId, identity.remote, 0, baseline.toString())
            }
            val frozen = if (key.kind == CARD) row.cardEdit(key, dao.card(key.localId) ?: stop(Failure.CONFLICT))
                else row.alarmEdit(key, alarm)
            dao.saveRecord(frozen)
            return frozen.pending(state)
        }
    }

    suspend fun apply(change: Change) {
        val remote = change.id.toString()
        val previous = dao.remoteRecord(remote)
        val kind = if (change.payload is Habit) CARD else ALARM
        if (change.version != (previous?.version ?: 0L) + 1 || previous != null && previous.kind != kind)
            stop(Failure.CONFLICT)
        val own = previous?.request?.let { JSONObject(it) }
        if (own != null && own.getString("operationId") != change.operationId.toString()) stop(Failure.CONFLICT)
        if (previous != null && own == null && dao.dirty(kind, previous.localId) != null) stop(Failure.CONFLICT)
        val id: Int
        val baseline: JSONObject
        when (val payload = change.payload) {
            is Habit -> {
                if (change.deleted) stop(Failure.MORE)
                db.applyPeriods(payload, previous, remote)
                val entity = HabitEntity(previous?.localId ?: 0, payload.name, payload.icon, payload.color,
                    payload.type, payload.guideline, payload.category, payload.priority, payload.reset?.toString(),
                    payload.created.toString())
                val fields = entity.fields()
                if (previous != null && previous.version > 0) {
                    val old = JSONObject(previous.baseline)
                    if (old.getString("habitType") != entity.habitType ||
                        old.getString("createdDate") != entity.createdDate ||
                        (if (old.isNull("streakResetDate")) "" else old.getString("streakResetDate")) != entity.streakResetDate.orEmpty()) stop(Failure.CONFLICT)
                }
                if (own?.optString("action") == "save") verifyFields(fields, own.getJSONObject("fields"))
                if (previous == null) id = dao.insertCard(entity).toInt()
                else {
                    id = previous.localId
                    if (own == null) db.habitDao().upsertHabit(entity)
                }
                baseline = fields.put("streakResetDate", entity.streakResetDate ?: JSONObject.NULL)
            }
            is Reminder -> {
                val habit = payload.habitId.toString()
                if (previous != null && JSONObject(previous.baseline).getString("habitId") != habit)
                    stop(Failure.CONFLICT)
                val habitId = if (own == null) parent(habit) else dao.parent(habit)?.localId ?: stop(Failure.CONFLICT)
                val entity = HabitReminderEntity(previous?.localId ?: 0, habitId, payload.hour,
                    payload.minute, payload.enabled, payload.repeat, payload.requireCompletion)
                baseline = entity.fields().put("deleted", change.deleted)
                if (own != null) verifyFields(baseline, own)
                if (previous == null) {
                    if (change.deleted) stop(Failure.CONFLICT)
                    id = reminders.insertReminder(entity).toInt()
                } else {
                    id = previous.localId
                    if (own == null) {
                        if (change.deleted) reminders.deleteReminder(entity)
                        else if (reminders.getReminderById(id) == null) reminders.insertReminder(entity)
                        else reminders.updateReminder(entity)
                    }
                }
                baseline.put("habitId", habit)
            }
            else -> stop(Failure.MORE)
        }
        check(id > 0)
        if (previous == null) dao.assign(listOf(SyncIdentity(kind, id, remote)))
        dao.saveRecord(SyncRecord(kind, id, remote, change.version, baseline.toString(),
            refreshAlarm = kind == ALARM && (own == null || previous?.refreshAlarm == true)))
        dao.confirmRecord(kind, id, previous?.position ?: Long.MAX_VALUE)
    }

    private fun verifyFields(actual: JSONObject, expected: JSONObject) {
        if (actual.keys().asSequence().any { actual.get(it) != expected.get(it) }) stop(Failure.CONFLICT)
    }

    suspend fun refreshAlarms(context: Context) {
        val scheduler = HabitReminderScheduler(context)
        for (item in dao.alarms()) {
            val alarm = reminders.getReminderById(item.localId)
            scheduler.cancelReminder(item.localId)
            if (alarm != null && alarm.enabled && !db.habitPauseDao().isArchived(alarm.habitId))
                scheduler.scheduleReminder(alarm)
            dao.alarmDone(item.localId, item.version)
        }
    }
}
