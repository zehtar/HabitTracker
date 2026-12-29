package com.example.habittracker.sync

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class DayTrialTest {
    private val sample = Sample(History("history", "device", null))
    private var day = Link("history", "DailyEntry", 1, sample.day, 2, false)
    private val queue = mutableListOf<Pending>()
    private var conflict: Conflict? = null
    private val dao = Proxy.newProxyInstance(QueueDao::class.java.classLoader,
        arrayOf(QueueDao::class.java)) { _, method, args ->
        when (method.name) {
            "find" -> day
            "queue" -> queue.toList()
            "enqueue" -> { queue.add(args[0] as Pending); Unit }
            "remove" -> if (queue.remove(args[0])) 1 else 0
            "blocked" -> conflict?.takeIf { it.operation == args[0] }
            else -> error(method.name)
        }
    } as QueueDao

    private suspend fun collide(): Pending {
        DayTrial(dao, sample).prepare("race")
        assertEquals(listOf(2L, 2L), queue.map { it.baseVersion })
        val accepted = queue.removeAt(0)
        val local = queue.single()
        day = day.copy(version = 3)
        conflict = Conflict(local.operation, day.history, local.body,
            JSONObject().put("payload", JSONObject(accepted.body)).toString(), day.version)
        val report = DayTrial(dao, sample).report("", false)
        assertTrue(report.blocked)
        assertTrue(report.actions.getValue("remote").contains("45 мин"))
        assertTrue(report.actions.getValue("local").contains("60 мин"))
        return local
    }

    @Test fun localChoiceRebasesOnceOnAcceptedVersion() = runBlocking {
        val old = collide()
        DayTrial(dao, sample).prepare("local")
        val next = queue.single()
        assertNotEquals(old.operation, next.operation)
        assertEquals(3L, next.baseVersion)
        assertEquals(60, JSONObject(next.body).getInt("minutesSpent"))
        assertEquals(old.body, conflict!!.localBody)
        next.validatePath()
    }

    @Test fun serverChoiceNeedsNoWrite() = runBlocking {
        collide()
        DayTrial(dao, sample).prepare("remote")
        assertTrue(queue.isEmpty())
    }

    @Test fun tombstoneIsNotZeroAndRestoreKeepsIdentity() = runBlocking {
        val trial = DayTrial(dao, sample)
        assertTrue(trial.report("", false).actions.isEmpty())
        trial.prepare("delete")
        val deletion = queue.removeAt(0)
        val body = JSONObject(deletion.body)
        assertTrue(body.getBoolean("deleted"))
        assertFalse(body.getBoolean("completed"))
        assertEquals(0, body.getInt("minutesSpent"))
        assertFalse(JSONObject(sample.dayEdit(2, 0).body).getBoolean("deleted"))
        day = day.copy(deleted = true, version = 3)
        assertEquals(setOf("restore"), trial.report("", true).actions.keys)
        trial.prepare("restore")
        val restored = queue.single()
        assertEquals(deletion.remote, restored.remote)
        assertEquals(deletion.path, restored.path)
        assertEquals(3L, restored.baseVersion)
        assertFalse(JSONObject(restored.body).getBoolean("deleted"))
        restored.validatePath()
    }
}
