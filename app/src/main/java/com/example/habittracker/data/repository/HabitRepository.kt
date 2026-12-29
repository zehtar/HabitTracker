package com.example.habittracker.data.repository

import androidx.room.withTransaction
import com.example.habittracker.data.database.trackPeriod
import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.data.database.entity.*
import com.example.habittracker.ui.model.*
import java.time.LocalDate
import kotlinx.coroutines.flow.*
class HabitRepository(
    private val database: HabitDatabase
) {
    internal val statistics = HabitStatisticsRepository(database)
    private val habitDao = database.habitDao()

    private val habitEntryDao = database.habitEntryDao()

    private val habitReminderDao = database.habitReminderDao()

    private val habitPauseDao = database.habitPauseDao()
    private val weeklyPlanDao = database.weeklyPlanDao()
    private val categoryPlanDao = database.categoryPlanDao()
    private val categoryPlanHabitDao = database.categoryPlanHabitDao()
    private val weeklyPlanEntryDao = database.weeklyPlanEntryDao()

    suspend fun pauseHabit(
        habitId: Int,
        endDate: LocalDate? = null
    ) = database.withTransaction {
        val today = LocalDate.now()

        require(endDate == null || !endDate.isBefore(today)) {
            "Дата окончания паузы не может быть в прошлом"
        }

        val existingPause = habitPauseDao.getActivePause(
            habitId = habitId,
            date = today.toString()
        )

        if (existingPause != null) return@withTransaction

        val local = habitPauseDao.insertPause(
            HabitPauseEntity(
                habitId = habitId,
                startDate = today.toString(),
                endDate = endDate?.toString()
            )
        ).toInt()
        database.trackPeriod(habitId, local, "pause", today.toString(), endDate?.toString())
    }

    fun getPausesForHabit(
        habitId: Int
    ): Flow<List<HabitPauseEntity>> {
        return habitPauseDao.observePausesForHabit(habitId)
    }

    suspend fun getActivePause(
        habitId: Int
    ): HabitPauseEntity? {
        return habitPauseDao.getActivePause(
            habitId = habitId,
            date = LocalDate.now().toString()
        )
    }

    suspend fun setArchived(habitId: Int, archive: Boolean) = database.withTransaction {
        val today = LocalDate.now()
        val habit = habitDao.getHabitById(habitId) ?: return@withTransaction emptyList<HabitReminderEntity>()
        val active = habitPauseDao.getActivePause(habitId, today.toString())
        if (archive) {
            if (active?.isArchive == true) return@withTransaction emptyList()
            if (active != null) finishOrdinaryPause(active, today)
            val archiveRow = HabitPauseEntity(
                habitId = habitId, startDate = today.toString(), isArchive = true,
                completedAtStart = active == null && habit.isCompleted(
                    habitEntryDao.getEntryForDay(habitId, today.toString())
                )
            )
            val local = habitPauseDao.insertPause(archiveRow).toInt()
            database.trackPeriod(habitId, local, "archive", today.toString(),
                finished = active?.id, completed = archiveRow.completedAtStart)
        } else {
            if (active?.isArchive != true) return@withTransaction emptyList()
            habitPauseDao.finishPause(active.id, today.toString())
            database.trackPeriod(habitId, active.id, "restore", today.toString())
        }
        habitReminderDao.getAllRemindersOnce().filter { it.habitId == habitId && it.enabled }
    }

    fun availableHabits() = combine(habitDao.getAllHabits(), habitPauseDao.observeArchivedIds()) { habits, ids ->
        habits.filterNot { it.id in ids }
    }

    suspend fun resumeHabit(habitId: Int) = database.withTransaction {
        val today = LocalDate.now()

        val activePause = habitPauseDao.getActivePause(
            habitId = habitId,
            date = today.toString()
        ) ?: return@withTransaction

        if (!activePause.isArchive) {
            finishOrdinaryPause(activePause, today)
            database.trackPeriod(habitId, activePause.id, "resume", today.toString())
        }
    }

    private suspend fun finishOrdinaryPause(activePause: HabitPauseEntity, today: LocalDate) {
        val startDate = LocalDate.parse(activePause.startDate)

        if (startDate == today) {
            // Если пауза началась сегодня, удаляем её.
            habitPauseDao.deletePause(activePause.id)
        } else {
            // Завершаем паузу вчерашним днём.
            habitPauseDao.finishPause(
                pauseId = activePause.id,
                endDate = today.minusDays(1).toString()
            )
        }
    }

    suspend fun resetHabitStreak(habitId: Int) {
        val habit = habitDao.getHabitById(habitId) ?: return

        habitDao.upsertHabit(
            habit.copy(
                streakResetDate = LocalDate.now().toString()
            )
        )
    }

    fun getHabitsForDate(selectedDate: Flow<LocalDate>): Flow<List<HabitUiModel>> {
        val dailyEntries = selectedDate.flatMapLatest { date ->
            habitEntryDao.getEntriesForDate(date.toString()).map { date to it }
        }
        return combine(
            habitDao.getAllHabits(), dailyEntries, habitPauseDao.getAllPauses()
        ) { habits, (date, entries), pauses ->
            HabitHistory(habits, entries, pauses).day(date).map { row ->
                val habit = row.habit
                val entry = row.entry
                HabitUiModel(
                    id = habit.id,
                    name = habit.name,
                    icon = habit.icon,
                    color = habit.color,
                    completed = row.completed,
                    minutesSpent = entry?.minutesSpent ?: 0,
                    habitType = habit.habitType,
                    guideline = habit.guideline,
                    count = entry?.count ?: 0,
                    category = habit.category,
                    priority = habit.priority,
                    isPaused = row.paused,
                    isArchived = row.archived
                )
            }
        }
    }

    suspend fun updateEntry(entry: HabitEntryEntity) {
        database.withTransaction {
            habitEntryDao.upsertEntry(entry)
            syncWeeklyPlanEntry(entry)
        }
    }

    internal suspend fun syncWeeklyPlanEntry(entry: HabitEntryEntity) {
        val draftPlans = weeklyPlanDao.getDraftPlansForDate(entry.date)

        draftPlans.forEach { plan ->
            val categories = categoryPlanDao.getForWeek(plan.id)

            categories.forEach { category ->
                val habitSnapshot = categoryPlanHabitDao
                    .getForCategory(category.id)
                    .firstOrNull { it.habitId == entry.habitId }

                if (habitSnapshot != null) {
                    weeklyPlanEntryDao.upsertEntry(
                        WeeklyPlanEntryEntity(
                            id = weeklyPlanEntryDao.getForHabitDate(plan.id, entry.habitId, entry.date)?.id ?: 0,
                            weeklyPlanId = plan.id,
                            habitId = entry.habitId,
                            date = entry.date,
                            habitType = habitSnapshot.habitType,
                            completed = entry.completed,
                            minutesSpent = entry.minutesSpent,
                            count = entry.count
                        )
                    )
                }
            }
        }
    }

    suspend fun updateHabit(
        id: Int,
        name: String,
        icon: String,
        color: Long,
        guideline: String?,
        category: String?,
        priority: String
    ) {
        val existingHabit = habitDao.getHabitById(id)
            ?: return

        habitDao.upsertHabit(
            existingHabit.copy(
                name = name,
                icon = icon,
                color = color,
                guideline = guideline,
                category = category,
                priority = priority
            )
        )
    }

    suspend fun addHabit(
        name: String,
        icon: String,
        color: Long,
        habitType: String = "TIME",
        guideline: String? = null,
        category: String? = null,
        priority: String = "IMPORTANT"
    ) {
        habitDao.upsertHabit(
            HabitEntity(
                name = name,
                icon = icon,
                color = color,
                habitType = habitType,
                guideline = guideline,
                category = category,
                priority = priority
            )
        )
    }

    suspend fun deleteHabit(id: Int) {
        database.withTransaction {
            habitEntryDao.deleteEntriesForHabit(id)
            habitPauseDao.deletePausesForHabit(id)
            habitDao.deleteHabitById(id)
        }
    }

    suspend fun updateHabitEntry(
        habitId: Int,
        date: LocalDate,
        completed: Boolean,
        minutesSpent: Int,
        count: Int
    ) {
        database.withTransaction {
            val oldEntry = habitEntryDao.getEntryForDay(
                habitId = habitId,
                date = date.toString()
            )

            val updatedEntry = if (oldEntry != null) {
                oldEntry.copy(
                    completed = completed,
                    minutesSpent = minutesSpent,
                    count = count
                )
            } else {
                HabitEntryEntity(
                    habitId = habitId,
                    date = date.toString(),
                    completed = completed,
                    minutesSpent = minutesSpent,
                    count = count
                )
            }

            habitEntryDao.upsertEntry(updatedEntry)
            syncWeeklyPlanEntry(updatedEntry)
        }
    }

    fun getRemindersForHabit(
        habitId: Int
    ): Flow<List<HabitReminderEntity>> {
        return habitReminderDao.getRemindersForHabit(habitId)
    }

    fun getEnabledReminders(): Flow<List<HabitReminderEntity>> {
        return combine(habitReminderDao.getEnabledReminders(), habitPauseDao.observeArchivedIds()) { reminders, ids ->
            reminders.filterNot { it.habitId in ids }
        }
    }

    suspend fun getReminderById(
        id: Int
    ): HabitReminderEntity? {
        return habitReminderDao.getReminderById(id)
    }

    suspend fun addReminder(
        reminder: HabitReminderEntity
    ): Long {
        return habitReminderDao.insertReminder(reminder)
    }

    suspend fun updateReminder(
        reminder: HabitReminderEntity
    ) {
        habitReminderDao.updateReminder(reminder)
    }

    suspend fun deleteReminder(
        reminder: HabitReminderEntity
    ) {
        habitReminderDao.deleteReminder(reminder)
    }

    suspend fun deleteRemindersForHabit(
        habitId: Int
    ) {
        habitReminderDao.deleteRemindersForHabit(habitId)
    }

    fun getAllHabits(): Flow<List<HabitEntity>> {
        return habitDao.getAllHabits()
    }

    fun getAllReminders(): Flow<List<HabitReminderEntity>> {
        return habitReminderDao.getAllReminders()
    }

}
