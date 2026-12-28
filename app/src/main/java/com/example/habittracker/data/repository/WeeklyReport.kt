package com.example.habittracker.data.repository

import com.example.habittracker.data.database.entity.WeeklyPlanEntity
import com.example.habittracker.data.database.entity.WeeklyPlanEntryEntity
import java.time.DayOfWeek
import java.time.LocalDate

internal fun pendingWeeks(plans: List<WeeklyPlanEntity>, today: LocalDate): List<WeeklyPlanEntity> {
    val monday = today.with(DayOfWeek.MONDAY).toString()
    return plans.filter { it.status == WeeklyPlanRepository.DRAFT_STATUS && it.weekEndDate < monday }
        .sortedBy { it.weekStartDate }
}

internal fun WeeklyPlanEntity.requireApprovable(today: LocalDate) {
    require(status == WeeklyPlanRepository.DRAFT_STATUS) { "Можно утвердить только черновик плана" }
    require(LocalDate.parse(weekEndDate) <= today) { "Нельзя утвердить неделю до её завершения" }
}

// Preserve captured results for deleted habits. A newer daily entry replaces its snapshot,
// including when the user explicitly cleared the result.
internal fun WeeklyPlanDetails.evaluateWeek(
    snapshots: List<WeeklyPlanEntryEntity>,
    daily: List<WeeklyPlanEntryEntity>
): WeeklyPlanDetails {
    if (plan.status == WeeklyPlanRepository.APPROVED_STATUS) return this
    val entries = (snapshots + daily).asSequence()
        .filter { it.weeklyPlanId == plan.id && it.date in plan.weekStartDate..plan.weekEndDate }
        .associateBy { it.habitId to it.date }.values
    val totals = entries.groupBy { it.habitId to it.habitType.uppercase() }
        .mapValues { (key, rows) ->
            rows.sumOf { row ->
                when (key.second) {
                    "TIME" -> row.minutesSpent.coerceAtLeast(0)
                    "COUNTER" -> row.count.coerceAtLeast(0)
                    "CHECK" -> if (row.completed) 1 else 0
                    else -> 0
                }
            }
        }
    return copy(categories = categories.map { category ->
        val targets = category.targets.map { target ->
            val type = target.targetType.uppercase()
            val actual = category.habits.filter { it.habitType.equals(type, ignoreCase = true) }
                .sumOf { totals[it.habitId to type] ?: 0 }
            target.copy(actualValue = actual)
        }
        category.copy(targets = targets)
    })
}
