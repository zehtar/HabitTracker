package com.example.habittracker.sync

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime

class SampleTest {
    private val sample = Sample(History("sample", "device", null))
    private val commands = sample.commands(Link("sample", "Habit", 2, sample.habit, 0, false))

    @Test fun onlyContractPathsAndConsecutiveVersions() {
        val versions = mutableMapOf<String, Long>()
        assertEquals(10, commands.size)
        assertEquals(10, commands.map { it.operation }.distinct().size)
        commands.forEach {
            it.validatePath()
            val body = JSONObject(it.body)
            assertEquals(it.operation, body.getString("operationId"))
            assertEquals(versions[it.remote] ?: 0L, it.baseVersion)
            assertEquals(it.baseVersion, body.getLong("baseVersion"))
            versions[it.remote] = it.baseVersion + 1
            assertTrue(runCatching { it.copy(path = it.path + "/ack").validatePath() }.isFailure)
        }
        assertEquals(sample.ids.values.toSet(), versions.keys)
        assertEquals(60, JSONObject(commands.last().body).getInt("minutesSpent"))
    }

    @Test fun lostApprovalReceiptResumesWithoutApprovingTwice() = runBlocking {
        val trace = JSONArray(requireNotNull(javaClass.getResourceAsStream("/contract-v1/responses.json"))
            .bufferedReader().use { it.readText() })
        val rows = (13..15).flatMap { page ->
            val changes = trace.getJSONObject(page).getJSONObject("body").getJSONArray("changes")
            List(changes.length()) { changes.getJSONObject(it) }
        }
        var sent = 0
        var committed = 0
        var acknowledgments = 0
        val journal = object : Journal {
            override suspend fun cursor() = committed.toString()
            override suspend fun pending() = commands.getOrNull(committed)
            override suspend fun accept(previous: String?, page: Page, raw: String) {
                for (change in page.changes) {
                    assertEquals(commands[committed].kind, change.payload.kind)
                    assertEquals(commands[committed].baseVersion + 1, change.version)
                    if (committed == 5) assertEquals(90, (change.payload as Week).days.single().day.minutes)
                    committed++
                }
            }
        }
        val server = object : Exchange {
            override fun page(cursor: String?): String {
                val changes = JSONArray()
                if (sent > committed) {
                    // Contract trace ends in deletion. This scenario edits the same day instead.
                    val row = rows[committed]
                    if (committed == 9) {
                        row.put("deleted", false).getJSONObject("payload").put("deleted", false)
                            .put("minutesSpent", 60).put("completed", true)
                    }
                    changes.put(row)
                }
                return JSONObject().put("changes", changes).put("nextCursor", sent.toString())
                    .put("hasMore", false).toString()
            }
            override fun put(cursor: String, op: Pending) {
                assertEquals(commands[sent], op)
                sent++
                if (sent == 6) stop(Failure.NETWORK)
            }
            override fun acknowledge(cursor: String): OffsetDateTime {
                assertEquals(10, committed)
                acknowledgments++
                return OffsetDateTime.now()
            }
        }
        assertEquals(Failure.NETWORK, (runCatching { exchange(server, journal) }.exceptionOrNull() as Stopped).reason)
        assertEquals(0, acknowledgments)
        assertEquals(5, committed)
        exchange(server, journal)
        assertEquals(10, sent)
        assertEquals(1, acknowledgments)
    }
}
