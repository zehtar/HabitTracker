package com.example.habittracker.sync

import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class BootstrapTest {
    private fun fixture(name: String) = requireNotNull(javaClass.getResourceAsStream("/bootstrap/$name.json"))
        .bufferedReader().use { it.readText() }

    @Test fun serverFixturesAndPeriodSemantics() {
        val frozen = Frozen(fixture("snapshot"))
        val exchange = JSONObject(fixture("exchange"))
        frozen.verify(exchange.getJSONObject("preview"), false)
        frozen.verify(exchange.getJSONObject("receipt"), true)
        val feed = decodePage(fixture("bootstrap-feed"))
        verifyInitialFeed(frozen, fixture("bootstrap-feed"), feed, feed.nextCursor)
        assertEquals(2, (feed.changes.first().payload as Habit).periods!!.size)
        val week = feed.changes[3].payload as Week
        assertEquals("2026-03-01T22:15:00", week.created)
        assertEquals(listOf(10, 90), week.days.map { it.day.minutes }.sorted())
        val row = JSONObject(fixture("empty-periods"))
        fun parse() = decodePage("""{"changes":[$row],"hasMore":false,"nextCursor":"a"}""")
            .changes.single().payload as Habit
        assertTrue(parse().periods!!.isEmpty())
        row.getJSONObject("payload").remove("periods")
        assertNull(parse().periods)
    }

    @Test fun mismatchedPreviewReceiptAndHistoricalDataAreRejected() {
        val frozen = Frozen(fixture("snapshot"))
        val exchange = JSONObject(fixture("exchange"))
        val preview = exchange.getJSONObject("preview").put("sha256", "wrong")
        val receipt = exchange.getJSONObject("receipt").put("lastSequence", 4)
        assertThrows(Stopped::class.java) { frozen.verify(preview, false) }
        assertThrows(Stopped::class.java) { frozen.verify(receipt, true) }
        val raw = JSONObject(fixture("bootstrap-feed"))
        raw.getJSONArray("changes").getJSONObject(3).getJSONObject("payload")
            .getJSONArray("days").getJSONObject(0).put("minutesSpent", 7)
        val page = decodePage(raw.toString())
        assertThrows(Stopped::class.java) { verifyInitialFeed(frozen, raw.toString(), page, page.nextCursor) }
    }

    @Test fun androidSnapshotForIsolatedServer() {
        if (System.getenv("TAILAP_VERIFY_ANDROID_FEED") == "1") {
            val folder = File("build/bootstrap-check/roundtrip")
            val body = Frozen(File(folder, "snapshot.json").readText())
            val raw = File(folder, "feed.json").readText()
            val page = decodePage(raw)
            verifyInitialFeed(body, raw, page, page.nextCursor)
        }
        val source = UUID.randomUUID()
        val links = JSONObject()
        fun make() = Frozen(buildSnapshot(source, UUID.randomUUID(), links, artificialDiary(30),
            WeeklyPlanThresholds(45, 75, 100)))
        val first = make()
        val second = make()
        assertNotEquals(first.id, second.id)
        assertEquals(first.data.toString(), second.data.toString())
        assertEquals(1, first.historical)
        assertEquals(13, links.length())
        File("build/bootstrap-check/snapshot.json").apply {
            parentFile.mkdirs()
            writeBytes(first.bytes)
        }
    }
}
