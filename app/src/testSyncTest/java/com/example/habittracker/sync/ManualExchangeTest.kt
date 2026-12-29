package com.example.habittracker.sync

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime

class ManualExchangeTest {
    private val trace = JSONArray(requireNotNull(javaClass.getResourceAsStream("/contract-v1/responses.json"))
        .bufferedReader().use { it.readText() })
    private val change = trace.getJSONObject(13).getJSONObject("body").getJSONArray("changes").getJSONObject(0)
    private var op: Pending? = Pending(history = "test", device = "d", kind = "Habit",
        remote = change.getString("entityId"), operation = change.getString("operationId"),
        baseVersion = 0, path = "test", body = "unchanged")
    private var received = false
    private var lose = false
    private var failCommit = false
    private var puts = 0
    private var acks = 0
    private var saved: String? = null
    private val journal = object : Journal {
        override suspend fun cursor() = saved
        override suspend fun pending() = op
        override suspend fun accept(previous: String?, page: Page, raw: String) {
            assertEquals(saved, previous)
            if (page.changes.isNotEmpty()) {
                if (failCommit) error("interrupted")
                assertEquals(op!!.operation, page.changes.single().operationId.toString())
                op = null
            }
            saved = page.nextCursor
        }
    }
    private val api = object : Exchange {
        override fun page(cursor: String?): String {
            val rows = JSONArray()
            if (received && cursor != "after") rows.put(change)
            return JSONObject().put("changes", rows).put("hasMore", false)
                .put("nextCursor", if (received) "after" else "before").toString()
        }
        override fun put(cursor: String, op: Pending) {
            assertEquals("before", cursor)
            assertEquals("unchanged", op.body)
            puts++
            received = true
            if (lose) stop(Failure.NETWORK)
        }
        override fun acknowledge(cursor: String): OffsetDateTime {
            assertNull(op)
            assertEquals("after", cursor)
            acks++
            return OffsetDateTime.now()
        }
    }

    @Test fun lostResponseIsRecoveredFromJournal() = runBlocking {
        lose = true
        assertTrue(runCatching { exchange(api, journal) }.isFailure)
        assertEquals(0, acks)
        assertNotNull(op)
        exchange(api, journal)
        assertEquals(1, puts)
        assertEquals(1, acks)
    }

    @Test fun interruptedPageDoesNotAcknowledge() = runBlocking {
        failCommit = true
        assertTrue(runCatching { exchange(api, journal) }.isFailure)
        assertEquals("before", saved)
        assertEquals(0, acks)
        failCommit = false
        exchange(api, journal)
        assertEquals(1, puts)
        assertEquals(1, acks)
    }
}
