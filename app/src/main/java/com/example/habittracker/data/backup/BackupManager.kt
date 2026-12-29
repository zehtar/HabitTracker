package com.example.habittracker.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.habittracker.data.database.DatabaseProvider
import com.example.habittracker.data.database.HabitDatabase
import com.example.habittracker.data.repository.WeeklyPlanRepository
import kotlinx.coroutines.CancellationException
import com.example.habittracker.data.database.entity.*
import com.example.habittracker.data.repository.WeeklyPlanEvaluationPreferences
import com.example.habittracker.data.repository.WeeklyPlanThresholds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import com.example.habittracker.notification.HabitReminderScheduler
import com.example.habittracker.widget.WidgetUpdater

/**
 * Version 6 distinguishes archives from pauses. Version 5 adds habit creation dates.
 * Version 4 adds weekly-plan evaluation data. Version 3 contains every Room
 * table, and version 2 remains supported for older backups without plans.
 */
object BackupManager {
    private const val BACKUP_VERSION = 6
    private const val PLAN_BACKUP_VERSION = 3
    private const val LEGACY_BACKUP_VERSION = 2
    private val validHabitTypes = setOf("CHECK", "TIME", "COUNTER")

    internal data class BackupData(
        val habits: List<HabitEntity>,
        val entries: List<HabitEntryEntity>,
        val reminders: List<HabitReminderEntity>,
        val pauses: List<HabitPauseEntity>,
        val weeklyPlans: List<WeeklyPlanEntity>,
        val categoryPlans: List<CategoryPlanEntity>,
        val categoryTargets: List<CategoryPlanTargetEntity>,
        val categoryHabits: List<CategoryPlanHabitEntity>,
        val weeklyPlanEntries: List<WeeklyPlanEntryEntity>
    )

    internal data class PreparedImport(
        val version: Int,
        val data: BackupData,
        val thresholds: WeeklyPlanThresholds,
        val defaultThresholds: Boolean
    )

