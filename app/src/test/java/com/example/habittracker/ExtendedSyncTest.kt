package com.example.habittracker.sync

import com.example.habittracker.data.database.PeriodCommand
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExtendedSyncTest {
    @Test fun approvalRequiresFreshDraftAndReopeningComesFirst() {
        assertEquals("reopen", weekAction("APPROVED", "DRAFT", false))
        assertEquals("save", weekAction("DRAFT", "APPROVED", false))
        assertEquals("approve", weekAction("DRAFT", "APPROVED", true))
        assertEquals("save", weekAction("DRAFT", "DRAFT", true))
    }

    @Test fun transitionDoesNotLeakLocalKeysOrInventAnEndDate() {
        val pause = PeriodCommand(7, 4, 19, "pause", "2026-03-10", "2026-03-12", null, false)
        val start = JSONObject(pause.operation(1))
        assertEquals("2026-03-12", start.getString("endDate"))
        val next = JSONObject(pause.copy(action = "archive", end = null).operation(2))
        assertFalse(next.has("endDate") || next.has("local") || next.has("habit"))
        assertEquals(2L, next.getLong("baseVersion"))
        assertNotEquals(start.getString("operationId"), next.getString("operationId"))
    }

    @Test fun invalidServerThresholdsNeverReachPreferences() {
        val values = WeeklyPlanThresholds(35, 75, 95)
        assertEquals(values, values.fields().settings())
        assertThrows(IllegalArgumentException::class.java) { values.fields().put("good", 25).settings() }
    }
}
