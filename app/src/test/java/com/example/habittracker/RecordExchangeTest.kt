package com.example.habittracker.sync

import com.example.habittracker.data.database.*
import com.example.habittracker.data.database.entity.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class RecordExchangeTest {
    private val id = UUID.randomUUID().toString()

    @Test fun renameKeepsImmutableFieldsAndRejectsRetyping() {
        val key = DirtyKey(3, "habits", 4, false)
        val card = HabitEntity(4, "Чтение", "C", 4294967295L, createdDate = "2026-03-02")
        val initial = SyncRecord(key.kind, 4, id, 0, "{}")
        val fields = JSONObject(initial.cardEdit(key, card).request!!).getJSONObject("fields")
        val row = initial.copy(version = 1, baseline = fields.toString())
        val update = row.cardEdit(key, card.copy(name = "Книги"))
        val body = JSONObject(update.request!!)
        assertEquals(1L, body.getLong("baseVersion"))
        assertEquals("Книги", body.getJSONObject("fields").getString("name"))
        assertEquals(4294967295L, body.getJSONObject("fields").getLong("color"))
        assertThrows(Stopped::class.java) { row.cardEdit(key, card.copy(habitType = "CHECK")) }
        assertThrows(Stopped::class.java) { row.cardEdit(key, card.copy(streakResetDate = "2026-03-03")) }
    }

    @Test fun removalReusesLastReminderFieldsAndStripsServerMetadata() {
        val key = DirtyKey(8, "habit_reminders", 5, false)
        val row = SyncRecord(key.kind, 5, id, 0, "{}")
        val alarm = HabitReminderEntity(5, 4, 8, 15, true, "DAILY", true)
        val fields = JSONObject(row.alarmEdit(key, alarm).request!!).put("habitId", id).put("version", 1)
        val deletion = row.copy(version = 1, baseline = fields.toString()).alarmEdit(key.copy(removed = true), null)
        val body = JSONObject(deletion.request!!)
        assertTrue(body.getBoolean("deleted"))
        assertEquals(8, body.getInt("hour"))
        assertTrue(body.getBoolean("requireCompletion"))
        assertFalse(body.has("habitId") || body.has("version"))
        assertNotEquals(fields.getString("operationId"), body.getString("operationId"))
    }
}
