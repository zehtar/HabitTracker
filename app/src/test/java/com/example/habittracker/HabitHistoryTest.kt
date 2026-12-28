package com.example.habittracker

import com.example.habittracker.data.database.entity.HabitEntity
import com.example.habittracker.data.database.entity.HabitEntryEntity
import com.example.habittracker.data.database.entity.HabitPauseEntity
import com.example.habittracker.data.repository.*
import com.example.habittracker.ui.model.FullStatisticsPeriod
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class HabitHistoryTest {
    private val today = LocalDate.of(2026, 12, 30) // Wednesday
    private fun date(offset: Int) = today.plusDays(offset.toLong())
    private val habit = HabitEntity(id = 1, name = "Test", icon = "", color = 0L,
        habitType = "CHECK", createdDate = date(-8).toString())
    private fun entry(offset: Int, id: Int = 1) = HabitEntryEntity(
        habitId = id, date = date(offset).toString(), completed = true, minutesSpent = 0)
    private fun pause(start: Int, end: Int? = null) = HabitPauseEntity(
        habitId = 1, startDate = date(start).toString(), endDate = end?.let { date(it).toString() })
    private fun history(vararg offsets: Int, pauses: List<HabitPauseEntity> = emptyList()) =
        HabitHistory(listOf(habit), offsets.map { entry(it) }, pauses, today)
    private fun HabitHistory.report(period: FullStatisticsPeriod = FullStatisticsPeriod.WEEK) =
        fullStatistics(FullStatisticsSelection(period, 1, today.minusMonths(1), today, today))

    @Test fun completionUsesOnlyTheRelevantField() {
        val time = habit.copy(habitType = "TIME")
        val counter = habit.copy(habitType = "COUNTER")
        val marked = entry(0)
        val measured = marked.copy(completed = false, minutesSpent = 5, count = 2)
        assertFalse(habit.isCompleted(null))
        assertTrue(habit.isCompleted(marked))
        assertFalse(habit.isCompleted(measured))
        assertFalse(time.isCompleted(marked))
        assertTrue(time.isCompleted(measured))
        assertFalse(counter.isCompleted(marked))
        assertTrue(counter.isCompleted(measured))
    }

    @Test fun laterHabitDoesNotRewriteMonday() {
        val added = habit.copy(id = 2, createdDate = today.toString())
        val data = HabitHistory(listOf(habit, added), listOf(entry(-2), entry(-2, 2), entry(0)), emptyList(), today)
        assertEquals(100, data.week(date(-2)).completionPercent)
        assertEquals(50, data.week(today).completionPercent)
        assertEquals(50, data.report().overall.completionPercent) // 2 of 4 active habit-days
        assertEquals(listOf(1, 1, 2), data.report().activity.map { it.total })
    }

    @Test fun pausedDaysAreExcludedEvenWithAnExistingEntry() {
        val data = history(-2, -1, 0, pauses = listOf(pause(-2, -1)))
        assertTrue(data.day(date(-2)).single().paused)
        assertEquals(0, data.daily(date(-1)).total)
        assertEquals(1, data.week(today).completedWeek)
        val report = data.report()
        assertEquals(100, report.overall.completionPercent)
        assertEquals(100, report.selectedHabit!!.completionPercent)
        assertEquals(1, report.overall.completed)
        assertTrue(report.habitCalendar.none { it.date == date(-1) })
    }

    @Test fun unfinishedTodayKeepsYesterdayAndFutureCannotExtendIt() {
        assertEquals(Streaks(2, 2), history(-2, -1, 1).streaks(habit))
        assertEquals(Streaks(3, 3), history(-2, -1, 0).streaks(habit))
    }

    @Test fun missingYesterdayBreaksCurrentButPreservesBest() {
        assertEquals(Streaks(0, 3), history(-4, -3, -2).streaks(habit))
        assertEquals(Streaks(1, 3), history(-4, -3, -2, 0).streaks(habit))
    }

    @Test fun pausesFreezeBothStreaksWithoutAddingDays() {
        assertEquals(Streaks(2, 2), history(-3, 0, pauses = listOf(pause(-2, -1))).streaks(habit))
        assertEquals(Streaks(1, 1), history(-3, pauses = listOf(pause(-2))).streaks(habit))
    }

    @Test fun manualResetOnlyAffectsCurrentRun() {
        val reset = habit.copy(streakResetDate = today.toString())
        assertEquals(Streaks(0, 2), history(-2, -1).streaks(reset))
        assertEquals(Streaks(1, 3), history(-2, -1, 0).streaks(reset))
    }

    @Test fun averagesExcludeFutureAndInactiveDays() {
        val time = habit.copy(habitType = "TIME")
        val entries = listOf(-2, -1, 1).map { entry(it).copy(minutesSpent = 30, completed = false) }
        val data = HabitHistory(listOf(time), entries, listOf(pause(-1, -1)), today)
        val week = data.week(today)
        assertEquals(30, week.totalMinutesWeek)
        assertEquals(15, week.averageMinutesPerDay)
        assertEquals(0, data.daily(date(1)).total)
        assertEquals(15, data.report().overall.averageMinutesPerDay)
        assertEquals(15, data.report().selectedHabit!!.averageMinutesPerDay)
        assertEquals(50, data.report().overall.completionPercent)
    }

    @Test fun firstDayCountsEvenBeforeFirstEntry() {
        val data = history(0)
        assertEquals(11, data.report(FullStatisticsPeriod.ALL_TIME).overall.completionPercent)
        assertEquals(33, data.report().overall.completionPercent)
    }

    @Test fun archiveKeepsRecordSetEarlierToday() {
        val period = pause(0).copy(isArchive = true, completedAtStart = true)
        val data = history(-2, -1, 0, pauses = listOf(period))
        assertEquals(Streaks(0, 3), data.streaks(habit))
        val returned = history(-2, -1, 0, pauses = listOf(period.copy(endDate = today.toString())))
        assertEquals(Streaks(1, 3), returned.streaks(habit))
    }

    @Test fun archiveStopsSeriesButKeepsRecordAndHistoricalDays() {
        val period = pause(-2).copy(isArchive = true)
        val archived = history(-5, -4, -3, pauses = listOf(period))
        assertEquals(Streaks(0, 3), archived.streaks(habit))
        assertTrue(archived.day(today).single().archived)
        assertEquals(0, archived.daily(today).total)
        assertEquals(100, archived.daily(date(-3)).completionPercent)
        val restored = history(-5, -4, -3, 0, pauses = listOf(period.copy(endDate = today.toString())))
        assertEquals(Streaks(1, 3), restored.streaks(habit))
        assertEquals(1, restored.daily(today).total)
        assertEquals(0, restored.daily(date(-1)).total)
    }

    @Test fun sameDayRestoreStartsNewRun() {
        val period = pause(0, 0).copy(isArchive = true)
        val data = history(-2, -1, 0, pauses = listOf(period))
        assertFalse(data.day(today).single().archived)
        assertEquals(Streaks(1, 2), data.streaks(habit))
    }

    @Test fun zeroActiveHabitsIsSafe() {
        val data = HabitHistory(emptyList(), emptyList(), emptyList(), today)
        assertEquals(0, data.week(today).completionPercent)
        assertEquals(0, data.report().overall.completionPercent)
        assertNull(data.report().selectedHabit)
    }
}
