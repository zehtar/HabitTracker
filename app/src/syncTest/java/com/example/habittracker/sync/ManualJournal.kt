package com.example.habittracker.sync

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.example.habittracker.data.database.entity.HabitEntity
import org.json.JSONObject
import java.time.OffsetDateTime
import java.util.UUID

internal interface Exchange {
    fun page(cursor: String?): String
    fun put(cursor: String, op: Pending)
    fun acknowledge(cursor: String): OffsetDateTime
}

internal interface Journal {
    suspend fun cursor(): String?
    suspend fun accept(previous: String?, page: Page, raw: String)
    suspend fun pending(): Pending?
}

// A receipt never advances the cursor. Only the matching journal entry removes the operation.
internal suspend fun exchange(api: Exchange, journal: Journal): OffsetDateTime {
    suspend fun pull(): String {
        repeat(100) {
            val previous = journal.cursor()
            val raw = api.page(previous)
            val page = decodePage(raw)
            if (page.nextCursor == previous && (page.hasMore || page.changes.isNotEmpty())) stop(Failure.FORMAT)
            journal.accept(previous, page, raw)
            if (!page.hasMore) return page.nextCursor
        }
        stop(Failure.MORE)
    }
    var cursor = pull()
    while (true) {
        val op = journal.pending() ?: break
        api.put(cursor, op)
        cursor = pull()
        if (journal.pending()?.operation == op.operation) stop(Failure.MORE)
    }
    return api.acknowledge(cursor)
}

internal class ManualJournal(private val db: QueueDatabase, private val state: History) : Journal {
    private val dao = db.operations()
    private val queue = LocalQueue(db, state)
    private val id = state.history
    private suspend fun link() = dao.find(id, "Habit", id)
    override suspend fun cursor() = dao.history(id)?.cursor
    override suspend fun pending(): Pending? {
        val op = queue.next()
        if (op != dao.queue(id).firstOrNull()) stop(Failure.CONFLICT)
        return op
    }

    suspend fun prepare() = db.withTransaction {
        if (dao.history(id) == null) dao.start(state)
        if (pending() != null) return@withTransaction
        val mapping = link()
        if (mapping == null) {
            queue.save(HabitEntity(name = "Тест связи", icon = "T", color = 4294967295L), id)
        } else {
            if (mapping.deleted) stop(Failure.CONFLICT)
            val old = requireNotNull(dao.habit(mapping.localId))
            queue.save(old.copy(name = "Тест связи · ${mapping.version + 1}"), id)
        }
    }

    private val sample = Sample(state)
    private val projection = SampleProjection(dao, sample)

    suspend fun prepareSample() = db.withTransaction {
        if (dao.history(id) == null) dao.start(state)
        if (dao.find(id, "Habit", sample.habit) != null) return@withTransaction
        if (pending() != null) stop(Failure.MORE)
        val local = dao.insertHabit(sample.card).toInt()
        sample.ids.forEach { (kind, remote) ->
            dao.link(Link(id, kind, if (kind == "Habit") local else 1, remote, 0, false))
        }
        val link = requireNotNull(dao.find(id, "Habit", sample.habit))
        sample.commands(link).forEach { dao.enqueue(it) }
    }

    private val trial = DayTrial(dao, sample)

    suspend fun prepareTrial(action: String) = db.withTransaction {
        check(action in describe().actions)
        trial.prepare(action)
    }

