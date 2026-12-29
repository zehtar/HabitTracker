package com.example.habittracker.sync

import android.content.Context
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.room.Room
import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.syncCreation
import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.util.UUID

// This port never opens a socket or reads a pairing token.
private class TrialServer : BootstrapApi {
    var accepted: Frozen? = null
    var acknowledged = false
    private var preview: String? = null

    private var change: JSONObject? = null
    var writes = 0

    override fun page(cursor: String?): String {
        val changes = JSONArray()
        var next = cursor ?: "start"
        if (cursor == "after" && change != null) {
            changes.put(change)
            next = "day2"
        }
        if (cursor == "day2" && acknowledged) {
            changes.put(event(UUID.randomUUID().toString(), 3, 55))
            next = "day3"
        }
        return JSONObject().put("changes", changes).put("hasMore", false)
            .put("nextCursor", next).toString()
    }

    private fun event(operation: String, version: Int, minutes: Int): JSONObject {
        val original = requireNotNull(accepted).data.getJSONArray("habit_entries").getJSONObject(0)
        val day = JSONObject(original.toString()).put("minutesSpent", minutes)
            .put("version", version).put("deleted", false)
        return JSONObject().put("operationId", operation).put("sequence", version + 4)
            .put("entityType", "DailyEntry").put("entityId", day.getString("id"))
            .put("version", version).put("deleted", false).put("payload", day)
    }
    override fun post(cursor: String, frozen: Frozen, commit: Boolean): JSONObject {
        check(cursor == "start")
        val counts = JSONObject().put("weeklyPlanThresholds", 1)
        for (name in tables.values) counts.put(name, frozen.data.getJSONArray(name).length())
        val response = JSONObject().put("counts", counts).put("sha256", frozen.sha).put("importId", frozen.id)
        if (!commit) {
            check(accepted == null)
            preview = frozen.text
            return response.put("historicalHabits", frozen.historical).put("ready", true)
        }
        check(frozen.text == preview)
        if (accepted == null) {
            accepted = frozen
            stop(Failure.NETWORK)
        }
        check(frozen.text == accepted?.text)
        return response.put("version", 1).put("lastSequence", 5).put("nextCursor", "after")
    }

    override fun acknowledge(cursor: String): OffsetDateTime {
        check(cursor in setOf("after", "day2", "day3") && accepted != null)
        acknowledged = true
        return OffsetDateTime.now()
    }

    override fun put(cursor: String, op: Pending) {
        op.validatePath()
        val body = JSONObject(op.body)
        check(cursor == "after" && op.baseVersion == 1L && body.getInt("minutesSpent") == 45)
        check(writes++ == 0)
        change = event(op.operation, 2, 45)
        stop(Failure.NETWORK)
    }
}

private class TrialSession(context: Context) {
    private val db = Room.inMemoryDatabaseBuilder(context, HabitDatabase::class.java)
        .addCallback(syncCreation).build()
    private val server = TrialServer()
    private val token = Access(Endpoint.parse("https://192.168.0.1:7187",
        java.util.Base64.getEncoder().encodeToString(ByteArray(32))), UUID.randomUUID(), "offline")
    private val transfer = DiaryTransfer(context, token, db, server, "trial-bootstrap-v1") {
        WeeklyPlanThresholds(45, 75, 100)
    }

    suspend fun start() {
        BackupManager.replace(db, BackupManager.PreparedImport(6, artificialDiary(30),
            WeeklyPlanThresholds(45, 75, 100), false))
    }

    suspend fun run(action: String, expected: DiaryState): Pair<DiaryState, String> {
        val result = try {
            transfer.execute(action, expected)
            ""
        } catch (e: Stopped) {
            if (e.reason != Failure.NETWORK || server.accepted == null) throw e
            if (action == "days") {
                check(db.syncMetadata().pendingDay() != null)
                return transfer.view() to "Правка принята, ответ потерян. Повторите обмен отметками."
            }
            check(db.syncMetadata().checkpoint()?.stage == "sending")
            db.habitEntryDao().upsertEntry(artificialDiary(45).entries.single())
            "Ответ потерян намеренно. На телефоне уже 45 минут. Повторите исходный запрос."
        }
        val state = transfer.view()
        if (state.stage != "done") return state to result
        if (action == "days") {
            val cursor = db.syncMetadata().checkpoint()?.cursor
            val minutes = if (cursor == "day3") 55 else 45
            check(server.writes == 1 && db.syncMetadata().outstanding() == 0)
            check(BackupManager.snapshot(db) == artificialDiary(minutes))
            return state to "Обмен проверен. На телефоне $minutes мин. Отправок правки — 1. Отчёт не изменился."
        }
        val data = requireNotNull(server.accepted).data
        check(server.acknowledged && db.syncMetadata().outstanding() == 1)
        check(data.getJSONArray("habit_entries").getJSONObject(0).getInt("minutesSpent") == 30)
        check(BackupManager.snapshot(db) == artificialDiary(45))
        check(data.getJSONArray("weekly_plan_entries").objects().sumOf { it.getInt("minutesSpent") } == 100)
        return state to "Проверка пройдена. В снимке 30 мин, на телефоне 45 мин. Отчёт 90 + 10 мин. Поздняя правка в очереди."
    }

    fun close() = db.close()
}

@Composable
internal fun TrialPanel() {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<TrialSession?>(null) }
    var state by remember { mutableStateOf(DiaryState()) }
    var info by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { session?.close() } }
    Text("Репетиция без сети", style = MaterialTheme.typography.titleLarge)
    Text("Дневник и сервер имитируются в памяти. Привязка и данные приложения не используются.")
    OutlinedButton(onClick = {
        busy = true
        scope.launch {
            try { info = withContext(Dispatchers.IO) { checkExtensions(context) } }
            finally { busy = false }
        }
    }, enabled = !busy) { Text("Проверить планы, паузы и пороги") }
    if (info.isNotEmpty()) Text(info)
    val current = session
    if (current == null) {
        OutlinedButton(onClick = {
            busy = true
            scope.launch {
                val trial = TrialSession(context)
                try {
                    withContext(Dispatchers.IO) { trial.start() }
                    session = trial
                } finally {
                    if (session == null) trial.close()
                    busy = false
                }
            }
        }, enabled = !busy) { Text("Начать репетицию") }
    } else {
        TransferPanel(state, "Имитатор на телефоне", busy) { action, expected ->
            busy = true
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { current.run(action, expected) }
                    state = result.first
                    info = result.second
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    info = "Проверка не пройдена."
                } finally { busy = false }
            }
        }
    }
}
