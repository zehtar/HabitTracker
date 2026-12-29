package com.example.habittracker.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URLEncoder
import java.util.Base64

class ContractTest {
    private val trace = JSONArray(requireNotNull(javaClass.getResourceAsStream("/contract-v1/responses.json"))
        .bufferedReader().use { it.readText() })
    private val pages = (0 until trace.length()).map { trace.getJSONObject(it) }
        .filter { it.getJSONObject("body").has("changes") }.map { it.getJSONObject("body") }

    @Test fun serverTrace() {
        val parsed = pages.map { decodePage(it.toString()) }
        assertEquals(listOf(0, 4, 4, 2), parsed.map { it.changes.size })
        assertEquals(listOf(false, true, true, false), parsed.map { it.hasMore })
        val changes = parsed.flatMap { it.changes }
        assertEquals((1L..10L).toList(), changes.map { it.sequence })
        val payload = changes.map { it.payload }
        assertEquals(4294967295L, (payload.first() as Habit).color)
        assertNull((payload.first() as Habit).guideline)
        assertEquals(90, (payload[1] as Day).minutes)
        assertTrue((payload[2] as Reminder).enabled)
        assertEquals(45, (payload[3] as Thresholds).partial)
        assertEquals(150, (payload[4] as Week).load)
        assertNotNull((payload[7] as Habit).finishedPause)
        assertNotNull((payload[8] as Habit).transition?.end)
    }

    @Test fun errorsAndFutureVersion() {
        assertEquals(Failure.AUTH, httpFailure(401, "", false))
        assertEquals(Failure.SCOPE, httpFailure(403, "", false))
        assertEquals(Failure.REQUEST, httpFailure(400, "", false))
        assertEquals(Failure.SERVER, httpFailure(503, "", false))
        val errors = (0 until trace.length()).map { trace.getJSONObject(it) }.filter { it.getInt("status") == 409 }
        assertEquals(listOf(Failure.CONFLICT, Failure.MORE),
            errors.map { httpFailure(409, it.getJSONObject("body").toString(), false) })
        val change = pages[1].getJSONArray("changes").getJSONObject(0)
        change.put("sequence", -1L + Int.MAX_VALUE.toLong() * 2)
        val single = pages[1].put("changes", JSONArray().put(change))
        assertTrue(decodePage(single.toString()).changes.single().sequence > Int.MAX_VALUE)
        change.put("entityType", "Future")
        assertEquals(Failure.UNKNOWN_TYPE, assertThrows(Stopped::class.java) { decodePage(single.toString()) }.reason)
    }

    private fun invitation(server: String = "https://192.168.10.5:7187"): String {
        val pin = Base64.getEncoder().encodeToString(ByteArray(32) { -5 })
        return "tailap://pair/v1/" + "A".repeat(48) + "?server=" +
            URLEncoder.encode(server, "UTF-8") + "&spki=" + URLEncoder.encode(pin, "UTF-8")
    }

    @Test fun refusesUnexpectedAddressesAndAmbiguousInvites() {
        val good = invitation()
        assertEquals("192.168.10.5", parseInvitation(good).endpoint.host)
        listOf("https://127.0.0.1:7187", "http://192.168.0.1:7187", "https://example.org:7187",
            "https://10.0.0.1:7187/", "https://user@10.0.0.1:7187", "https://10.0.0.1:7188")
            .forEach { assertThrows(Stopped::class.java) { parseInvitation(invitation(it)) } }
        listOf("$good&server=x", "$good#x", good.replace("/v1/", "/v2/"),
            good.replace("%3A", "%253A"), good.substringBefore("spki=") + "spki=x")
            .forEach { assertThrows(Stopped::class.java) { parseInvitation(it) } }
    }

    @Test fun localFakeDoesNotFollowCursorOrAcceptReadRole() {
        var scope = "sync"
        var calls = 0
        val client = Diagnostics(object : Transport {
            override fun register(invitation: Invitation) = JSONObject()
                .put("scope", scope).put("deviceId", java.util.UUID.randomUUID().toString())
                .put("token", "fixture").toString()
            override fun firstChange(access: Access): String {
                calls++
                if (calls == 1) return pages.first().toString()
                val single = pages[1].getJSONArray("changes").getJSONObject(0)
                return pages[1].put("changes", JSONArray().put(single)).toString()
            }
        })
        val request = parseInvitation(invitation())
        val access = client.pair(request)
        assertFalse(client.hasChanges(access))
        assertTrue(client.hasChanges(access))
        scope = "read"
        assertEquals(Failure.SCOPE, assertThrows(Stopped::class.java) { client.pair(request) }.reason)
        assertEquals(2, calls)
    }
}
