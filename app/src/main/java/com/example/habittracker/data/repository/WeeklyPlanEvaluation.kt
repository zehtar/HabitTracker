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
        require(partial in 1..299)
        require(good in (partial + 1)..300)
        require(complete in (good + 1)..300)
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
