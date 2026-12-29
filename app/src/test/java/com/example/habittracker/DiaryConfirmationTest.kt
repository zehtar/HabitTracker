package com.example.habittracker.sync

import com.example.habittracker.data.database.SyncCheckpoint
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class DiaryConfirmationTest {
    @Test fun staleOrChangedSnapshotNeedsFreshConsent() {
        val id = UUID.randomUUID().toString()
        val body = JSONObject().put("importId", id).put("data", JSONObject())
            .put("historicalHabitIds", org.json.JSONArray()).toString()
        val frozen = Frozen(body)
        val snapshot = LocalSnapshot(body, "original", 42)
        val ready = SyncCheckpoint(source = snapshot.source, device = "device", pin = "pin",
            operation = id, stage = "ready", digest = frozen.sha, cursor = "start", boundary = 42,
            checkedAt = 1000, summary = "")
        ready.checkCurrent(snapshot, 900999)
        fun rejected(other: LocalSnapshot, time: Long) {
            assertEquals(Failure.PREVIEW, assertThrows(Stopped::class.java) {
                ready.checkCurrent(other, time)
            }.reason)
        }
        rejected(snapshot, 901000)
        rejected(snapshot, 999)
        rejected(snapshot.copy(source = "restored"), 1001)
        rejected(snapshot.copy(boundary = 43), 1001)
        rejected(snapshot.copy(body = body + " "), 1001)
    }
}
