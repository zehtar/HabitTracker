package com.example.habittracker

import com.example.habittracker.data.database.entity.*
import com.example.habittracker.data.repository.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class WeeklyReportTest {
    private val monday = LocalDate.of(2026, 12, 28)
    private fun plan(offset: Int = 0, status: String = "DRAFT"): WeeklyPlanEntity {
        val start = monday.plusWeeks(offset.toLong())
        return WeeklyPlanEntity(10 + offset, start.toString(), start.plusDays(6).toString(),
            start.atStartOfDay().toString(), status)
    }

    private val types = listOf("TIME", "CHECK", "COUNTER")
    private val category = WeeklyPlanCategoryDetails(
        CategoryPlanEntity(1, 10, "HEALTH", "Здоровье"),
        types.mapIndexed { i, type -> CategoryPlanHabitEntity(0, 1, i + 1, type, type) },
        types.mapIndexed { i, type -> CategoryPlanTargetEntity(i + 1, 1, type, 10, "unit") }
    )
    private val draft = WeeklyPlanDetails(plan(), listOf(category), 0)

    private fun row(id: Int, day: Int, amount: Int) = WeeklyPlanEntryEntity(
        weeklyPlanId = 10, habitId = id, date = monday.plusDays(day.toLong()).toString(),
        habitType = types[id - 1], completed = amount > 0, minutesSpent = amount, count = amount
    )

    private fun WeeklyPlanDetails.actuals() = categories.single().targets.map { it.actualValue }

    @Test fun skippedWeeksAreAllAvailableOldestFirst() {
        val plans = listOf(plan(), plan(-1), plan(-2, "APPROVED"), plan(1), plan(-5))
        assertEquals(listOf(plan(-5), plan(-1)), pendingWeeks(plans, monday))
        assertEquals(listOf(plan(-5)), pendingWeeks(plans, monday.minusDays(1)))
        assertEquals(listOf(plan(-5), plan(-1), plan()), pendingWeeks(plans, monday.plusWeeks(1)))
    }

    @Test fun weekIncludesSundayAcrossNewYearAndRejectsOtherPlans() {
        val rows = listOf(row(1, -1, 20), row(1, 0, 3), row(1, 6, 4), row(1, 7, 10),
            row(1, 2, 20).copy(weeklyPlanId = 11), row(2, 1, 9), row(3, 5, 6))
        assertEquals(listOf(7, 1, 6), draft.evaluateWeek(rows, emptyList()).actuals())
    }

    @Test fun latestValueWinsIncludingClearedEntriesAndDeletedHabitSnapshotsSurvive() {
        val saved = listOf(row(1, 1, 10), row(2, 1, 1), row(3, 1, 4))
        val current = listOf(row(1, 1, 7), row(2, 1, 0))
        val preview = draft.evaluateWeek(saved, current)
        assertEquals(listOf(7, 0, 4), preview.actuals())
        assertEquals(listOf(null, null, null), draft.actuals())
        assertEquals(preview, draft.evaluateWeek(saved + current, current))
    }

    @Test fun ignoresOtherCategoriesWrongTypesAndNegativeCounts() {
        val rows = listOf(row(1, 2, 8).copy(habitId = 99), row(1, 3, 8).copy(habitType = "CHECK"),
            row(3, 2, -3), row(2, 2, 1), row(2, 3, 1))
        assertEquals(listOf(0, 2, 0), draft.evaluateWeek(rows, emptyList()).actuals())
    }

    @Test fun approvedReportCannotBeRecalculated() {
        val frozen = draft.evaluateWeek(emptyList(), listOf(row(1, 0, 15)))
            .copy(plan = plan(status = "APPROVED").copy(note = "Готово", selfAssessment = 4))
        assertSame(frozen, frozen.evaluateWeek(emptyList(), listOf(row(1, 0, 99))))
        assertEquals(listOf(15, 0, 0), frozen.actuals())
    }

    @Test fun approvalRequiresFinishedDraft() {
        assertTrue(runCatching { plan().requireApprovable(monday.plusDays(5)) }.isFailure)
        plan().requireApprovable(monday.plusDays(6))
        assertTrue(runCatching { plan(status = "APPROVED").requireApprovable(monday.plusWeeks(1)) }.isFailure)
    }

    @Test fun emptyDraftHasNoLoad() {
        val empty = draft.copy(categories = emptyList()).evaluateWeek(emptyList(), emptyList())
        assertNull(calculateWeeklyLoad(empty.categories.flatMap { it.targets }))
    }
}
