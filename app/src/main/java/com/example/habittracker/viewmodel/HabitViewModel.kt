package com.example.habittracker.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.habittracker.data.repository.HabitRepository
import com.example.habittracker.data.repository.getFullStatistics
import com.example.habittracker.ui.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import android.content.Context
import com.example.habittracker.data.database.entity.HabitPauseEntity
import com.example.habittracker.data.database.entity.HabitReminderEntity
import com.example.habittracker.notification.HabitReminderScheduler
import com.example.habittracker.widget.WidgetUpdater
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class HabitViewModel(
    private val repository: HabitRepository,
    private val context: Context
) : ViewModel() {
    private val _weekStart = MutableStateFlow(
        LocalDate.now().with(DayOfWeek.MONDAY)
    )
    val weekStart = _weekStart.asStateFlow()

    private val _selectedDate = MutableStateFlow(LocalDate.now())
    val selectedDate = _selectedDate.asStateFlow()

    val habits = repository.getHabitsForDate(selectedDate)

    val statistics = repository.statistics.getStatistics(
        selectedDate
    )
    private val _selectedFullStatisticsPeriod =
        MutableStateFlow(
            FullStatisticsPeriod.ALL_TIME
        )

    val selectedFullStatisticsPeriod =
        _selectedFullStatisticsPeriod.asStateFlow()

    fun selectFullStatisticsPeriod(
        period: FullStatisticsPeriod
    ) {
        _selectedFullStatisticsPeriod.value = period
    }

    private val _comparisonFirstMonth = MutableStateFlow(LocalDate.now().withDayOfMonth(1).minusMonths(1))
    val comparisonFirstMonth = _comparisonFirstMonth.asStateFlow()
    private val _comparisonSecondMonth = MutableStateFlow(LocalDate.now().withDayOfMonth(1))
    val comparisonSecondMonth = _comparisonSecondMonth.asStateFlow()
    private val _categoryStatisticsMonth = MutableStateFlow(LocalDate.now().withDayOfMonth(1))
    val categoryStatisticsMonth = _categoryStatisticsMonth.asStateFlow()

    fun previousComparisonFirstMonth() { _comparisonFirstMonth.value = _comparisonFirstMonth.value.minusMonths(1) }
    fun nextComparisonFirstMonth() { _comparisonFirstMonth.value = _comparisonFirstMonth.value.plusMonths(1) }
    fun previousComparisonSecondMonth() { _comparisonSecondMonth.value = _comparisonSecondMonth.value.minusMonths(1) }
    fun nextComparisonSecondMonth() { _comparisonSecondMonth.value = _comparisonSecondMonth.value.plusMonths(1) }
    fun previousCategoryStatisticsMonth() { _categoryStatisticsMonth.value = _categoryStatisticsMonth.value.minusMonths(1) }
    fun nextCategoryStatisticsMonth() { _categoryStatisticsMonth.value = _categoryStatisticsMonth.value.plusMonths(1) }

    private val _selectedFullStatisticsHabit =
        MutableStateFlow<Int?>(null)

    val selectedFullStatisticsHabit =
        _selectedFullStatisticsHabit.asStateFlow()

    fun selectFullStatisticsHabit(
        habitId: Int?
    ) {
        _selectedFullStatisticsHabit.value = habitId
    }

    val fullStatistics: StateFlow<FullStatisticsUiModel> =
        repository.statistics
            .getFullStatistics(
                period = selectedFullStatisticsPeriod,
                selectedHabitId = selectedFullStatisticsHabit,
                comparisonFirstMonth = comparisonFirstMonth,
                comparisonSecondMonth = comparisonSecondMonth,
                categoryMonth = categoryStatisticsMonth
            )
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = FullStatisticsUiModel()
            )
    private val _calendarMonth = MutableStateFlow(
        LocalDate.now().withDayOfMonth(1)
    )

    val calendarMonth = _calendarMonth.asStateFlow()

    val calendarStatistics =
        repository.statistics.getCalendarStatistics(
            calendarMonth
        )

    fun nextCalendarMonth() {
        _calendarMonth.value =
            _calendarMonth.value.plusMonths(1)
    }

    fun previousCalendarMonth() {
        _calendarMonth.value =
            _calendarMonth.value.minusMonths(1)
    }
    private val _calendarSelectedDay =
        MutableStateFlow<CalendarDayUiModel?>(null)

    val calendarSelectedDay =
        _calendarSelectedDay.asStateFlow()

    val calendarDayDetails =
        _calendarSelectedDay
            .filterNotNull()
            .flatMapLatest { day ->
                repository.statistics.getCalendarDayDetails(
                    flowOf(day.date)
                )
            }

    fun selectCalendarDay(
        day: CalendarDayUiModel
    ) {
        _calendarSelectedDay.value = day
    }
    val calendarWeekStart =
        _calendarSelectedDay
            .map { day ->
                (day?.date ?: LocalDate.now())
                    .with(DayOfWeek.MONDAY)
            }

    val habitTimeForWeek =
        calendarWeekStart
            .flatMapLatest { weekStart ->
                repository.statistics.getHabitTimeForWeek(
                    flowOf(weekStart)
                )
            }

    val habitTimeForMonth =
        repository.statistics.getHabitTimeForMonth(
            calendarMonth
        )

    fun updateHabit(
        id: Int,
        name: String,
        icon: String,
        color: Long,
        guideline: String?,
        category: String?,
        priority: String
    ) {
        viewModelScope.launch {
            repository.updateHabit(
                id = id,
                name = name,
                icon = icon,
                color = color,
                guideline = guideline,
                category = category,
                priority = priority
            )
            WidgetUpdater.update(context)
        }
    }

    fun addHabit(
        name: String,
        icon: String,
        color: Long,
        habitType: String,
        guideline: String?,
        category: String?,
        priority: String
    ) {
        viewModelScope.launch {
            repository.addHabit(
                name = name,
                icon = icon,
                color = color,
                habitType = habitType,
                guideline = guideline,
                category = category,
                priority = priority
            )
            WidgetUpdater.update(context)
        }
    }

    fun deleteHabit(id: Int) {
        viewModelScope.launch {
            repository.deleteHabit(id)
            WidgetUpdater.update(context)
        }
    }

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
    }

    fun nextWeek() {

        val newWeek = _weekStart.value.plusWeeks(1)

        _weekStart.value = newWeek
        _selectedDate.value = newWeek

    }

    fun previousWeek() {

        val newWeek = _weekStart.value.minusWeeks(1)

        _weekStart.value = newWeek
        _selectedDate.value = newWeek

    }

    fun updateHabitEntry(
        habitId: Int,
        completed: Boolean,
        minutesSpent: Int,
        count: Int
    ) {
        viewModelScope.launch {
            repository.updateHabitEntry(
                habitId = habitId,
                date = selectedDate.value,
                completed = completed,
                minutesSpent = minutesSpent,
                count = count
            )
            WidgetUpdater.update(context)
        }
    }


    fun getRemindersForHabit(
        habitId: Int
    ): Flow<List<HabitReminderEntity>> {
        return repository.getRemindersForHabit(habitId)
    }
    fun addReminder(
        habitId: Int,
        hour: Int,
        minute: Int,
        enabled: Boolean = true,
        repeatType: String = "DAILY",
        requireCompletion: Boolean = false
    ) {
        viewModelScope.launch {

            val reminder = HabitReminderEntity(
                habitId = habitId,
                hour = hour,
                minute = minute,
                enabled = enabled,
                repeatType = repeatType,
                requireCompletion = requireCompletion
            )

            val reminderId =
                repository.addReminder(reminder)

            if (enabled) {
                reminderScheduler.scheduleReminder(
                    reminder.copy(
                        id = reminderId.toInt()
                    )
                )
            }
        }
    }

    fun updateReminder(
        reminder: HabitReminderEntity
    ) {
        viewModelScope.launch {

            repository.updateReminder(reminder)

            if (reminder.enabled) {
                reminderScheduler.scheduleReminder(
                    reminder
                )
            } else {
                reminderScheduler.cancelReminder(
                    reminder.id
                )
            }
        }
    }

    fun deleteReminder(
        reminder: HabitReminderEntity
    ) {
        viewModelScope.launch {

            reminderScheduler.cancelReminder(
                reminder.id
            )

            repository.deleteReminder(
                reminder
            )
        }
    }

    fun toggleReminder(
        reminder: HabitReminderEntity
    ) {
        viewModelScope.launch {

            val updatedReminder =
                reminder.copy(
                    enabled = !reminder.enabled
                )

            repository.updateReminder(
                updatedReminder
            )

            if (updatedReminder.enabled) {
                reminderScheduler.scheduleReminder(
                    updatedReminder
                )
            } else {
                reminderScheduler.cancelReminder(
                    updatedReminder.id
                )
            }
        }
    }
    val allHabits = repository.getAllHabits()
    val availableHabits = repository.availableHabits()

    val allReminders = repository.getEnabledReminders()

    private val reminderScheduler =
        HabitReminderScheduler(
            context.applicationContext
        )

    fun setArchived(habitId: Int, archive: Boolean) {
        viewModelScope.launch {
            val reminders = repository.setArchived(habitId, archive)
            reminders.forEach { reminder ->
                if (archive) {
                    reminderScheduler.cancelReminder(reminder.id)
                    com.example.habittracker.notification.HabitNotificationManager.cancelNotification(context, reminder.id)
                } else {
                    reminderScheduler.scheduleReminder(reminder)
                }
            }
            WidgetUpdater.update(context)
        }
    }

    fun pauseHabit(
        habitId: Int,
        endDate: LocalDate?
    ) {
        viewModelScope.launch {
            repository.pauseHabit(
                habitId = habitId,
                endDate = endDate
            )
            WidgetUpdater.update(context)
        }
    }

    fun resumeHabit(habitId: Int) {
        viewModelScope.launch {
            repository.resumeHabit(habitId)
            WidgetUpdater.update(context)
        }
    }

    fun resetHabitStreak(habitId: Int) {
        viewModelScope.launch {
            repository.resetHabitStreak(habitId)
        }
    }

    fun getPausesForHabit(
        habitId: Int
    ): Flow<List<HabitPauseEntity>> {
        return repository.getPausesForHabit(habitId)
    }
}