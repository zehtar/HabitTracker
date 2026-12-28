package com.example.habittracker

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.data.database.entity.HabitEntity
import com.example.habittracker.data.database.entity.HabitEntryEntity
import com.example.habittracker.data.repository.WeeklyPlanRepository
import com.example.habittracker.data.repository.WeeklyPlanTargetInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class WeeklyPlanRoomTest {
    @Test fun previewIsReadOnlyAndApprovalFreezesTheResult() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, HabitDatabase::class.java).build()
        try {
            val repo = WeeklyPlanRepository(db)
            val start = LocalDate.now().with(DayOfWeek.MONDAY)
            val id = repo.getOrCreateDraft(start).id
            db.habitDao().upsertHabit(HabitEntity(id = 1, name = "Test", icon = "", color = 0,
                habitType = "TIME", category = "HEALTH", createdDate = start.toString()))
            assertTrue(repo.getPlanDetails(id)!!.categories.isEmpty())
            assertTrue(repo.getPlanReport(id)!!.categories.isEmpty())
            assertTrue(db.categoryPlanDao().getForWeek(id).isEmpty())
            repo.getOrCreateDraft(start)
            val category = repo.getPlanDetails(id)!!.categories.single().category.id
            repo.saveCategoryTargets(category, listOf(WeeklyPlanTargetInput("TIME", 30, "min")))
            val entry = HabitEntryEntity(id = 1, habitId = 1, date = start.toString(),
                completed = false, minutesSpent = 30)
            db.habitEntryDao().upsertEntry(entry)
            val preview = repo.getPlanReport(id)!!
            assertEquals(30, preview.categories.single().targets.single().actualValue)
            assertTrue(db.weeklyPlanEntryDao().getForPlan(id).isEmpty())
            assertNull(repo.getPlanDetails(id)!!.categories.single().targets.single().actualValue)
            val nextMonday = start.plusWeeks(1)
            repo.approvePlan(id, "Итог", 4, nextMonday)
            val approved = repo.getApprovedPlanDetails(id)!!
            assertEquals("NORMAL", approved.plan.loadRating)
            assertEquals(preview.categories, approved.categories)
            val stored = db.weeklyPlanEntryDao().getForPlan(id)
            assertEquals(30, stored.single().minutesSpent)
            db.habitEntryDao().upsertEntry(entry.copy(minutesSpent = 90))
            repo.getOrCreateDraft(start)
            assertTrue(runCatching { repo.saveCategoryTargets(category, emptyList()) }.isFailure)
            assertTrue(runCatching { repo.reopenPlanAsDraft(id, nextMonday) }.isFailure)
            assertTrue(runCatching { repo.approvePlan(id, today = nextMonday) }.isFailure)
            assertEquals(approved, repo.getPlanReport(id))
            assertEquals(stored, db.weeklyPlanEntryDao().getForPlan(id))
        } finally {
            db.close()
        }
    }
}
