package com.example.habittracker

import com.example.habittracker.data.database.entity.CategoryPlanTargetEntity
import com.example.habittracker.data.repository.*
import org.junit.Assert.*
import org.junit.Test

class WeeklyLoadTest {
    private fun target(actual: Int?, plan: Int = 100) =
        CategoryPlanTargetEntity(categoryPlanId = 1, targetType = "TIME",
            targetValue = plan, unit = "min", actualValue = actual)

    @Test fun boundaries() {
        mapOf(0 to "STRONG_SHORTAGE", 49 to "STRONG_SHORTAGE", 50 to "SHORTAGE",
            79 to "SHORTAGE", 80 to "NORMAL", 120 to "NORMAL",
            121 to "ABOVE_NORMAL", 149 to "ABOVE_NORMAL", 150 to "EXCESSIVE"
        ).forEach { (percent, rating) ->
            assertEquals(WeeklyLoad(percent, rating), calculateWeeklyLoad(listOf(target(percent))))
        }
    }

    @Test fun equalWeightsAndUncappedLoad() {
        val targets = listOf(target(20, 10), target(100))
        assertEquals(WeeklyLoad(150, "EXCESSIVE"), calculateWeeklyLoad(targets))
        assertEquals(100, calculateWeeklyPlanProgress(targets).averagePercent)
    }

    @Test fun roundsOnceBeforeRating() {
        assertEquals(WeeklyLoad(80, "NORMAL"), calculateWeeklyLoad(listOf(target(159, 200))))
    }

    @Test fun distinguishesNoGoalsFromNoActivity() {
        assertNull(calculateWeeklyLoad(emptyList()))
        assertEquals(WeeklyLoad(0, "STRONG_SHORTAGE"), calculateWeeklyLoad(listOf(target(null))))
    }
}
