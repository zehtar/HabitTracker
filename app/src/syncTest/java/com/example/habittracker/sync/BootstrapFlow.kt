package com.example.habittracker.sync

import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal interface BootstrapApi : Exchange {
    fun post(cursor: String, frozen: Frozen, commit: Boolean): JSONObject
}

internal data class BootstrapView(val stage: String = "new", val text: String = "")

// One isolated source, one writer and one atomic checkpoint for the synthetic diary, links,
// thresholds, queue and import. No production preferences or Room tables are accessed.
internal class BootstrapFlow(private val state: JSONObject, private val save: (String) -> Unit) {
    private val stage get() = state.optString("stage", "new")
    private val frozen get() = Frozen(state.getString("body"))
    private val edits get() = state.getJSONArray("edits")
    private fun persist(next: String) {
        state.put("stage", next)
        save(state.toString())
    }

    fun view(): BootstrapView {
        if (stage == "new") return BootstrapView()
        val message = when (stage) {
            "prepared" -> "Готов к предварительной проверке."
            "ready" -> "ПК проверил снимок. Подтвердите перенос в течение 15 минут."
            "sending" -> "Результат не подтверждён. Повторите с прежним ID без смены привязки."
            "received" -> "Квитанция сохранена. Завершите сверку."
            "done" -> "Сверка пройдена. ПК подтвердил обмен. Очередь пуста."
            else -> stop(Failure.FORMAT)
        }
        val minutes = state.getInt("minutes")
        val original = frozen.data.getJSONArray("habit_entries").getJSONObject(0).getInt("minutesSpent")
        return BootstrapView(stage, "$message\nСнимок — ${frozen.bytes.size} байт · 1 привычка · 2 периода · 1 напоминание" +
            "\nСнимок — $original мин · локально — $minutes мин · в отчёте — 90 + 10 мин (одна удалённая привычка)" +
            "\n1 неделя · 1 категория · 1 цель · пороги 45/75/100 · очередь — ${edits.length()}")
    }

    fun prepare() {
        check(stage == "new")
        state.put("source", UUID.randomUUID().toString()).put("links", JSONObject())
            .put("thresholds", JSONArray(listOf(45, 75, 100))).put("edits", JSONArray())
        edit(30)
    }

    fun edit(minutes: Int) {
        check(stage in setOf("new", "prepared", "ready", "sending"))
        require(minutes in 1..1440)
        val position = state.optLong("position", 0) + 1
        state.put("position", position).put("minutes", minutes)
        edits.put(JSONObject().put("position", position).put("minutes", minutes)
            .put("operation", UUID.randomUUID().toString()))
        if (stage == "sending") persist("sending") else freeze()
    }

    private fun freeze() {
        val t = state.getJSONArray("thresholds")
        val body = buildSnapshot(state.getString("source").uuid(), UUID.randomUUID(),
            state.getJSONObject("links"), artificialDiary(state.getInt("minutes")),
            WeeklyPlanThresholds(t.getInt(0), t.getInt(1), t.getInt(2)))
        state.put("body", body).put("boundary", state.getLong("position"))
        state.remove("previewTime")
        persist("prepared")
    }

    fun preview(api: BootstrapApi, now: Long) {
        check(stage == "prepared" || stage == "ready")
        val first = decodePage(api.page(null))
        if (first.hasMore || first.changes.isNotEmpty()) stop(Failure.NONEMPTY)
        val snapshot = frozen
        val reply = api.post(first.nextCursor, snapshot, false)
        snapshot.verify(reply, false)
        state.put("initial", first.nextCursor).put("previewTime", now)
        persist("ready")
    }

    fun commit(api: BootstrapApi, now: Long) {
        check(stage == "ready" || stage == "sending")
        if (stage == "ready") {
            if (state.getLong("boundary") != state.getLong("position") ||
                now - state.getLong("previewTime") !in 0L until 900000L) {
                freeze()
                stop(Failure.PREVIEW)
            }
            persist("sending")
        }
        val snapshot = frozen
        val receipt = try {
            api.post(state.getString("initial"), snapshot, true)
        } catch (e: Stopped) {
            if (e.reason == Failure.PREVIEW) freeze()
            throw e
        }
        snapshot.verify(receipt, true)
        val later = JSONArray()
        for (edit in edits.objects()) if (edit.getLong("position") > state.getLong("boundary"))
            later.put(edit.put("base", 1L + later.length()))
        val versions = JSONObject()
        for (table in tables.values) for (row in snapshot.data.getJSONArray(table).objects())
            versions.put(row.getString("id"), 1)
        versions.put(THRESHOLDS, 1)
        state.put("receipt", receipt).put("cursor", receipt.getString("nextCursor"))
            .put("versions", versions).put("edits", later)
        persist("received")
    }

