package com.example.habittracker.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime

class BootstrapFlowTest {
    private var disk = JSONObject().put("device", "test").toString()
    private fun reopen() = BootstrapFlow(JSONObject(disk)) { disk = it }
    private fun frozen() = Frozen(JSONObject(disk).getString("body"))
    private var sent = mutableListOf<String>()
    private var lose = false
    private var occupied = false
    private var puts = 0
    private var acks = 0
    private var delta: JSONObject? = null
    private val api = object : BootstrapApi {
        override fun post(cursor: String, frozen: Frozen, commit: Boolean): JSONObject {
            assertEquals("start", cursor)
            val counts = JSONObject().put("weeklyPlanThresholds", 1)
            tables.values.forEach { counts.put(it, frozen.data.getJSONArray(it).length()) }
            val response = JSONObject().put("importId", frozen.id).put("sha256", frozen.sha).put("counts", counts)
            if (!commit) return response.put("ready", true).put("historicalHabits", frozen.historical)
            sent.add(frozen.text)
            if (lose) stop(Failure.NETWORK)
            return response.put("nextCursor", "after").put("version", 1).put("lastSequence", 5)
        }

        override fun page(cursor: String?): String {
            val rows = JSONArray()
            var next = cursor ?: "start"
            if (cursor == null && (occupied || sent.isNotEmpty())) {
                val data = frozen().data
                fun row(kind: String, payload: JSONObject, record: JSONObject) {
                    if (kind != "Thresholds") record.put("deleted", false)
                    record.put("version", 1)
                    rows.put(JSONObject().put("entityType", kind).put("sequence", rows.length() + 1)
                        .put("operationId", java.util.UUID.randomUUID().toString()).put("version", 1)
                        .put("entityId", if (kind == "Thresholds") THRESHOLDS else record.getString("id"))
                        .put("deleted", false).put("payload", payload))
                }
                val card = data.getJSONArray("habits").getJSONObject(0)
                val periods = data.getJSONArray("habit_pauses")
                periods.objects().forEach { it.put("version", 1).put("deleted", false) }
                row("Habit", JSONObject().put("habit", card).put("periods", periods), card)
                val entry = data.getJSONArray("habit_entries").getJSONObject(0)
                row("DailyEntry", entry, entry)
                val alarm = data.getJSONArray("habit_reminders").getJSONObject(0)
                row("Reminder", alarm, alarm)
                val plan = data.getJSONArray("weekly_plans").getJSONObject(0)
                row("WeeklyPlan", JSONObject().put("plan", plan).put("categories", data.get("category_plans"))
                    .put("targets", data.get("category_plan_targets")).put("habits", data.get("category_plan_habits"))
                    .put("days", data.get("weekly_plan_entries")), plan)
                val thresholds = data.getJSONObject("weeklyPlanThresholds").put("id", 1)
                row("Thresholds", thresholds, thresholds)
                next = "after"
            }
            if (cursor == "after" && delta != null) {
                rows.put(delta)
                next = "later"
            }
            return JSONObject().put("nextCursor", next).put("hasMore", false).put("changes", rows).toString()
        }

        override fun put(cursor: String, op: Pending) {
            assertEquals("after", cursor)
            assertEquals(1L, op.baseVersion)
            op.validatePath()
            val entry = frozen().data.getJSONArray("habit_entries").getJSONObject(0)
            entry.put("minutesSpent", JSONObject(op.body).getInt("minutesSpent")).put("deleted", false).put("version", 2)
            delta = JSONObject().put("entityType", "DailyEntry").put("sequence", 6)
                .put("operationId", op.operation).put("entityId", op.remote).put("version", 2)
                .put("deleted", false).put("payload", entry)
            puts++
            stop(Failure.NETWORK)
        }
        override fun acknowledge(cursor: String): OffsetDateTime {
            assertEquals("later", cursor)
            acks++
            return OffsetDateTime.now()
        }
    }

    @Test fun replayAfterTwoLostResponsesKeepsLaterEdit() {
        reopen().prepare()
        reopen().preview(api, 0)
        lose = true
        assertEquals(Failure.NETWORK, runCatching { reopen().commit(api, 1) }.reason())
        reopen().edit(45)
        lose = false
        reopen().commit(api, 1_000_000)
        assertEquals(2, sent.size)
        assertEquals(sent.first(), sent.last())
        assertEquals(1, JSONObject(disk).getJSONArray("edits").length())
        assertEquals(Failure.NETWORK, runCatching { reopen().finish(api) }.reason())
        assertEquals(0, acks)
        reopen().finish(api)
        assertEquals("done", reopen().view().stage)
        assertEquals(1, puts)
        assertEquals(1, acks)
        assertEquals(0, JSONObject(disk).getJSONArray("edits").length())
    }

    private fun Result<Unit>.reason() = (exceptionOrNull() as Stopped).reason

    @Test fun editOrExpiryRequiresPreviewAndOccupiedProfileStops() {
        reopen().prepare()
        val before = frozen()
        reopen().preview(api, 0)
        reopen().edit(45)
        assertNotEquals(before.id, frozen().id)
        assertEquals("prepared", reopen().view().stage)
        reopen().preview(api, 0)
        assertEquals(Failure.PREVIEW, runCatching { reopen().commit(api, 900000) }.reason())
        occupied = true
        assertEquals(Failure.NONEMPTY, runCatching { reopen().preview(api, 900001) }.reason())
        assertTrue(sent.isEmpty())
    }
}
