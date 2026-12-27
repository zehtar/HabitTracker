package com.example.habittracker.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.habittracker.data.database.DatabaseProvider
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
 * Version 3 contains every Room table. Version 2 remains supported for
 * compatibility with backups created before reminders, pauses and plans
 * were included in backup files.
 */
object BackupManager {
    private const val BACKUP_VERSION = 4
    private const val PLAN_BACKUP_VERSION = 3
    private const val LEGACY_BACKUP_VERSION = 2
    private val validHabitTypes = setOf("CHECK", "TIME", "COUNTER")

    private data class BackupData(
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

    suspend fun export(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val database = DatabaseProvider.getDatabase(context)
        val backup = database.withTransaction {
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

        val root = JSONObject().apply {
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
            val thresholds = WeeklyPlanEvaluationPreferences.get(context)
            put("weeklyPlanThresholds", JSONObject().apply {
                put("partial", thresholds.partial)
                put("good", thresholds.good)
                put("complete", thresholds.complete)
            })
        }

        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
            output.write(root.toString(2).toByteArray(Charsets.UTF_8))
            output.flush()
        } ?: throw IllegalStateException("Не удалось открыть файл для записи")
    }

    suspend fun import(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val jsonText = context.contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        } ?: throw IllegalStateException("Не удалось открыть файл")

        val root = try {
            JSONObject(jsonText)
        } catch (error: Exception) {
            throw IllegalArgumentException("Файл резервной копии повреждён или содержит некорректный JSON", error)
        }

        val version = root.optInt("version", -1)
        if (version != BACKUP_VERSION && version != PLAN_BACKUP_VERSION && version != LEGACY_BACKUP_VERSION) {
            throw IllegalArgumentException("Неподдерживаемая версия backup-файла: " + version)
        }

        // Parse and validate everything before touching the current database.
        val backup = parseBackup(root, version)
        validateBackup(backup)
        val restoredThresholds = root.optJSONObject("weeklyPlanThresholds")?.let { json ->
            WeeklyPlanThresholds(
                partial = json.getInt("partial"),
                good = json.getInt("good"),
                complete = json.getInt("complete")
            )
        }

        val database = DatabaseProvider.getDatabase(context)
        val previousReminders = database.habitReminderDao().getAllRemindersOnce()
        database.withTransaction {
            // Delete child tables first to respect Room foreign keys.
            // Legacy v2 backups do not contain weekly plans, so preserve those
            // historical snapshots instead of silently deleting them.
            if (version >= PLAN_BACKUP_VERSION) {
                database.weeklyPlanEntryDao().deleteAll()
                database.categoryPlanTargetDao().deleteAll()
                database.categoryPlanHabitDao().deleteAll()
                database.categoryPlanDao().deleteAll()
                database.weeklyPlanDao().deleteAll()
            }
            database.habitReminderDao().deleteAllReminders()
            database.habitPauseDao().deleteAllPauses()
            database.habitEntryDao().deleteAllEntries()
            database.habitDao().deleteAllHabits()

            // Insert parent tables before dependent records.
            if (backup.habits.isNotEmpty()) database.habitDao().insertHabits(backup.habits)
            if (backup.entries.isNotEmpty()) database.habitEntryDao().insertEntries(backup.entries)
            if (backup.pauses.isNotEmpty()) database.habitPauseDao().insertPauses(backup.pauses)
            if (backup.reminders.isNotEmpty()) database.habitReminderDao().insertReminders(backup.reminders)
            if (version >= PLAN_BACKUP_VERSION) {
                if (backup.weeklyPlans.isNotEmpty()) database.weeklyPlanDao().insertAll(backup.weeklyPlans)
                if (backup.categoryPlans.isNotEmpty()) database.categoryPlanDao().insertAll(backup.categoryPlans)
                if (backup.categoryTargets.isNotEmpty()) database.categoryPlanTargetDao().insertAll(backup.categoryTargets)
                if (backup.categoryHabits.isNotEmpty()) database.categoryPlanHabitDao().insertAll(backup.categoryHabits)
                if (backup.weeklyPlanEntries.isNotEmpty()) database.weeklyPlanEntryDao().upsertEntries(backup.weeklyPlanEntries)
            }
        }

        restoredThresholds?.let { WeeklyPlanEvaluationPreferences.save(context, it) }

        // Database restoration is complete. Refresh OS alarms and the widget
        // separately so a scheduler failure cannot roll back restored data.
        val reminderScheduler = HabitReminderScheduler(context.applicationContext)
        previousReminders.forEach { reminderScheduler.cancelReminder(it.id) }
        backup.reminders.filter { it.enabled }.forEach { reminderScheduler.scheduleReminder(it) }
        WidgetUpdater.update(context)
    }

    suspend fun reset(context: Context) = withContext(Dispatchers.IO) {
        val database = DatabaseProvider.getDatabase(context)
        val previousReminders = database.habitReminderDao().getAllRemindersOnce()
        database.withTransaction {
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
                habitType = json.optString("habitType", "TIME"),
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
                    endDate = json.nullableString("endDate")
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
                    selfAssessment = if (version >= BACKUP_VERSION && !json.isNull("selfAssessment")) json.getInt("selfAssessment") else null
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
            require(plan.weekEndDate >= plan.weekStartDate) { "Некорректный период недельного плана, ID " + plan.id }
        }
        data.weeklyPlans.forEach { plan ->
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
            require(target.targetType.isNotBlank() && target.unit.isNotBlank() && target.targetValue > 0) {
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
            require(snapshot.categoryPlanId in categoryPlanIds) {
                "Снимок привычки ссылается на отсутствующую категорию, ID " + snapshot.categoryPlanId
            }
        }
        require(data.categoryHabits.map { it.categoryPlanId.toString() + "|" + it.habitId }.distinct().size == data.categoryHabits.size) {
            "Повторяющиеся привычки в снимке категории"
        }

        data.weeklyPlanEntries.forEach { entry ->
            require(entry.weeklyPlanId in weeklyPlanIds) {
                "Запись ссылается на отсутствующий недельный план, ID " + entry.weeklyPlanId
            }
            validDate(entry.date)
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
