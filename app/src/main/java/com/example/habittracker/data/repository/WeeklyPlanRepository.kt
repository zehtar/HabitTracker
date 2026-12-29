package com.example.habittracker.data.repository

import androidx.room.withTransaction
import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.data.database.entity.CategoryPlanEntity
import com.example.habittracker.data.database.entity.CategoryPlanHabitEntity
import com.example.habittracker.data.database.entity.CategoryPlanTargetEntity
import com.example.habittracker.data.database.entity.WeeklyPlanEntity
import com.example.habittracker.data.database.entity.WeeklyPlanEntryEntity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.DayOfWeek
import kotlinx.coroutines.flow.Flow

data class WeeklyPlanTargetInput(
    val targetType: String,
    val targetValue: Int,
    val unit: String
)

data class WeeklyPlanCategoryDetails(
    val category: CategoryPlanEntity,
    val habits: List<CategoryPlanHabitEntity>,
    val targets: List<CategoryPlanTargetEntity>
)

data class WeeklyPlanDetails(
    val plan: WeeklyPlanEntity,
    val categories: List<WeeklyPlanCategoryDetails>,
    val uncategorizedHabitCount: Int
)

class WeeklyPlanRepository(
    private val database: HabitDatabase
) {
    private val weeklyPlanDao = database.weeklyPlanDao()
    private val categoryPlanDao = database.categoryPlanDao()
    private val categoryPlanTargetDao = database.categoryPlanTargetDao()
    private val categoryPlanHabitDao = database.categoryPlanHabitDao()
    private val habitDao = database.habitDao()
    private val habitEntryDao = database.habitEntryDao()
    private val weeklyPlanEntryDao = database.weeklyPlanEntryDao()

    private val categoryNames = mapOf(
        "WORK_DEVELOPMENT" to "Работа и развитие",
        "HEALTH" to "Здоровье",
        "LEARNING" to "Обучение",
        "HOBBY" to "Хобби",
        "HOME_EVERYDAY" to "Быт",
        "PERSONAL_DEVELOPMENT" to "Личное развитие"
    )

    suspend fun getPlanForWeek(weekStart: LocalDate): WeeklyPlanEntity? {
        require(weekStart.dayOfWeek == DayOfWeek.MONDAY) {
            "Дата начала недели должна приходиться на понедельник"
        }
        return weeklyPlanDao.getByWeekStart(weekStart.toString())
    }

    /**
     * Returns the existing plan for this Monday or creates a new draft.
     * Habits and category names are snapshotted when the draft is created.
     */
    suspend fun getOrCreateDraft(weekStart: LocalDate): WeeklyPlanEntity {
        require(weekStart.dayOfWeek == DayOfWeek.MONDAY) {
            "Дата начала недели должна приходиться на понедельник"
        }

        return database.withTransaction {
            val weekStartString = weekStart.toString()
            val existing = weeklyPlanDao.getByWeekStart(weekStartString)
            if (existing != null) {
                if (existing.status == DRAFT_STATUS && weekStart == LocalDate.now().with(DayOfWeek.MONDAY)
                    && categoryPlanDao.getForWeek(existing.id).isEmpty()
                ) {
                    populateDraft(existing)
                }
                return@withTransaction existing
            }

            val plan = WeeklyPlanEntity(
                weekStartDate = weekStartString,
                weekEndDate = weekStart.plusDays(6).toString(),
                createdAt = LocalDateTime.now().toString()
            )
            val planId = weeklyPlanDao.insert(plan).toInt()
            val createdPlan = plan.copy(id = planId)
            populateDraft(createdPlan)
            createdPlan
        }
    }

    private suspend fun populateDraft(plan: WeeklyPlanEntity) {
        check(plan.status == DRAFT_STATUS)
        database.syncMetadata().touchWeek(plan.id)
        val planId = plan.id
        val archived = database.habitPauseDao().archivedIds()
        val habits = habitDao.getAllHabitsOnce().filterNot { it.id in archived }
        val categorizedHabits = habits.filter { !it.category.isNullOrBlank() }
        val groupedHabits = categorizedHabits.groupBy { it.category!! }

        groupedHabits.forEach { (categoryKey, categoryHabits) ->
            val categoryId = categoryPlanDao.insert(
                CategoryPlanEntity(
                    weeklyPlanId = planId,
                    categoryKey = categoryKey,
                    categoryName = categoryNames[categoryKey] ?: categoryKey
                )
            ).toInt()

            categoryPlanHabitDao.insertAll(
                categoryHabits.map { habit ->
                    CategoryPlanHabitEntity(
                        categoryPlanId = categoryId,
                        habitId = habit.id,
                        habitName = habit.name,
                        habitType = habit.habitType.uppercase()
                    )
                }
            )
        }
        val entries = readDailyEntries(plan)
        if (entries.isNotEmpty()) weeklyPlanEntryDao.upsertEntries(entries)
    }

    private suspend fun readDailyEntries(plan: WeeklyPlanEntity): List<WeeklyPlanEntryEntity> {
        val startDate = plan.weekStartDate
        val endDate = plan.weekEndDate
        val snapshots = mutableListOf<WeeklyPlanEntryEntity>()
        categoryPlanDao.getForWeek(plan.id).forEach { category ->
            categoryPlanHabitDao.getForCategory(category.id).forEach { habitSnapshot ->
                habitEntryDao.getEntriesForHabit(habitSnapshot.habitId)
                    .filter { it.date >= startDate && it.date <= endDate }
                    .forEach { entry ->
                        snapshots += WeeklyPlanEntryEntity(
                            weeklyPlanId = plan.id,
                            habitId = habitSnapshot.habitId,
                            date = entry.date,
                            habitType = habitSnapshot.habitType,
                            completed = entry.completed,
                            minutesSpent = entry.minutesSpent,
                            count = entry.count
                        )
                    }
            }
        }

        return snapshots
    }

    fun observeApprovedPlans(): Flow<List<WeeklyPlanEntity>> =
        weeklyPlanDao.observeByStatus(APPROVED_STATUS)

    suspend fun getApprovedPlanDetails(weeklyPlanId: Int): WeeklyPlanDetails? =
        getPlanDetails(weeklyPlanId)?.takeIf { it.plan.status == APPROVED_STATUS }

    suspend fun getPlanDetails(weeklyPlanId: Int): WeeklyPlanDetails? = database.withTransaction {
        weeklyPlanDao.getById(weeklyPlanId)?.let { readDetails(it) }
    }

    private suspend fun readDetails(plan: WeeklyPlanEntity): WeeklyPlanDetails {
        val weeklyPlanId = plan.id
        val categories = categoryPlanDao.getForWeek(weeklyPlanId).map { category ->
            WeeklyPlanCategoryDetails(
                category = category,
                habits = categoryPlanHabitDao.getForCategory(category.id),
                targets = categoryPlanTargetDao.getForCategory(category.id)
            )
        }

        val uncategorizedCount = if (plan.status == DRAFT_STATUS) {
            val archived = database.habitPauseDao().archivedIds()
            habitDao.getAllHabitsOnce().count { it.id !in archived && it.category.isNullOrBlank() }
        } else 0

        return WeeklyPlanDetails(
            plan = plan,
            categories = categories,
            uncategorizedHabitCount = uncategorizedCount
        )
    }

    suspend fun saveCategoryTargets(
        categoryPlanId: Int,
        targets: List<WeeklyPlanTargetInput>
    ) {
        require(targets.map { it.targetType.uppercase() }.distinct().size == targets.size) {
            "Для каждого типа привычек можно указать только одну цель"
        }
        targets.forEach { target ->
            require(target.targetType.uppercase() in VALID_TYPES) {
                "Неизвестный тип цели: ${target.targetType}"
            }
            require(target.targetValue > 0) {
                "Значение цели должно быть больше нуля"
            }
            require(target.unit.isNotBlank()) {
                "Необходимо указать единицу измерения"
            }
        }

        database.withTransaction {
            val owner = weeklyPlanDao.getForCategory(categoryPlanId)
            require(owner?.status == DRAFT_STATUS) { "Цели утверждённого плана нельзя менять" }
            database.syncMetadata().touchWeek(requireNotNull(owner).id)
            categoryPlanTargetDao.deleteForCategory(categoryPlanId)
            if (targets.isNotEmpty()) {
                categoryPlanTargetDao.insertAll(
                    targets.map { target ->
                        CategoryPlanTargetEntity(
                            categoryPlanId = categoryPlanId,
                            targetType = target.targetType.uppercase(),
                            targetValue = target.targetValue,
                            unit = target.unit
                        )
                    }
                )
            }
        }
    }

    suspend fun getPendingWeeks(today: LocalDate = LocalDate.now()) =
        pendingWeeks(weeklyPlanDao.getAllOnce(), today)

    suspend fun getPlanReport(weeklyPlanId: Int): WeeklyPlanDetails? = database.withTransaction {
        val plan = weeklyPlanDao.getById(weeklyPlanId) ?: return@withTransaction null
        val details = readDetails(plan)
        if (plan.status == APPROVED_STATUS) details
        else details.evaluateWeek(weeklyPlanEntryDao.getForPlan(plan.id), readDailyEntries(plan))
    }

    /** Reopens the current week's approved plan for editing. Previous weeks remain immutable. */
    suspend fun reopenPlanAsDraft(weeklyPlanId: Int, today: LocalDate = LocalDate.now()) {
        database.withTransaction {
            val plan = weeklyPlanDao.getById(weeklyPlanId)
                ?: throw IllegalArgumentException("План не найден")
            val currentMonday = today.with(DayOfWeek.MONDAY)
            require(plan.weekStartDate == currentMonday.toString()) {
                "Можно редактировать только план текущей недели"
            }
            require(plan.status == APPROVED_STATUS) {
                "План уже находится в режиме редактирования"
            }

            categoryPlanDao.getForWeek(weeklyPlanId).forEach { category ->
                categoryPlanTargetDao.getForCategory(category.id).forEach { target ->
                    categoryPlanTargetDao.update(target.copy(actualValue = null))
                }
            }

            weeklyPlanDao.update(
                plan.copy(
                    status = DRAFT_STATUS,
                    note = null,
                    loadRating = null,
                    selfAssessment = null
                )
            )
        }
    }

    suspend fun approvePlan(
        weeklyPlanId: Int,
        note: String? = null,
        selfAssessment: Int? = null,
        today: LocalDate = LocalDate.now()
    ) {
        require(selfAssessment == null || selfAssessment in 1..5) {
            "Самооценка должна быть от 1 до 5"
        }

        database.withTransaction {
            val plan = weeklyPlanDao.getById(weeklyPlanId)
                ?: throw IllegalArgumentException("План не найден")
            plan.requireApprovable(today)
            val daily = readDailyEntries(plan)
            val report = readDetails(plan).evaluateWeek(weeklyPlanEntryDao.getForPlan(plan.id), daily)
            val evaluatedTargets = report.categories.flatMap { it.targets }
            if (daily.isNotEmpty()) weeklyPlanEntryDao.upsertEntries(daily)
            evaluatedTargets.forEach { categoryPlanTargetDao.update(it) }

            weeklyPlanDao.update(
                plan.copy(
                    status = APPROVED_STATUS,
                    note = note?.trim()?.takeIf { it.isNotEmpty() },
                    loadRating = calculateWeeklyLoad(evaluatedTargets)?.rating,
                    selfAssessment = selfAssessment
                )
            )
        }
    }

    companion object {
        const val DRAFT_STATUS = "DRAFT"
        const val APPROVED_STATUS = "APPROVED"

        val VALID_TYPES = setOf("TIME", "CHECK", "COUNTER")
    }
}
