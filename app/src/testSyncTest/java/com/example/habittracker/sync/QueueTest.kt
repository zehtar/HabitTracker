package com.example.habittracker.sync

import com.example.habittracker.data.database.entity.HabitEntity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class QueueTest {
    @Test fun savesKeepIndependentBodiesAndLocalIdsStayLocal() {
        val link = Link("demo", "Habit", 77, UUID.randomUUID().toString(), 0, false)
        val habit = HabitEntity(77, "Первая", "T", 4294967295L, createdDate = "2026-03-02")
        val first = habitSave(habit, link, "device")
        val revised = habitSave(habit.copy(name = "Вторая"), link.copy(version = 1), "device")
        val original = JSONObject(first.body)
        assertEquals("/api/v1/habit-tracker/sync/habits/" + link.remote, first.path)
        assertEquals(first.operation, original.getString("operationId"))
        assertEquals("save", original.getString("action"))
        assertEquals(0L, original.getLong("baseVersion"))
        assertEquals(1L, JSONObject(revised.body).getLong("baseVersion"))
        assertNotEquals(first.operation, revised.operation)
        val fields = original.getJSONObject("fields")
        assertFalse(fields.has("id"))
        assertEquals("Первая", fields.getString("name"))
        assertEquals(4294967295L, fields.getLong("color"))
        assertEquals("2026-03-02", fields.getString("createdDate"))
    }
}
