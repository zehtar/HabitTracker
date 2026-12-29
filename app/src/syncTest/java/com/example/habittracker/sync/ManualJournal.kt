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
    journal.pending()?.let { op ->
        api.put(cursor, op)
        cursor = pull()
        if (journal.pending() != null) stop(Failure.MORE)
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
        if (op == null && dao.queue(id).isNotEmpty()) stop(Failure.CONFLICT)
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

    suspend fun describe(): String {
        val mapping = link() ?: return ""
        val name = if (mapping.deleted) "Удалена на ПК" else dao.habit(mapping.localId)?.name
        return "$name · версия ${mapping.version} · в очереди ${dao.queue(id).size}"
    }

    override suspend fun accept(previous: String?, page: Page, raw: String) {
        val rows = JSONObject(raw).getJSONArray("changes")
        val queued = pending()
        val first = page.changes.firstOrNull()
        if (queued != null && first != null && first.id.toString() == id && first.payload is Habit &&
            queued.operation != first.operationId.toString()) {
            queue.conflict(queued, rows.getJSONObject(0).toString(), first.version)
            stop(Failure.CONFLICT)
        }
        queue.commitPage(previous, page.nextCursor) {
            page.changes.forEach { change ->
                val data = change.payload
                if (change.id.toString() != id || data !is Habit || data.transition != null ||
                    data.finishedPause != null) stop(Failure.FOREIGN)
                val mapping = this@ManualJournal.link() ?: stop(Failure.FOREIGN)
                val local = pending()
                if (change.version != mapping.version + 1) stop(Failure.HISTORY)
                if (local != null && local.operation != change.operationId.toString()) {
                    stop(Failure.CONFLICT)
                }
                if (local != null) queue.confirmOwn(local, change.version)
                if (!change.deleted) {
                    check(editHabit(HabitEntity(mapping.localId, data.name, data.icon, data.color, data.type,
                        data.guideline, data.category, data.priority, data.reset?.toString(), data.created.toString())) == 1)
                }
                check(updateLink(mapping.copy(version = change.version, deleted = change.deleted)) == 1)
            }
        }
    }
}

internal class ManualStore(private val context: Context, private val access: Access) {
    private val key = UUID.nameUUIDFromBytes(("test-v1:" + access.device + access.endpoint.pin).toByteArray()).toString()
    private val prefs = context.getSharedPreferences("manual_checks", Context.MODE_PRIVATE)
    val last get() = prefs.getString(key, null)
    suspend fun run(action: String): String {
        check(context.packageName == "com.example.habittracker.synctest")
        val db = Room.databaseBuilder(context, QueueDatabase::class.java, "manual-$key.db").build()
        return try {
            val journal = ManualJournal(db, History(key, access.device.toString(), null))
            when (action) {
                "prepare" -> journal.prepare()
                "send" -> {
                    check(journal.cursor() != null || journal.pending() != null)
                    val stamp = exchange(HomeTransport().exchangeFor(access), journal)
                    prefs.edit().putString(key, stamp.toString()).apply()
                }
            }
            journal.describe()
        } finally { db.close() }
    }
}
