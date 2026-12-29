package com.example.habittracker.sync

import android.content.Context
import android.util.AtomicFile
import androidx.room.withTransaction
import com.example.habittracker.data.database.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

internal data class DiaryState(val stage: String = "new", val summary: String = "", val operation: String? = null)

internal fun SyncCheckpoint.checkCurrent(snapshot: LocalSnapshot, now: Long) {
    if (source != snapshot.source || boundary != snapshot.boundary ||
        digest != Frozen(snapshot.body).sha || now - checkedAt !in 0L until 900000L) stop(Failure.PREVIEW)
}

internal class DiaryTransfer(private val context: Context, private val access: Access,
    private val db: HabitDatabase = DatabaseProvider.getDatabase(context),
    private val api: BootstrapApi = HomeTransport().exchangeFor(access),
    filename: String = "diary-bootstrap-v1",
    private val thresholds: () -> com.example.habittracker.data.repository.WeeklyPlanThresholds = {
        com.example.habittracker.data.repository.WeeklyPlanEvaluationPreferences.get(context)
    }) {
    private val dao = db.syncMetadata()

    private val file = AtomicFile(File(context.noBackupFilesDir, filename))

    private suspend fun saved(): SyncCheckpoint? = dao.checkpoint()?.also {
        if (it.device != access.device.toString() || it.pin != access.endpoint.pin ||
            it.source != dao.origin()?.source) stop(Failure.HISTORY)
    }

    suspend fun view(): DiaryState {
        val record = saved() ?: return DiaryState()
        val message = when (record.stage) {
            "ready" -> "ПК проверил снимок. Подтверждение действует 15 минут."
            "sending" -> "Результат неизвестен. Повторите исходный запрос без смены привязки."
            "received" -> "Квитанция сохранена. Осталась проверка курсора."
            "done" -> "Первичный перенос завершён. Локальных изменений в очереди — ${dao.outstanding()}."
            else -> stop(Failure.FORMAT)
        }
        return DiaryState(record.stage, message + "\n" + record.summary, record.operation)
    }

    suspend fun execute(action: String, expected: DiaryState) = lock.withLock {
        val previous = saved()
        if (previous?.operation != expected.operation || (previous?.stage ?: "new") != expected.stage)
            stop(Failure.PREVIEW)
        when (action) {
            "preview" -> {
                check(previous == null || previous.stage == "ready")
                val page = decodePage(api.page(null))
                if (page.hasMore || page.changes.isNotEmpty()) stop(Failure.NONEMPTY)
                val snapshot = localSnapshot(context, db, readThresholds = thresholds)
                val body = Frozen(snapshot.body)
                val started = System.currentTimeMillis()
                body.verify(api.post(page.nextCursor, body, false), false)
                fun count(name: String) = body.data.getJSONArray(name).length()
                val summary = "${body.bytes.size} байт · привычки — ${count("habits")} · отметки — ${count("habit_entries")}" +
                    "\nНедели — ${count("weekly_plans")} · снимки дней — ${count("weekly_plan_entries")}" +
                    "\nИсторические привычки — ${body.historical}"
                db.withTransaction {
                    check(saved() == previous && dao.origin()?.source == snapshot.source)
                    dao.checkpoint(SyncCheckpoint(source = snapshot.source, device = access.device.toString(),
                        pin = access.endpoint.pin, operation = body.id, stage = "ready", digest = body.sha,
                        cursor = page.nextCursor, boundary = snapshot.boundary, checkedAt = started, summary = summary))
                }
            }
            "commit" -> {
                val record = requireNotNull(previous)
                check(record.stage == "ready" || record.stage == "sending")
                if (record.stage == "ready") {
                    db.withTransaction {
                        check(saved() == record)
                        val current = localSnapshot(context, db, UUID.fromString(record.operation), thresholds)
                        record.checkCurrent(current, System.currentTimeMillis())
                        val out = file.startWrite()
                        try {
                            out.write(current.body.toByteArray())
                            file.finishWrite(out)
                        } catch (e: Exception) {
                            file.failWrite(out)
                            throw e
                        }
                        dao.checkpoint(record.copy(stage = "sending"))
                    }
                }
                val sending = record.copy(stage = "sending")
                val body = Frozen(file.readFully().toString(Charsets.UTF_8))
                check(body.sha == record.digest && body.id == record.operation && saved() == sending)
                val receipt = try {
                    api.post(record.cursor, body, true)
                } catch (e: Stopped) {
                    if (e.reason == Failure.PREVIEW) {
                        db.withTransaction {
                            check(saved() == sending)
                            dao.forgetCheckpoint()
                        }
                        file.delete()
                    }
                    throw e
                }
                body.verify(receipt, true)
                val received = sending.copy(stage = "received", cursor = receipt.getString("nextCursor"),
                    receipt = receipt.toString())
                db.withTransaction {
                    check(saved() == sending)
                    dao.seedSnapshotDays(body)
                    dao.seedSnapshotRecords(body)
                    dao.checkpoint(received)
                    dao.closeThrough(record.boundary)
                    dao.closePeriods(record.boundary)
                }
                file.delete()
                acknowledge(received)
            }
            "days" -> {
                check(previous?.stage == "done")
                val settings = ThresholdExchange(dao, thresholds) { old, new ->
                    db === DatabaseProvider.getDatabase(context) && com.example.habittracker.data.repository.WeeklyPlanEvaluationPreferences
                        .applyRemote(context, old, new)
                }
                DayExchange(db, api, requireNotNull(previous), settings).run(context)
            }
            "finish" -> acknowledge(requireNotNull(previous))
            else -> error("Invalid transfer action")
        }
    }

    private suspend fun acknowledge(record: SyncCheckpoint) {
        check(record.stage == "received" && saved() == record)
        val delta = decodePage(api.page(record.cursor))
        if (delta.hasMore || delta.changes.isNotEmpty() || delta.nextCursor != record.cursor) stop(Failure.MORE)
        api.acknowledge(record.cursor)
        db.withTransaction {
            check(saved() == record)
            dao.checkpoint(record.copy(stage = "done"))
        }
    }

    private companion object { val lock = Mutex() }
}
