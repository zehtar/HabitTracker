package com.example.habittracker.sync

import com.example.habittracker.data.database.DirtyKey
import com.example.habittracker.data.database.SyncedDay
import com.example.habittracker.data.database.entity.HabitEntryEntity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

class DayExchangeTest {
    private val row = SyncedDay(1, UUID.randomUUID().toString(), UUID.randomUUID().toString(), "2026-03-02", 1)
    private val dirty = DirtyKey(7, "habit_entries", 1, false)

    @Test fun onlyExactJournalMatchCanClearPendingEdit() {
        val sent = row.outgoing(dirty, HabitEntryEntity(1, 1, row.date, false, 45), "TIME")
        val op = JSONObject(sent.body!!).getString("operationId").uuid()
        fun response(minutes: Int, id: UUID = op) = Change(6, id, row.remote.uuid(), 2, false,
            Day(row.habit.uuid(), LocalDate.parse(row.date), true, minutes, 0))
        assertTrue(sent.confirmedBy(response(45)))
        assertFalse(sent.confirmedBy(response(30)))
        assertFalse(sent.confirmedBy(response(45, UUID.randomUUID())))
        assertEquals(7L, sent.position)
    }

    @Test fun zeroAndDeletionStayDistinct() {
        val zero = row.outgoing(dirty, HabitEntryEntity(1, 1, row.date, false, 0), "COUNTER")
        val deleted = row.outgoing(dirty.copy(removed = true), null, "COUNTER")
        assertFalse(JSONObject(zero.body!!).getBoolean("deleted"))
        assertTrue(JSONObject(deleted.body!!).getBoolean("deleted"))
    }
}
