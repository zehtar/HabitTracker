package com.example.habittracker.data.repository

import com.example.habittracker.data.database.entity.*
import com.example.habittracker.ui.model.*
import java.time.LocalDate
import kotlinx.coroutines.flow.*
import java.time.DayOfWeek
import java.time.temporal.ChronoUnit

internal data class FullStatisticsSelection(
    val period: FullStatisticsPeriod,
    val habitId: Int?,
    val firstMonth: LocalDate,
    val secondMonth: LocalDate,
    val categoryMonth: LocalDate
)

internal fun HabitStatisticsRepository.getFullStatistics(
    period: Flow<FullStatisticsPeriod>,
    selectedHabitId: Flow<Int?>,
    comparisonFirstMonth: Flow<LocalDate>,
    comparisonSecondMonth: Flow<LocalDate>,
    categoryMonth: Flow<LocalDate>
): Flow<FullStatisticsUiModel> {

    val selection = combine(
        period,
        selectedHabitId,
        comparisonFirstMonth,
        comparisonSecondMonth,
        categoryMonth
    ) { selectedPeriod, habitId, firstMonth, secondMonth, selectedCategoryMonth ->
        FullStatisticsSelection(
            period = selectedPeriod,
            habitId = habitId,
            firstMonth = firstMonth,
            secondMonth = secondMonth,
            categoryMonth = selectedCategoryMonth
        )
    }

    return history.combine(selection) { data, selected ->
        data.fullStatistics(selected)
    }
}

