package com.example.habittracker.sync

import androidx.room.withTransaction
import com.example.habittracker.data.database.*
import com.example.habittracker.data.database.entity.HabitEntryEntity
import org.json.JSONObject
import java.util.UUID

internal suspend fun SyncMetadataDao.seedSnapshotDays(body: Frozen) {
    val ids = links().filter { it.kind == "habit_entries" }.associateBy { it.remote }
    seedDays(body.data.getJSONArray("habit_entries").objects().map {
        val remote = it.getString("id")
        SyncedDay(ids.getValue(remote).localId, remote, it.getString("habitId"), it.getString("date"), 1)
    })
}

internal fun SyncedDay.outgoing(change: DirtyKey, entry: HabitEntryEntity?, type: String): SyncedDay {
    if (entry?.date != null && date != entry.date || (entry == null) != change.removed) stop(Failure.CONFLICT)
    val minutes = if (type == "TIME") entry?.minutesSpent ?: 0 else 0
    val count = if (type == "COUNTER") entry?.count ?: 0 else 0
    val complete = when (type) {
        "TIME" -> minutes > 0
        "COUNTER" -> count > 0
        "CHECK" -> entry?.completed == true
        else -> stop(Failure.FORMAT)
    }
    val json = JSONObject().put("operationId", UUID.randomUUID().toString()).put("baseVersion", version)
        .put("id", remote).put("minutesSpent", minutes).put("count", count).put("completed", complete)
        .put("deleted", change.removed)
    return copy(position = change.position, body = json.toString())
}

internal fun SyncedDay.confirmedBy(change: Change): Boolean {
    val day = change.payload as? Day ?: return false
    val request = JSONObject(body ?: return false)
    return change.id.toString() == remote && change.version == version + 1 &&
        change.operationId.toString() == request.getString("operationId") &&
        day.habitId.toString() == habit && day.date.toString() == date &&
        request.getBoolean("deleted") == change.deleted && request.getBoolean("completed") == day.completed &&
        request.getInt("minutesSpent") == day.minutes && request.getInt("count") == day.count
}

