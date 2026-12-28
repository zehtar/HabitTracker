package com.example.habittracker.data.repository

import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.ui.model.*
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.*

internal fun HabitHistory.daily(date: LocalDate): DailyStatisticUiModel {
    val active = day(date).filterNot { it.paused || it.archived }
    val done = active.count { it.completed }
    return DailyStatisticUiModel(date, done, active.size, completionPercent(done, active.size), active.sumOf { it.minutes })
}

internal fun HabitHistory.week(date: LocalDate): StatisticsUiModel {
    val monday = date.with(DayOfWeek.MONDAY)
    val days = (0L..6L).map { daily(monday.plusDays(it)) }
    val selected = days.first { it.date == date }
    val minutes = days.sumOf { it.minutes }
    return StatisticsUiModel(
        selectedDate = date,
        completedToday = selected.completed,
        totalHabits = selected.total,
        completedWeek = days.sumOf { it.completed },
        totalMinutesToday = selected.minutes,
        totalMinutesWeek = minutes,
        completionPercent = selected.completionPercent,
        averageMinutesPerDay = minutes / days.count { it.total > 0 }.coerceAtLeast(1),
        dailyStatistics = days
    )
}

internal class HabitStatisticsRepository(database: HabitDatabase) {
    internal val history = combine(
        database.habitDao().getAllHabits(),
        database.habitEntryDao().getAllEntries(),
        database.habitPauseDao().getAllPauses()
    ) { habits, entries, pauses -> HabitHistory(habits, entries, pauses) }

    fun getStatistics(selectedDate: Flow<LocalDate>) =
        history.combine(selectedDate) { data, date -> data.week(date) }

    fun getCalendarDayDetails(selectedDate: Flow<LocalDate>) =
        history.combine(selectedDate) { data, date ->
            data.day(date).filter { it.completed }.map { row ->
                val habit = row.habit
                CalendarDayHabitUiModel(habit.id, habit.name, habit.icon, habit.color,
                    habit.habitType, row.minutes, row.count)
            }
        }

    fun getCalendarStatistics(month: Flow<LocalDate>) =
        history.combine(month) { data, selected ->
            (1..selected.lengthOfMonth()).map {
                val day = data.daily(selected.withDayOfMonth(it))
                CalendarDayUiModel(day.date, day.completed, day.total, day.completionPercent, day.minutes)
            }
        }

    fun getHabitTimeForWeek(weekStart: Flow<LocalDate>) =
        history.combine(weekStart) { data, start -> data.timeByHabit(start, start.plusDays(6)) }

    fun getHabitTimeForMonth(month: Flow<LocalDate>) =
        history.combine(month) { data, date ->
            data.timeByHabit(date.withDayOfMonth(1), date.withDayOfMonth(date.lengthOfMonth()))
        }

    private fun HabitHistory.timeByHabit(start: LocalDate, end: LocalDate): List<HabitTimeStatisticUiModel> {
        val rows = validEntries.filter { it.second in start..end }.groupBy { it.first.habitId }
        return habits.filter { it.habitType == "TIME" }.mapNotNull { habit ->
            val total = rows[habit.id].orEmpty().sumOf { it.first.minutesSpent.coerceAtLeast(0) }
            if (total > 0) HabitTimeStatisticUiModel(habit.id, habit.name, habit.icon, habit.color, total)
            else null
        }.sortedByDescending { it.minutes }
    }
}