internal fun HabitHistory.fullStatistics(selected: FullStatisticsSelection): FullStatisticsUiModel {
    val selectedPeriod = selected.period
    val habitId = selected.habitId
    val firstMonth = selected.firstMonth
    val secondMonth = selected.secondMonth
    val selectedCategoryMonth = selected.categoryMonth

    val habitsById = habits.associateBy { it.id }
    fun isCompleted(entry: HabitEntryEntity) = habitsById[entry.habitId]?.isCompleted(entry) == true

    fun getMinutes(entry: HabitEntryEntity): Int {
        return if (habitsById[entry.habitId]?.habitType == "TIME") {
            entry.minutesSpent.coerceAtLeast(0)
        } else {
            0
        }
    }

    fun getCount(entry: HabitEntryEntity): Int {
        return if (
            habitsById[entry.habitId]
                ?.habitType
                ?.equals("COUNTER", ignoreCase = true) == true
        ) {
            entry.count.coerceAtLeast(0)
        } else {
            0
        }
    }

    val periodStart = when (selectedPeriod) {
        FullStatisticsPeriod.ALL_TIME ->
            habits.minOfOrNull { LocalDate.parse(it.createdDate) }?.coerceAtMost(today) ?: today
        FullStatisticsPeriod.DAY -> today
        FullStatisticsPeriod.WEEK -> today.with(DayOfWeek.MONDAY)
        FullStatisticsPeriod.MONTH -> today.withDayOfMonth(1)
        FullStatisticsPeriod.YEAR -> today.withDayOfYear(1)
    }
    val periodEnd = today
    val periodDays = ChronoUnit.DAYS.between(periodStart, today).toInt() + 1

    val periodEntries = validEntries.filter { (_, date) ->
        !date.isBefore(periodStart) && !date.isAfter(periodEnd)
    }

    val completedEntries = periodEntries
        .filter { (entry, _) -> isCompleted(entry) }
        .distinctBy { (entry, date) -> entry.habitId to date }

    val completed = completedEntries.size

    val totalMinutes = periodEntries.sumOf { (entry, _) ->
        getMinutes(entry)
    }

    val totalCount = periodEntries.sumOf { (entry, _) ->
        getCount(entry)
    }

    val categoryMonthStart = selectedCategoryMonth.withDayOfMonth(1)
    val categoryMonthEnd = categoryMonthStart.withDayOfMonth(categoryMonthStart.lengthOfMonth())
    val categoryMonthEntries = validEntries.filter { (_, date) ->
        !date.isBefore(categoryMonthStart) && !date.isAfter(categoryMonthEnd)
    }

    val categoryStatistics = habits
        .filter { !it.category.isNullOrBlank() }
        .groupBy { it.category!! }
        .map { (category, categoryHabits) ->
            val categoryHabitIds = categoryHabits.map { it.id }.toSet()
            val categoryEntries = categoryMonthEntries.filter { (entry, _) ->
                entry.habitId in categoryHabitIds
            }
            CategoryStatisticsUiModel(
                category = category,
                habitCount = categoryHabits.size,
                completedChecks = categoryEntries.count { (entry, _) ->
                    habitsById[entry.habitId]?.habitType == "CHECK" && isCompleted(entry)
                },
                totalMinutes = categoryEntries.sumOf { (entry, _) -> getMinutes(entry) },
                totalCount = categoryEntries.sumOf { (entry, _) -> getCount(entry) }
            )
        }
        .sortedBy { it.category }


    val timeCompletions = completedEntries.count { (entry, _) ->
        habitsById[entry.habitId]?.habitType == "TIME"
    }
    val days = (0 until periodDays).map { daily(periodStart.plusDays(it.toLong())) }
    val overallPercent = completionPercent(completed, days.sumOf { it.total })

    val averageMinutesPerCompletion =
        if (timeCompletions == 0) {
            0
        } else {
            totalMinutes / timeCompletions
        }

    val averageMinutesPerDay = totalMinutes / days.count { it.total > 0 }.coerceAtLeast(1)
    val activity = days.map { day ->
        FullStatisticsDayUiModel(
            date = day.date,
            completed = day.completed,
            total = day.total,
            completionPercent = day.completionPercent,
            minutes = day.minutes
        )
    }

    val firstComparisonMonth = firstMonth.withDayOfMonth(1)
    val secondComparisonMonth = secondMonth.withDayOfMonth(1)

    fun entriesForMonth(month: LocalDate) = validEntries.filter { (_, date) ->
        !date.isBefore(month) && !date.isAfter(month.withDayOfMonth(month.lengthOfMonth()))
    }

    val firstMonthEntries = entriesForMonth(firstComparisonMonth)
    val secondMonthEntries = entriesForMonth(secondComparisonMonth)
    val firstMonthCompleted = firstMonthEntries.filter { (entry, _) -> isCompleted(entry) }
        .distinctBy { (entry, date) -> entry.habitId to date }.size
    val secondMonthCompleted = secondMonthEntries.filter { (entry, _) -> isCompleted(entry) }
        .distinctBy { (entry, date) -> entry.habitId to date }.size
    val firstMonthMinutes = firstMonthEntries.sumOf { (entry, _) -> getMinutes(entry) }
    val secondMonthMinutes = secondMonthEntries.sumOf { (entry, _) -> getMinutes(entry) }

    fun calculateChangePercent(oldValue: Int, newValue: Int): Int {
        if (oldValue == 0) return if (newValue == 0) 0 else 100
        return (newValue - oldValue) * 100 / oldValue
    }

    val monthlyComparison = MonthlyComparisonUiModel(
        currentMonth = secondComparisonMonth,
        previousMonth = firstComparisonMonth,
        currentCompleted = secondMonthCompleted,
        previousCompleted = firstMonthCompleted,
        currentMinutes = secondMonthMinutes,
        previousMinutes = firstMonthMinutes,
        completedChangePercent = calculateChangePercent(firstMonthCompleted, secondMonthCompleted),
        minutesChangePercent = calculateChangePercent(firstMonthMinutes, secondMonthMinutes)
    )

    val selectedHabit = habitsById[habitId]

    val selectedHabitEntries =
        if (selectedHabit == null) {
            emptyList()
        } else {
            validEntries.filter { (entry, _) ->
                entry.habitId == selectedHabit.id
            }
        }

    val selectedHabitPeriodEntries = selectedHabitEntries.filter { (_, date) ->
        !date.isBefore(periodStart) && !date.isAfter(periodEnd)
    }

    val habitCompleted = selectedHabitPeriodEntries
        .filter { (entry, _) -> isCompleted(entry) }
        .distinctBy { (_, date) -> date }
        .size

    val habitMinutes = selectedHabitPeriodEntries.sumOf { (entry, _) ->
        getMinutes(entry)
    }

    val activeDays = selectedHabit?.let { habit ->
        days.count { active(habit.id, it.date) }
    } ?: 0
    val habitCompletionPercent = completionPercent(habitCompleted, activeDays)

    val habitTimeCompletions = selectedHabitPeriodEntries.count { (entry, _) ->
        selectedHabit?.habitType == "TIME" && entry.minutesSpent > 0
    }

    val habitAverageMinutesPerCompletion =
        if (habitTimeCompletions == 0) {
            0
        } else {
            habitMinutes / habitTimeCompletions
        }

    val habitAverageMinutesPerDay =
        if (activeDays == 0) {
            0
        } else {
            habitMinutes / activeDays
        }

    val habitCount = selectedHabitPeriodEntries.sumOf { (entry, _) ->
        getCount(entry)
    }

    val habitCountCompletions = selectedHabitPeriodEntries.count {
            (entry, _) ->
        selectedHabit?.habitType.equals(
            "COUNTER",
            ignoreCase = true
        ) && entry.count > 0
    }

    val habitAverageCountPerCompletion =
        if (habitCountCompletions == 0) {
            0
        } else {
            habitCount / habitCountCompletions
        }

    val habitAverageCountPerDay =
        if (activeDays == 0) {
            0
        } else {
            habitCount / activeDays
        }

    val (currentStreak, bestStreak) = selectedHabit?.let { streaks(it) } ?: Streaks(0, 0)
    val habitStatistics = selectedHabit?.let { habit ->
        HabitFullStatisticsUiModel(
            habitId = habit.id,
            name = habit.name,
            icon = habit.icon,
            color = habit.color,
            currentStreak = currentStreak,
            bestStreak = bestStreak,
            completed = habitCompleted,
            completionPercent = habitCompletionPercent,
            totalMinutes = habitMinutes,
            averageMinutesPerCompletion = habitAverageMinutesPerCompletion,
            averageMinutesPerDay = habitAverageMinutesPerDay,
            habitType = habit.habitType.uppercase(),
            totalCount = habitCount,
            averageCountPerCompletion = habitAverageCountPerCompletion,
            averageCountPerDay = habitAverageCountPerDay,
            )
    }

    val habitCalendar = selectedHabit?.let {
        val firstDate = LocalDate.parse(it.createdDate)
        val id = it.id
        val daysCount = ChronoUnit.DAYS.between(firstDate, today)
            .toInt()
            .coerceAtLeast(0)

        (0..daysCount).mapNotNull { offset ->
            val date = firstDate.plusDays(offset.toLong())
            if (!active(id, date)) return@mapNotNull null

            val entry = selectedHabitEntries
                .find { (_, entryDate) -> entryDate == date }
                ?.first

            HabitCalendarDayUiModel(
                date = date,
                completed = entry?.let { isCompleted(it) } ?: false,
                minutes = entry?.let { getMinutes(it) } ?: 0
            )
        }
    } ?: emptyList()

    return FullStatisticsUiModel(
        period = selectedPeriod,
        overall = FullStatisticsOverallUiModel(
            completed = completed,
            totalCount = totalCount,
            totalMinutes = totalMinutes,
            completionPercent = overallPercent,
            averageMinutesPerCompletion = averageMinutesPerCompletion,
            averageMinutesPerDay = averageMinutesPerDay
        ),
        activity = activity,
        monthlyComparison = monthlyComparison,
        selectedHabit = habitStatistics,
        habitCalendar = habitCalendar,
        categoryStatistics = categoryStatistics,
        categoryStatisticsMonth = categoryMonthStart
    )
}