    // One small fixture fits in the first page. Unrelated changes stop the experiment.
    fun finish(api: BootstrapApi) {
        check(stage == "received")
        val snapshot = frozen
        val raw = api.page(null)
        val page = decodePage(raw)
        val receipt = state.getJSONObject("receipt")
        verifyInitialFeed(snapshot, raw, page, receipt.getString("nextCursor"))
        val day = snapshot.data.getJSONArray("habit_entries").getJSONObject(0)
        val id = day.getString("id")
        val parent = day.getString("habitId")
        while (true) {
            val cursor = state.getString("cursor")
            val delta = decodePage(api.page(cursor))
            val edit = edits.optJSONObject(0)
            if (delta.hasMore) stop(Failure.MORE)
            if (edit == null) {
                if (delta.changes.isNotEmpty() || delta.nextCursor != cursor) stop(Failure.CONFLICT)
                api.acknowledge(cursor)
                persist("done")
                return
            }
            val operation = edit.getString("operation")
            val base = edit.getLong("base")
            val minutes = edit.getInt("minutes")
            val result = if (delta.changes.isEmpty()) {
                if (delta.nextCursor != cursor) stop(Failure.HISTORY)
                val body = JSONObject().put("operationId", operation).put("baseVersion", base)
                    .put("minutesSpent", minutes).put("count", 0).put("completed", true)
                    .put("deleted", false).put("id", id)
                api.put(cursor, Pending(history = state.getString("source"), device = state.getString("device"),
                    kind = "DailyEntry", remote = id, operation = operation, baseVersion = base,
                    path = "$ROOT/habits/$parent/days/${day.getString("date")}", body = body.toString()))
                decodePage(api.page(cursor))
            } else delta
            val change = result.changes.singleOrNull() ?: stop(Failure.CONFLICT)
            val actual = change.payload as? Day ?: stop(Failure.CONFLICT)
            if (result.hasMore || result.nextCursor == cursor || change.operationId.toString() != operation ||
                change.id.toString() != id || change.version != base + 1 || change.deleted ||
                actual.habitId.toString() != parent || actual.date.toString() != day.getString("date") ||
                actual.minutes != minutes || !actual.completed || actual.count != 0) stop(Failure.CONFLICT)
            state.getJSONObject("versions").put(id, change.version)
            state.put("cursor", result.nextCursor)
            edits.remove(0)
            persist("received")
        }
    }
}

internal fun verifyInitialFeed(snapshot: Frozen, raw: String, page: Page, cursor: String) {
    val rows = JSONObject(raw).getJSONArray("changes")
    if (page.changes.size < 5 || rows.getJSONObject(4).getString("entityType") != "Thresholds" ||
        page.changes.take(5).any { it.version != 1L || it.deleted } ||
        (page.changes.size == 5 && page.nextCursor != cursor)) stop(Failure.HISTORY)
    val payloads = rows.objects().take(5).associate { it.getString("entityType") to it.getJSONObject("payload") }
    val habit = payloads.getValue("Habit")
    val week = payloads.getValue("WeeklyPlan")
    fun compare(table: String, actual: List<JSONObject>) {
        val expected = snapshot.data.getJSONArray(table).objects()
        if (actual.size != expected.size) stop(Failure.FORMAT)
        for (row in expected) {
            val value = actual.singleOrNull { it.getString("id") == row.getString("id") } ?: stop(Failure.FORMAT)
            if (row.keys().asSequence().any { row.get(it) != value.get(it) }) stop(Failure.FORMAT)
        }
    }
    compare("habits", listOf(habit.getJSONObject("habit")))
    compare("habit_pauses", habit.getJSONArray("periods").objects())
    compare("habit_entries", listOf(payloads.getValue("DailyEntry")))
    compare("habit_reminders", listOf(payloads.getValue("Reminder")))
    compare("weekly_plans", listOf(week.getJSONObject("plan")))
    compare("category_plans", week.getJSONArray("categories").objects())
    compare("category_plan_targets", week.getJSONArray("targets").objects())
    compare("category_plan_habits", week.getJSONArray("habits").objects())
    compare("weekly_plan_entries", week.getJSONArray("days").objects())
    val thresholds = payloads.getValue("Thresholds")
    for (field in listOf("partial", "good", "complete"))
        if (thresholds.getInt(field) != snapshot.data.getJSONObject("weeklyPlanThresholds").getInt(field))
            stop(Failure.FORMAT)
}
