package com.example.habittracker.sync

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.*
import com.example.habittracker.data.repository.HabitRepository
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

// Single isolated exercise for the real Room repositories and event handlers.
internal suspend fun checkExtensions(context: Context): String {
    val db = Room.inMemoryDatabaseBuilder(context, HabitDatabase::class.java).addCallback(syncCreation).build()
    var step = "подготовка"
    try {
        val diary = artificialDiary(30)
        var levels = WeeklyPlanThresholds()
        BackupManager.replace(db, BackupManager.PreparedImport(6, diary, levels, false))
        val snapshot = localSnapshot(context, db, readThresholds = { levels })
        val dao = db.syncMetadata()
        val body = Frozen(snapshot.body)
        dao.seedSnapshotRecords(body)
        val state = SyncCheckpoint(source = snapshot.source, device = "test", pin = "local",
            operation = body.id, stage = "done", digest = body.sha, cursor = "first",
            boundary = 0, checkedAt = 0, summary = "")
        val records = RecordExchange(db, state)
        val repository = HabitRepository(db)
        val cardId = requireNotNull(dao.identity("habits", 1)).remote.uuid()
        val card = diary.habits.single()
        step = "пауза и архив"
        repository.pauseHabit(1)
        repository.resumeHabit(1)
        repository.setArchived(1, true)
        repository.setArchived(1, false)
        val periods = listOf(UUID.randomUUID(), UUID.randomUUID())
        listOf("pause", "resume", "archive", "restore").forEachIndexed { index, action ->
            val record = requireNotNull(dao.preparePeriod(Long.MAX_VALUE))
            val request = JSONObject(record.request!!)
            check(request.getString("action") == action)
            val date = LocalDate.parse(request.getString("date"))
            val transition = Period(periods[index / 2], cardId, date, date.takeIf { action == "restore" },
                index >= 2, false, 1L + index % 2, action == "resume")
            val payload = Habit(card.name, card.icon, card.color, card.habitType, card.guideline,
                card.category, card.priority, card.streakResetDate?.let { LocalDate.parse(it) },
                LocalDate.parse(card.createdDate), transition, null)
            db.withTransaction {
                records.apply(Change(index + 1L, request.getString("operationId").uuid(), cardId,
                    index + 2L, false, payload))
            }
        }
        check(dao.nextPeriod(Long.MAX_VALUE) == null && !db.habitPauseDao().isArchived(1))
        step = "пороги"
        val thresholds = ThresholdExchange(dao, { levels }) { old, new ->
            check(old == levels)
            levels = new
            true
        }
        levels = WeeklyPlanThresholds(45, 75, 100)
        val edit = requireNotNull(thresholds.prepare()).pending(state)
        edit.validatePath()
        thresholds.apply(Change(5, edit.operation.uuid(), THRESHOLDS.uuid(), 2, false, Thresholds(1,45,75,100)),
            Thresholds(1,45,75,100))
        val remote = Thresholds(1, 40, 70, 95)
        thresholds.apply(Change(6, UUID.randomUUID(), THRESHOLDS.uuid(), 3, false, remote), remote)
        thresholds.flush()
        check(levels == WeeklyPlanThresholds(40,70,95) && thresholds.prepare() == null)
        step = "недельный план"
        val weeks = WeekExchange(db)
        val monday = LocalDate.parse("2026-03-09")
        val plan = UUID.randomUUID()
        val group = UUID.randomUUID()
        val week = Week(monday, monday.plusDays(6), OffsetDateTime.now().toString(), "DRAFT",
            null, null, null, listOf(Category(group, plan, "Skills", "Навыки")),
            listOf(Member(UUID.randomUUID(), group, cardId, card.name, card.habitType)),
            listOf(Target(UUID.randomUUID(), group, "TIME", 45, "min", 0)), emptyList(), 0, 0)
        db.withTransaction { weeks.apply(Change(7, UUID.randomUUID(), plan, 1, false, week), week) }
        val local = requireNotNull(db.weeklyPlanDao().getByWeekStart(monday.toString()))
        dao.touchWeek(local.id)
        val draft = requireNotNull(weeks.prepare(dao.boundary())).pending(state)
        draft.validatePath()
        check(JSONObject(draft.body).getString("action") == "save")
        db.withTransaction { weeks.apply(Change(8, draft.operation.uuid(), plan, 2, false, week), week) }
        check(dao.nextWeek(Long.MAX_VALUE) == null)
        check(db.weeklyPlanEntryDao().getForPlan(1).sortedBy { it.id } == diary.weeklyPlanEntries)
        check(db.weeklyPlanDao().getById(1) == diary.weeklyPlans.single())
        return "Проверка пройдена. Пауза, архив, возврат, пороги и черновик. Утверждённый отчёт не изменился."
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return "Проверка остановлена · $step · ${e.javaClass.simpleName}"
    } finally { db.close() }
}