    suspend fun describe(): ManualReport {
        var verified = false
        val mapping = link()
        val batch = dao.find(id, "Habit", sample.habit)
        if (mapping == null && batch == null) return ManualReport()
        val lines = mutableListOf<String>()
        mapping?.let {
            val name = if (it.deleted) "Удалена на ПК" else dao.habit(it.localId)?.name
            lines += "$name · версия ${it.version}"
        }
        val count = dao.queue(id).size
        lines += "В очереди — $count"
        if (batch != null) {
            if (count > 0) lines += "Тест недели · обмен не завершён"
            else {
                val live = dao.liveDay()?.minutesSpent
                val snapshot = dao.snapshots().singleOrNull()?.minutesSpent
                val actual = dao.goals().singleOrNull()?.actualValue
                val metrics = dao.metrics()
                val periods = dao.periods(batch.localId)
                val alarm = dao.alarm()
                val day = dao.find(id, "DailyEntry", sample.day)
                val deleted = day?.deleted == true
                val expected = when {
                    deleted -> live == null
                    day == null || day.version <= 2 -> live == 60
                    else -> live == 45 || live == 60
                }
                val ok = expected && snapshot == 90 && actual == 90 &&
                    dao.plan()?.status == "APPROVED" && metrics == TestMetrics(1, 45, 75, 100, 100, 150) &&
                    alarm?.hour == 9 && alarm.minute == 15 && alarm.enabled &&
                    periods.size == 2 && periods.all { it.endDate != null } && periods.count { it.isArchive } == 1
                verified = ok
                lines += if (ok) "Тест недели пройден" else "Данные отличаются от контрольных"
                val value = if (deleted) "удалён" else "$live мин"
                lines += "День — $value · снимок — $snapshot мин"
                lines += "Прогресс — ${metrics?.progress}% · нагрузка — ${metrics?.load}%"
            }
        }
        return trial.report(lines.joinToString("\n"), verified)
    }

    override suspend fun accept(previous: String?, page: Page, raw: String) {
        val rows = JSONObject(raw).getJSONArray("changes")
        queue.commitPage(previous, page.nextCursor) {
            page.changes.forEachIndexed { index, change ->
                val kind = change.payload.kind
                val remote = change.id.toString()
                val mapping = find(id, kind, remote) ?: stop(Failure.FOREIGN)
                if (change.version != mapping.version + 1) stop(Failure.HISTORY)
                val local = dao.queue(id).firstOrNull { it.kind == kind && it.remote == remote }
                if (local?.operation == change.operationId.toString()) queue.confirmOwn(local, change.version)
                val stale = dao.queue(id).filter {
                    it.kind == kind && it.remote == remote && it.baseVersion < change.version
                }
                if (stale.isNotEmpty()) {
                    val body = rows.getJSONObject(index).toString()
                    if (remote != sample.day || mapping.version < 2 || stale.size != 1)
                        throw Collision(stale.first(), body, change.version)
                    val op = stale.single()
                    if (blocked(op.operation) != null) stop(Failure.CONFLICT)
                    conflict(Conflict(op.operation, id, op.body, body, change.version))
                }
                projection.apply(change, mapping)
                check(updateLink(mapping.copy(version = change.version, deleted = change.deleted)) == 1)
            }
        }
    }

    private class Collision(val op: Pending, val body: String, val version: Long) : Exception()

    suspend fun recordConflict(error: Exception): Nothing {
        if (error !is Collision) throw error
        db.withTransaction {
            val op = error.op
            if (dao.blocked(op.operation) == null)
                dao.conflict(Conflict(op.operation, id, op.body, error.body, error.version))
        }
        stop(Failure.CONFLICT)
    }
}

internal class ManualStore(private val context: Context, private val access: Access) {
    private val key = UUID.nameUUIDFromBytes(("test-v1:" + access.device + access.endpoint.pin).toByteArray()).toString()
    private val prefs = context.getSharedPreferences("manual_checks", Context.MODE_PRIVATE)
    val last get() = prefs.getString(key, null)
    suspend fun run(action: String): ManualReport {
        check(context.packageName == "com.example.habittracker.synctest")
        val db = Room.databaseBuilder(context, QueueDatabase::class.java, "manual-$key.db").addMigrations(metricsMigration).build()
        return try {
            val journal = ManualJournal(db, History(key, access.device.toString(), null))
            when (action) {
                "prepare" -> journal.prepare()
                "sample" -> journal.prepareSample()
                "race", "delete", "restore", "local", "remote" -> journal.prepareTrial(action)
                "send" -> {
                    check(journal.cursor() != null || journal.pending() != null)
                    val stamp = try { exchange(HomeTransport().exchangeFor(access), journal) }
                    catch (e: Exception) { journal.recordConflict(e) }
                    prefs.edit().putString(key, stamp.toString()).apply()
                }
            }
            journal.describe()
        } finally { db.close() }
    }
}