// Exchange daily entries, habit cards and reminders. A foreign change stops the page without advancing its cursor.
internal class DayExchange(private val db: HabitDatabase, private val api: BootstrapApi,
    private val initial: SyncCheckpoint, private val settings: ThresholdExchange) {
    private val weeks = WeekExchange(db)
    private val dao = db.syncMetadata()
    private val records = RecordExchange(db, initial)
    private val repository = com.example.habittracker.data.repository.HabitRepository(db)
    private suspend fun current(): SyncCheckpoint {
        val saved = dao.checkpoint() ?: stop(Failure.HISTORY)
        if (saved != initial.copy(cursor = saved.cursor)) stop(Failure.HISTORY)
        return saved
    }

    private suspend fun prepare(limit: Long): SyncedDay? = db.withTransaction {
        current()
        dao.pendingDay()?.let { return@withTransaction it }
        val key = dao.nextDay(limit) ?: return@withTransaction null
        val entry = dao.entry(key.localId)
        val prior = dao.day(key.localId)
        val parent = if (entry == null) prior?.let { dao.parent(it.habit) }
            else dao.identity("habits", entry.habitId)
        if (parent == null || dao.dirty("habits", parent.localId) != null) stop(Failure.CONFLICT)
        val card = dao.card(parent.localId) ?: stop(Failure.CONFLICT)
        val row = prior ?: run {
            val remote = dao.identity("habit_entries", key.localId) ?: SyncIdentity("habit_entries",
                key.localId, UUID.randomUUID().toString()).also { dao.assign(listOf(it)) }
            SyncedDay(key.localId, remote.remote, parent.remote, requireNotNull(entry).date, 0)
        }
        if (row.habit != parent.remote) stop(Failure.CONFLICT)
        row.outgoing(key, entry, card.habitType).also { dao.saveDay(it) }
    }

    private suspend fun addRemote(change: Change, day: Day) {
        if (change.version != 1L || change.deleted) stop(Failure.CONFLICT)
        val habit = day.habitId.toString()
        val date = day.date.toString()
        val parent = dao.parent(habit) ?: stop(Failure.CONFLICT)
        if (dao.card(parent.localId) == null || dao.dirty("habits", parent.localId) != null ||
            db.habitEntryDao().getEntryForDay(parent.localId, date) != null ||
            dao.dayAt(habit, date) != null) stop(Failure.CONFLICT)
        val local = dao.insertRemote(HabitEntryEntity(0, parent.localId, date, day.completed, day.minutes, day.count))
        check(local in 1..Int.MAX_VALUE.toLong())
        val id = local.toInt()
        repository.syncWeeklyPlanEntry(requireNotNull(dao.entry(id)))
        dao.assign(listOf(SyncIdentity("habit_entries", id, change.id.toString())))
        dao.saveDay(SyncedDay(id, change.id.toString(), habit, date, change.version))
        dao.confirmDay(id, Long.MAX_VALUE)
    }

    private suspend fun apply(change: Change) {
        val day = change.payload as? Day ?: stop(Failure.MORE)
        val row = dao.remoteDay(change.id.toString()) ?: return addRemote(change, day)
        if (day.habitId.toString() != row.habit || day.date.toString() != row.date ||
            change.version != row.version + 1) stop(Failure.CONFLICT)
        if (row.body != null) {
            if (!row.confirmedBy(change)) stop(Failure.CONFLICT)
            dao.confirmDay(row.localId, requireNotNull(row.position))
        } else {
            val parent = dao.parent(row.habit) ?: stop(Failure.CONFLICT)
            if (dao.card(parent.localId) == null || dao.dirty("habits", parent.localId) != null ||
                dao.dirty("habit_entries", row.localId) != null) stop(Failure.CONFLICT)
            val existing = db.habitEntryDao().getEntryForDay(parent.localId, row.date)
            if (existing != null && existing.id != row.localId) stop(Failure.CONFLICT)
            if (change.deleted) {
                dao.dropEntry(row.localId)
                dao.removeDraftEntry(parent.localId, row.date)
            } else repository.updateEntry(HabitEntryEntity(row.localId, parent.localId,
                row.date, day.completed, day.minutes, day.count))
            dao.confirmDay(row.localId, Long.MAX_VALUE)
        }
        dao.saveDay(row.copy(version = change.version, position = null, body = null))
    }

    private suspend fun pull(): String {
        repeat(100) {
            val previous = current()
            val page = decodePage(api.page(previous.cursor))
            if ((page.hasMore || page.changes.isNotEmpty()) && previous.cursor == page.nextCursor)
                stop(Failure.FORMAT)
            db.withTransaction {
                check(previous == current())
                page.changes.forEach {
                    when (val payload = it.payload) {
                        is Day -> apply(it)
                        is Thresholds -> settings.apply(it, payload)
                        is Week -> weeks.apply(it, payload)
                        else -> records.apply(it)
                    }
                }
                dao.checkpoint(previous.copy(cursor = page.nextCursor))
            }
            settings.flush()
            if (!page.hasMore) return page.nextCursor
        }
        stop(Failure.MORE)
    }

    suspend fun run(context: android.content.Context) {
        settings.flush()
        val limit = dao.boundary()
        var cursor = pull()
        while (true) {
            val record = db.withTransaction {
                current()
                if (dao.pendingDay() != null) null
                else records.prepare(limit) ?: if (dao.nextDay(limit) != null) null
                else (dao.preparePeriod(limit) ?: settings.prepare() ?: weeks.prepare(limit))?.pending(initial)
            }
            if (record != null) {
                api.put(cursor, record)
                cursor = pull()
                if (dao.pendingRecord() != null) stop(Failure.MORE)
                continue
            }
            val day = prepare(limit) ?: break
            val body = requireNotNull(day.body)
            val op = Pending(history = initial.source, device = initial.device, kind = "DailyEntry",
                remote = day.remote, operation = JSONObject(body).getString("operationId"),
                baseVersion = day.version, path = "$ROOT/habits/${day.habit}/days/${day.date}", body = body)
            api.put(cursor, op)
            cursor = pull()
            if (dao.pendingDay() != null) stop(Failure.MORE)
        }
        records.refreshAlarms(context)
        api.acknowledge(cursor)
    }
}