    suspend fun export(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val backup = snapshot(DatabaseProvider.getDatabase(context))
        val root = encode(backup, WeeklyPlanEvaluationPreferences.get(context))
        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
            output.write(root.toString(2).toByteArray(Charsets.UTF_8))
            output.flush()
        } ?: throw IllegalStateException("Не удалось открыть файл для записи")
    }

    internal suspend fun snapshot(database: HabitDatabase): BackupData =
        database.withTransaction {
                BackupData(
                    habits = database.habitDao().getAllHabitsOnce(),
                    entries = database.habitEntryDao().getAllEntriesOnce(),
                    reminders = database.habitReminderDao().getAllRemindersOnce(),
                    pauses = database.habitPauseDao().getAllPausesOnce(),
                    weeklyPlans = database.weeklyPlanDao().getAllOnce(),
                    categoryPlans = database.categoryPlanDao().getAllOnce(),
                    categoryTargets = database.categoryPlanTargetDao().getAllOnce(),
                    categoryHabits = database.categoryPlanHabitDao().getAllOnce(),
                    weeklyPlanEntries = database.weeklyPlanEntryDao().getAllOnce()
                )
            }

    internal fun encode(backup: BackupData, thresholds: WeeklyPlanThresholds): JSONObject =
        JSONObject().apply {
                put("version", BACKUP_VERSION)
                put("habits", backup.habits.toJsonArray { it.toJson() })
                put("entries", backup.entries.toJsonArray { it.toJson() })
                put("reminders", backup.reminders.toJsonArray { it.toJson() })
                put("pauses", backup.pauses.toJsonArray { it.toJson() })
                put("weeklyPlans", backup.weeklyPlans.toJsonArray { it.toJson() })
                put("categoryPlans", backup.categoryPlans.toJsonArray { it.toJson() })
                put("categoryTargets", backup.categoryTargets.toJsonArray { it.toJson() })
                put("categoryHabits", backup.categoryHabits.toJsonArray { it.toJson() })
                put("weeklyPlanEntries", backup.weeklyPlanEntries.toJsonArray { it.toJson() })
                put("weeklyPlanThresholds", JSONObject().apply {
                    put("partial", thresholds.partial)
                    put("good", thresholds.good)
                    put("complete", thresholds.complete)
                })
            }

    internal suspend fun prepare(context: Context, uri: Uri): PreparedImport = withContext(Dispatchers.IO) {
        val jsonText = context.contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        } ?: throw IllegalStateException("Не удалось открыть файл")
        decode(jsonText)
    }

    internal fun decode(jsonText: String): PreparedImport {
        val root = try {
            JSONObject(jsonText)
        } catch (error: Exception) {
            throw IllegalArgumentException("Файл резервной копии повреждён или содержит некорректный JSON", error)
        }

        val version = root.optInt("version", -1)
        if (version !in LEGACY_BACKUP_VERSION..BACKUP_VERSION) {
            throw IllegalArgumentException("Неподдерживаемая версия backup-файла: " + version)
        }

        // Parse and validate everything before touching the current database.
        val parsed = parseBackup(root, version)
        val backup = if (version >= 5) parsed else {
            val starts = (parsed.entries.map { it.habitId to it.date } +
                parsed.pauses.map { it.habitId to it.startDate })
                .groupBy({ it.first }, { it.second })
            val today = LocalDate.now().toString()
            parsed.copy(habits = parsed.habits.map { habit ->
                habit.copy(createdDate = starts[habit.id]?.minOrNull() ?: today)
            })
        }
        validateBackup(backup)
        val settings = root.optJSONObject("weeklyPlanThresholds")
        require(settings != null || (!root.has("weeklyPlanThresholds") && version < 5)) {
            "Отсутствуют или повреждены пороги оценки недели"
        }
        val restoredThresholds = settings?.let { json ->
            WeeklyPlanThresholds(
                partial = json.getInt("partial"),
                good = json.getInt("good"),
                complete = json.getInt("complete")
            )
        } ?: WeeklyPlanThresholds()
        return PreparedImport(version, backup, restoredThresholds, settings == null)
    }

    private suspend fun clearTables(database: HabitDatabase) {
        // Replacement starts a different history even if local integer IDs match.
        database.syncMetadata().apply {
            check(checkpoint()?.stage !in listOf("sending", "received")) {
                "Сначала завершите перенос на ПК"
            }
            check(pendingDay() == null) { "Сначала завершите обмен отметками" }
            check(pendingRecord() == null) { "Сначала завершите обмен карточками и напоминаниями" }
            closePeriods(Long.MAX_VALUE)
            forgetRecords()
            forgetDays()
            forgetCheckpoint()
            forgetOrigin()
            forgetLinks()
            forgetChanges()
        }
        database.weeklyPlanEntryDao().deleteAll()
        database.categoryPlanTargetDao().deleteAll()
        database.categoryPlanHabitDao().deleteAll()
        database.categoryPlanDao().deleteAll()
        database.weeklyPlanDao().deleteAll()
        database.habitReminderDao().deleteAllReminders()
        database.habitPauseDao().deleteAllPauses()
        database.habitEntryDao().deleteAllEntries()
        database.habitDao().deleteAllHabits()
    }

    internal suspend fun replace(database: HabitDatabase, prepared: PreparedImport) =
        database.withTransaction {
            val backup = prepared.data
            val previousReminders = database.habitReminderDao().getAllRemindersOnce()
            clearTables(database)
            if (backup.habits.isNotEmpty()) database.habitDao().insertHabits(backup.habits)
            if (backup.entries.isNotEmpty()) database.habitEntryDao().insertEntries(backup.entries)
            if (backup.pauses.isNotEmpty()) database.habitPauseDao().insertPauses(backup.pauses)
            if (backup.reminders.isNotEmpty()) database.habitReminderDao().insertReminders(backup.reminders)
            if (backup.weeklyPlans.isNotEmpty()) database.weeklyPlanDao().insertAll(backup.weeklyPlans)
            if (backup.categoryPlans.isNotEmpty()) database.categoryPlanDao().insertAll(backup.categoryPlans)
            if (backup.categoryTargets.isNotEmpty()) database.categoryPlanTargetDao().insertAll(backup.categoryTargets)
            if (backup.categoryHabits.isNotEmpty()) database.categoryPlanHabitDao().insertAll(backup.categoryHabits)
            if (backup.weeklyPlanEntries.isNotEmpty()) database.weeklyPlanEntryDao().upsertEntries(backup.weeklyPlanEntries)
            previousReminders
        }

    internal suspend fun restore(context: Context, prepared: PreparedImport): Boolean = withContext(Dispatchers.IO) {
        val previous = replace(DatabaseProvider.getDatabase(context), prepared)
        // Android preferences, alarms and widgets are outside the Room transaction.
        var complete = true
        suspend fun refresh(action: suspend () -> Unit) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                complete = false
            }
        }
        refresh { WeeklyPlanEvaluationPreferences.save(context, prepared.thresholds) }
        val scheduler = HabitReminderScheduler(context.applicationContext)
        previous.forEach { refresh { scheduler.cancelReminder(it.id) } }
        val archived = prepared.data.pauses.filter { it.isArchive && it.endDate == null }.map { it.habitId }.toSet()
        prepared.data.reminders.filter { it.enabled && it.habitId !in archived }
            .forEach { refresh { scheduler.scheduleReminder(it) } }
        refresh { WidgetUpdater.update(context) }
        complete
    }

    suspend fun reset(context: Context) = withContext(Dispatchers.IO) {
        val database = DatabaseProvider.getDatabase(context)
        val previousReminders = database.habitReminderDao().getAllRemindersOnce()
        database.withTransaction {
            clearTables(database)
        }
        val reminderScheduler = HabitReminderScheduler(context.applicationContext)
        previousReminders.forEach { reminderScheduler.cancelReminder(it.id) }
        WidgetUpdater.update(context)
    }

    private fun parseBackup(root: JSONObject, version: Int): BackupData {
        val habits = root.requiredArray("habits").mapObjects { json ->
            HabitEntity(
                id = json.getInt("id"),
                name = json.getString("name"),
                icon = json.getString("icon"),
                color = json.getLong("color"),
                habitType = json.optString("habitType", "TIME").uppercase(),
                createdDate = if (version >= 5) json.getString("createdDate") else LocalDate.now().toString(),
                guideline = json.nullableString("guideline"),
                category = if (version >= PLAN_BACKUP_VERSION) json.nullableString("category") else null,
                priority = if (version >= PLAN_BACKUP_VERSION) json.optString("priority", "IMPORTANT") else "IMPORTANT",
                streakResetDate = if (version >= PLAN_BACKUP_VERSION) json.nullableString("streakResetDate") else null
            )
        }

        val entries = root.requiredArray("entries").mapObjects { json ->
            HabitEntryEntity(
                id = json.getInt("id"),
                habitId = json.getInt("habitId"),
                date = json.getString("date"),
                completed = json.getBoolean("completed"),
                minutesSpent = json.getInt("minutesSpent"),
                count = json.optInt("count", 0)
            )
        }

        if (version == LEGACY_BACKUP_VERSION) {
            return BackupData(habits, entries, emptyList(), emptyList(), emptyList(),
                emptyList(), emptyList(), emptyList(), emptyList())
        }

        return BackupData(
            habits = habits,
            entries = entries,
            reminders = root.requiredArray("reminders").mapObjects { json ->
                HabitReminderEntity(
                    id = json.getInt("id"),
                    habitId = json.getInt("habitId"),
                    hour = json.getInt("hour"),
                    minute = json.getInt("minute"),
                    enabled = json.getBoolean("enabled"),
                    repeatType = json.getString("repeatType"),
                    requireCompletion = json.getBoolean("requireCompletion")
                )
            },
            pauses = root.requiredArray("pauses").mapObjects { json ->
                HabitPauseEntity(
                    id = json.getInt("id"),
                    habitId = json.getInt("habitId"),
                    startDate = json.getString("startDate"),
                    endDate = json.nullableString("endDate"),
                    isArchive = version >= 6 && json.getBoolean("isArchive"),
                    completedAtStart = version >= 6 && json.getBoolean("completedAtStart")
                )
            },
            weeklyPlans = root.requiredArray("weeklyPlans").mapObjects { json ->
                WeeklyPlanEntity(
                    id = json.getInt("id"),
                    weekStartDate = json.getString("weekStartDate"),
                    weekEndDate = json.getString("weekEndDate"),
                    createdAt = json.getString("createdAt"),
                    status = json.getString("status"),
                    note = json.nullableString("note"),
                    loadRating = json.nullableString("loadRating"),
                    selfAssessment = if (version >= 4 && !json.isNull("selfAssessment")) json.getInt("selfAssessment") else null
                )
            },
            categoryPlans = root.requiredArray("categoryPlans").mapObjects { json ->
                CategoryPlanEntity(
                    id = json.getInt("id"),
                    weeklyPlanId = json.getInt("weeklyPlanId"),
                    categoryKey = json.getString("categoryKey"),
                    categoryName = json.getString("categoryName")
                )
            },
            categoryTargets = root.requiredArray("categoryTargets").mapObjects { json ->
                CategoryPlanTargetEntity(
                    id = json.getInt("id"),
                    categoryPlanId = json.getInt("categoryPlanId"),
                    targetType = json.getString("targetType"),
                    targetValue = json.getInt("targetValue"),
                    unit = json.getString("unit"),
                    actualValue = if (json.isNull("actualValue")) null else json.getInt("actualValue")
                )
            },
            categoryHabits = root.requiredArray("categoryHabits").mapObjects { json ->
                CategoryPlanHabitEntity(
                    id = json.getInt("id"),
                    categoryPlanId = json.getInt("categoryPlanId"),
                    habitId = json.getInt("habitId"),
                    habitName = json.getString("habitName"),
                    habitType = json.getString("habitType")
                )
            },
            weeklyPlanEntries = root.requiredArray("weeklyPlanEntries").mapObjects { json ->
                WeeklyPlanEntryEntity(
                    id = json.getInt("id"),
                    weeklyPlanId = json.getInt("weeklyPlanId"),
                    habitId = json.getInt("habitId"),
                    date = json.getString("date"),
                    habitType = json.getString("habitType"),
                    completed = json.getBoolean("completed"),
                    minutesSpent = json.getInt("minutesSpent"),
                    count = json.getInt("count")
                )
            }
        )
    }

    private fun validateBackup(data: BackupData) {
        fun <T> uniqueIds(items: List<T>, id: (T) -> Int, table: String) {
            require(items.all { id(it) > 0 }) { "Некорректные ID в таблице " + table }
            require(items.map(id).distinct().size == items.size) { "Повторяющиеся ID в таблице " + table }
        }

        fun validDate(value: String) {
            try {
                LocalDate.parse(value)
            } catch (error: Exception) {
                throw IllegalArgumentException("Некорректная дата в backup: " + value, error)
            }
        }

        uniqueIds(data.habits, { it.id }, "habits")
        uniqueIds(data.entries, { it.id }, "entries")
        uniqueIds(data.reminders, { it.id }, "reminders")
        uniqueIds(data.pauses, { it.id }, "pauses")
        uniqueIds(data.weeklyPlans, { it.id }, "weeklyPlans")
        uniqueIds(data.categoryPlans, { it.id }, "categoryPlans")
        uniqueIds(data.categoryTargets, { it.id }, "categoryTargets")
        uniqueIds(data.categoryHabits, { it.id }, "categoryHabits")
        uniqueIds(data.weeklyPlanEntries, { it.id }, "weeklyPlanEntries")

        val habitIds = data.habits.map { it.id }.toSet()
        val weeklyPlanIds = data.weeklyPlans.map { it.id }.toSet()
        val categoryPlanIds = data.categoryPlans.map { it.id }.toSet()

        data.habits.forEach { habit ->
            require(habit.name.isNotBlank()) { "Пустое название привычки, ID " + habit.id }
            require(habit.habitType.uppercase() in validHabitTypes) {
                "Неизвестный тип привычки '" + habit.habitType + "', ID " + habit.id
            }
            validDate(habit.createdDate)
            habit.streakResetDate?.let { validDate(it) }
        }

        data.entries.forEach { entry ->
            require(entry.habitId in habitIds) {
                "Запись ссылается на отсутствующую привычку, ID " + entry.habitId
            }
            validDate(entry.date)
            require(entry.minutesSpent >= 0 && entry.count >= 0) {
                "Отрицательные значения в записи, ID " + entry.id
            }
        }
        require(data.entries.map { it.habitId.toString() + "|" + it.date }.distinct().size == data.entries.size) {
            "Повторяющиеся записи одной привычки за одну дату"
        }

        data.reminders.forEach { reminder ->
            require(reminder.habitId in habitIds) {
                "Напоминание ссылается на отсутствующую привычку, ID " + reminder.habitId
            }
            require(reminder.hour in 0..23 && reminder.minute in 0..59) {
                "Некорректное время напоминания, ID " + reminder.id
            }
            require(reminder.repeatType.isNotBlank()) { "Не указана периодичность напоминания, ID " + reminder.id }
        }

        val archived = data.pauses.filter { it.isArchive && it.endDate == null }
        require(archived.distinctBy { it.habitId }.size == archived.size) { "Повторяющийся открытый архив привычки" }
        data.pauses.forEach { pause ->
            require(pause.habitId in habitIds) {
                "Пауза ссылается на отсутствующую привычку, ID " + pause.habitId
            }
            validDate(pause.startDate)
            pause.endDate?.let {
                validDate(it)
                require(it >= pause.startDate) { "Дата окончания паузы раньше даты начала, ID " + pause.id }
            }
        }

        data.weeklyPlans.forEach { plan ->
            validDate(plan.weekStartDate)
            validDate(plan.weekEndDate)
            val start = LocalDate.parse(plan.weekStartDate)
            require(start.dayOfWeek == java.time.DayOfWeek.MONDAY && plan.weekEndDate == start.plusDays(6).toString()) {
                "Некорректный период недельного плана, ID " + plan.id
            }
            require(plan.status == WeeklyPlanRepository.DRAFT_STATUS || plan.status == WeeklyPlanRepository.APPROVED_STATUS) {
                "Неизвестный статус недельного плана, ID " + plan.id
            }
            require(plan.selfAssessment == null || plan.selfAssessment in 1..5) {
                "Некорректная самооценка недели, ID " + plan.id
            }
        }
        require(data.weeklyPlans.map { it.weekStartDate }.distinct().size == data.weeklyPlans.size) {
            "Несколько недельных планов имеют одну дату начала"
        }

        data.categoryPlans.forEach { category ->
            require(category.weeklyPlanId in weeklyPlanIds) {
                "Категория ссылается на отсутствующий недельный план, ID " + category.weeklyPlanId
            }
        }
        data.categoryTargets.forEach { target ->
            require(target.categoryPlanId in categoryPlanIds) {
                "Цель ссылается на отсутствующую категорию, ID " + target.categoryPlanId
            }
            require(target.targetType in validHabitTypes && target.unit.isNotBlank() && target.targetValue > 0) {
                "Некорректная цель, ID " + target.id
            }
            require(target.actualValue == null || target.actualValue >= 0) {
                "Некорректное фактическое значение цели, ID " + target.id
            }
        }
        require(data.categoryTargets.map { it.categoryPlanId.toString() + "|" + it.targetType }.distinct().size == data.categoryTargets.size) {
            "Повторяющиеся цели одного типа в категории"
        }

        // These are historical snapshots. Their habitId may refer to a
        // habit that was deleted after the weekly plan was created.
        data.categoryHabits.forEach { snapshot ->
            require(snapshot.habitId > 0 && snapshot.habitType in validHabitTypes) {
                "Некорректный снимок привычки, ID " + snapshot.id
            }
            require(snapshot.categoryPlanId in categoryPlanIds) {
                "Снимок привычки ссылается на отсутствующую категорию, ID " + snapshot.categoryPlanId
            }
        }
        require(data.categoryHabits.map { it.categoryPlanId.toString() + "|" + it.habitId }.distinct().size == data.categoryHabits.size) {
            "Повторяющиеся привычки в снимке категории"
        }

        val plans = data.weeklyPlans.associateBy { it.id }
        val owners = data.categoryPlans.associate { it.id to it.weeklyPlanId }
        val snapshots = data.categoryHabits.map {
            Triple(owners.getValue(it.categoryPlanId), it.habitId, it.habitType)
        }.toSet()
        data.weeklyPlanEntries.forEach { entry ->
            require(entry.weeklyPlanId in weeklyPlanIds) {
                "Запись ссылается на отсутствующий недельный план, ID " + entry.weeklyPlanId
            }
            validDate(entry.date)
            val plan = plans.getValue(entry.weeklyPlanId)
            require(entry.date in plan.weekStartDate..plan.weekEndDate &&
                Triple(plan.id, entry.habitId, entry.habitType) in snapshots) {
                "Запись не соответствует неделе или снимку привычки, ID " + entry.id
            }
            require(entry.minutesSpent >= 0 && entry.count >= 0) {
                "Отрицательные значения в недельной записи, ID " + entry.id
            }
        }
        require(data.weeklyPlanEntries.map {
            it.weeklyPlanId.toString() + "|" + it.habitId + "|" + it.date
        }.distinct().size == data.weeklyPlanEntries.size) {
            "Повторяющиеся записи недельного плана"
        }
    }

    private fun JSONObject.nullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else getString(key)

    private fun JSONObject.requiredArray(key: String): JSONArray =
        optJSONArray(key) ?: throw IllegalArgumentException("В backup отсутствует список '" + key + "'")

    private inline fun <T> JSONArray.mapObjects(transform: (JSONObject) -> T): List<T> =
        (0 until length()).map { index ->
            try {
                transform(getJSONObject(index))
            } catch (error: Exception) {
                throw IllegalArgumentException("Некорректная запись '" + index + "' в backup", error)
            }
        }

    private inline fun <T> List<T>.toJsonArray(transform: (T) -> JSONObject): JSONArray =
        JSONArray().also { array -> forEach { array.put(transform(it)) } }

    private fun JSONObject.putNullable(key: String, value: String?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun HabitEntity.toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("icon", icon); put("color", color)
        put("habitType", habitType); putNullable("guideline", guideline)
        putNullable("category", category); put("priority", priority)
        put("createdDate", createdDate)
        putNullable("streakResetDate", streakResetDate)
    }

    private fun HabitEntryEntity.toJson() = JSONObject().apply {
        put("id", id); put("habitId", habitId); put("date", date)
        put("completed", completed); put("minutesSpent", minutesSpent); put("count", count)
    }

    private fun HabitReminderEntity.toJson() = JSONObject().apply {
        put("id", id); put("habitId", habitId); put("hour", hour); put("minute", minute)
        put("enabled", enabled); put("repeatType", repeatType); put("requireCompletion", requireCompletion)
    }

    private fun HabitPauseEntity.toJson() = JSONObject().apply {
        put("id", id); put("habitId", habitId); put("startDate", startDate)
        putNullable("endDate", endDate)
        put("isArchive", isArchive)
        put("completedAtStart", completedAtStart)
    }

    private fun WeeklyPlanEntity.toJson() = JSONObject().apply {
        put("id", id); put("weekStartDate", weekStartDate); put("weekEndDate", weekEndDate)
        put("createdAt", createdAt); put("status", status); putNullable("note", note)
        putNullable("loadRating", loadRating); put("selfAssessment", selfAssessment ?: JSONObject.NULL)
    }

    private fun CategoryPlanEntity.toJson() = JSONObject().apply {
        put("id", id); put("weeklyPlanId", weeklyPlanId)
        put("categoryKey", categoryKey); put("categoryName", categoryName)
    }

    private fun CategoryPlanTargetEntity.toJson() = JSONObject().apply {
        put("id", id); put("categoryPlanId", categoryPlanId); put("targetType", targetType)
        put("targetValue", targetValue); put("unit", unit)
        put("actualValue", actualValue ?: JSONObject.NULL)
    }

    private fun CategoryPlanHabitEntity.toJson() = JSONObject().apply {
        put("id", id); put("categoryPlanId", categoryPlanId); put("habitId", habitId)
        put("habitName", habitName); put("habitType", habitType)
    }

    private fun WeeklyPlanEntryEntity.toJson() = JSONObject().apply {
        put("id", id); put("weeklyPlanId", weeklyPlanId); put("habitId", habitId)
        put("date", date); put("habitType", habitType); put("completed", completed)
        put("minutesSpent", minutesSpent); put("count", count)
    }
}
