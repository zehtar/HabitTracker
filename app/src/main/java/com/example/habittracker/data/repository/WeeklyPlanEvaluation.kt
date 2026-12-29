package com.example.habittracker.data.repository

import android.content.Context
import com.example.habittracker.data.database.entity.CategoryPlanTargetEntity
import kotlin.math.roundToInt

data class WeeklyPlanThresholds(
    val partial: Int = 50,
    val good: Int = 80,
    val complete: Int = 100
) {
    init {
        require(partial in 1..98)
        require(good in (partial + 1)..99)
        require(complete in (good + 1)..100)
    }

    fun label(percent: Int): String = when {
        percent > 100 -> "Перевыполнение"
        percent >= complete -> "Цель достигнута"
        percent >= good -> "Хороший результат"
        percent >= partial -> "Частичный результат"
        else -> "Низкий прогресс"
    }
}

data class WeeklyPlanProgress(
    val averagePercent: Int,
    val completedTargets: Int,
    val targetCount: Int
)

object WeeklyPlanEvaluationPreferences {
    private const val PREFS = "weekly_plan_evaluation"
    private const val PARTIAL = "threshold_partial"
    private const val GOOD = "threshold_good"
    private const val COMPLETE = "threshold_complete"

    fun get(context: Context): WeeklyPlanThresholds {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val partial = prefs.getInt(PARTIAL, 50)
        val good = prefs.getInt(GOOD, 80)
        val complete = prefs.getInt(COMPLETE, 100)
        return runCatching { WeeklyPlanThresholds(partial, good, complete) }
            .getOrDefault(WeeklyPlanThresholds())
    }

    @Synchronized
    internal fun applyRemote(context: Context, expected: WeeklyPlanThresholds, value: WeeklyPlanThresholds): Boolean {
        if (get(context) !in setOf(expected, value)) return false
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(PARTIAL, value.partial).putInt(GOOD, value.good).putInt(COMPLETE, value.complete).commit()
    }

    @Synchronized
    fun save(context: Context, thresholds: WeeklyPlanThresholds) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(PARTIAL, thresholds.partial)
            .putInt(GOOD, thresholds.good)
            .putInt(COMPLETE, thresholds.complete)
            .apply()
    }
}

fun calculateWeeklyPlanProgress(targets: List<CategoryPlanTargetEntity>): WeeklyPlanProgress {
    if (targets.isEmpty()) return WeeklyPlanProgress(0, 0, 0)

    val cappedProgress = targets.map { target ->
        val actual = target.actualValue ?: 0
        (actual * 100.0 / target.targetValue).coerceIn(0.0, 100.0)
    }
    return WeeklyPlanProgress(
        averagePercent = cappedProgress.average().roundToInt(),
        completedTargets = targets.count { (it.actualValue ?: 0) >= it.targetValue },
        targetCount = targets.size
    )
}

fun calculateCategoryProgress(targets: List<CategoryPlanTargetEntity>): Int =
    calculateWeeklyPlanProgress(targets).averagePercent


enum class WeeklyPlanTargetStatus {
    EXCEEDED,
    ACHIEVED,
    PARTIAL,
    MISSED
}

data class WeeklyPlanTargetOutcome(
    val actualValue: Int,
    val targetValue: Int,
    val difference: Int,
    val percent: Int,
    val status: WeeklyPlanTargetStatus
)

data class WeeklyPlanOutcomeSummary(
    val exceeded: Int,
    val achieved: Int,
    val partial: Int,
    val missed: Int,
    val total: Int
)

fun calculateTargetOutcome(target: CategoryPlanTargetEntity): WeeklyPlanTargetOutcome {
    val actual = (target.actualValue ?: 0).coerceAtLeast(0)
    val difference = actual - target.targetValue
    val status = when {
        difference > 0 -> WeeklyPlanTargetStatus.EXCEEDED
        difference == 0 -> WeeklyPlanTargetStatus.ACHIEVED
        actual > 0 -> WeeklyPlanTargetStatus.PARTIAL
        else -> WeeklyPlanTargetStatus.MISSED
    }
    return WeeklyPlanTargetOutcome(
        actualValue = actual,
        targetValue = target.targetValue,
        difference = difference,
        percent = (actual * 100.0 / target.targetValue).roundToInt(),
        status = status
    )
}

fun summarizeTargetOutcomes(targets: List<CategoryPlanTargetEntity>): WeeklyPlanOutcomeSummary {
    val outcomes = targets.map(::calculateTargetOutcome)
    return WeeklyPlanOutcomeSummary(
        exceeded = outcomes.count { it.status == WeeklyPlanTargetStatus.EXCEEDED },
        achieved = outcomes.count { it.status == WeeklyPlanTargetStatus.ACHIEVED },
        partial = outcomes.count { it.status == WeeklyPlanTargetStatus.PARTIAL },
        missed = outcomes.count { it.status == WeeklyPlanTargetStatus.MISSED },
        total = outcomes.size
    )
}

data class WeeklyLoad(val percent: Int, val rating: String)

fun calculateWeeklyLoad(targets: List<CategoryPlanTargetEntity>): WeeklyLoad? {
    if (targets.isEmpty()) return null
    val percent = targets.map { target ->
        require(target.targetValue > 0)
        (target.actualValue ?: 0).coerceAtLeast(0) * 100.0 / target.targetValue
    }.average().roundToInt()
    val rating = when {
        percent < 50 -> "STRONG_SHORTAGE"
        percent < 80 -> "SHORTAGE"
        percent <= 120 -> "NORMAL"
        percent < 150 -> "ABOVE_NORMAL"
        else -> "EXCESSIVE"
    }
    return WeeklyLoad(percent, rating)
}
