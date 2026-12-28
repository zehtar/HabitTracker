package com.example.habittracker.data.repository

import com.example.habittracker.data.database.entity.HabitEntity
import com.example.habittracker.data.database.entity.HabitEntryEntity
import com.example.habittracker.data.database.entity.HabitPauseEntity
import java.time.LocalDate

internal fun completionPercent(done: Int, total: Int): Int =
    if (total == 0) 0 else (done * 100L / total).toInt()

internal fun HabitEntity.isCompleted(entry: HabitEntryEntity?): Boolean =
    entry != null && when (habitType.uppercase()) {
        "CHECK" -> entry.completed
        "TIME" -> entry.minutesSpent > 0
        "COUNTER" -> entry.count > 0
        else -> false
    }

internal data class Streaks(val current: Int, val best: Int)

internal data class HabitDay(
    val habit: HabitEntity,
    val entry: HabitEntryEntity?,
    val paused: Boolean,
    val archived: Boolean
) {
    val completed = !paused && !archived && habit.isCompleted(entry)
    val minutes = if (completed && habit.habitType == "TIME") entry?.minutesSpent ?: 0 else 0
    val count = if (completed && habit.habitType == "COUNTER") entry?.count ?: 0 else 0
}

internal class HabitHistory(
    val habits: List<HabitEntity>,
    entries: List<HabitEntryEntity>,
    pauses: List<HabitPauseEntity>,
    val today: LocalDate = LocalDate.now()
) {
    private val starts = habits.associate { it.id to LocalDate.parse(it.createdDate) }
    private val breaks = pauses.groupBy { it.habitId }
    private val byDate = entries.groupBy { it.date }.mapValues { (_, rows) -> rows.associateBy { it.habitId } }

    fun paused(id: Int, date: LocalDate): Boolean {
        val day = date.toString()
        return breaks[id].orEmpty().any { !it.isArchive && day >= it.startDate && (it.endDate == null || day <= it.endDate) }
    }

    private fun archived(id: Int, date: LocalDate): Boolean {
        val day = date.toString()
        return breaks[id].orEmpty().any { it.isArchive && day >= it.startDate && (it.endDate == null || day < it.endDate) }
    }

    fun active(id: Int, date: LocalDate): Boolean {
        val start = starts[id] ?: return false
        return date in start..today && !paused(id, date) && !archived(id, date)
    }

    fun day(date: LocalDate): List<HabitDay> {
        if (date > today) return emptyList()
        val rows = byDate[date.toString()]
        return habits.filter { date >= starts.getValue(it.id) }
            .map { HabitDay(it, rows?.get(it.id), paused(it.id, date), archived(it.id, date)) }
    }

    val validEntries by lazy {
        entries.mapNotNull { entry ->
            val date = runCatching { LocalDate.parse(entry.date) }.getOrNull() ?: return@mapNotNull null
            if (active(entry.habitId, date)) entry to date else null
        }
    }

    fun streaks(habit: HabitEntity): Streaks {
        val reset = habit.streakResetDate?.let(LocalDate::parse)
        val archives = breaks[habit.id].orEmpty().filter { it.isArchive }.groupBy { it.startDate }
        var current = 0
        var run = 0
        var best = 0
        var date = starts.getValue(habit.id)
        while (date <= today) {
            if (date == reset) current = 0
            val startsToday = archives[date.toString()]
            if (startsToday != null) {
                if (startsToday.first().completedAtStart) best = maxOf(best, run + 1)
                current = 0
                run = 0
            }
            if (active(habit.id, date)) {
                if (habit.isCompleted(byDate[date.toString()]?.get(habit.id))) {
                    current++
                    run++
                    best = maxOf(best, run)
                } else if (date < today) {
                    current = 0
                    run = 0
                }
            }
            date = date.plusDays(1)
        }
        return Streaks(current, best)
    }
}
