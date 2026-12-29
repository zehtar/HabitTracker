package com.example.habittracker.sync

import com.example.habittracker.data.database.*
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONObject
import java.util.UUID

internal const val SETTINGS = "weeklyPlanThresholds"
internal fun WeeklyPlanThresholds.fields() = JSONObject().put("partial", partial)
    .put("good", good).put("complete", complete)

internal fun JSONObject.settings() = WeeklyPlanThresholds(getInt("partial"), getInt("good"), getInt("complete"))

internal class ThresholdExchange(private val dao: SyncMetadataDao, private val read: () -> WeeklyPlanThresholds,
    private val write: (WeeklyPlanThresholds, WeeklyPlanThresholds) -> Boolean) {

    suspend fun prepare(): SyncRecord? {
        val old = dao.record(SETTINGS, 1) ?: return null
        val current = read()
        val base = JSONObject(old.baseline)
        if (base.has("before") || base.settings() == current) return null
        val request = current.fields().put("baseVersion", old.version)
            .put("operationId", UUID.randomUUID().toString())
        return old.copy(request = request.toString()).also { dao.saveRecord(it) }
    }

    suspend fun apply(change: Change, data: Thresholds) {
        val old = dao.record(SETTINGS, 1) ?: stop(Failure.HISTORY)
        if (data.id != 1 || change.id.toString() != THRESHOLDS || change.deleted ||
            change.version != old.version + 1) stop(Failure.CONFLICT)
        val next = WeeklyPlanThresholds(data.partial, data.good, data.complete)
        val baseline = next.fields()
        if (old.request != null) {
            val request = JSONObject(old.request)
            if (request.getString("operationId") != change.operationId.toString() ||
                request.settings() != next) stop(Failure.CONFLICT)
        } else {
            val previous = JSONObject(old.baseline)
            val before = previous.optJSONObject("before") ?: previous
            if (before.settings() != read()) stop(Failure.CONFLICT)
            baseline.put("before", before)
        }
        dao.saveRecord(old.copy(version = change.version, request = null, baseline = baseline.toString()))
    }

    // Room commits the intent first. Recovery also handles a crash just after preferences were saved.
    suspend fun flush() {
        val row = dao.record(SETTINGS, 1) ?: return
        val base = JSONObject(row.baseline)
        val before = base.optJSONObject("before") ?: return
        if (!write(before.settings(), base.settings())) stop(Failure.CONFLICT)
        dao.finishSettings(row.version, base.settings().fields().toString())
    }
}
