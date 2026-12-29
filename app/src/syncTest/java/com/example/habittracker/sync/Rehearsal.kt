package com.example.habittracker.sync

import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.backup.BackupManager.BackupData
import com.example.habittracker.data.database.HabitDatabase
import java.io.ByteArrayOutputStream

private fun BackupData.ordered() = copy(
    habits = habits.sortedBy { it.id },
    entries = entries.sortedBy { it.id },
    reminders = reminders.sortedBy { it.id },
    pauses = pauses.sortedBy { it.id },
    weeklyPlans = weeklyPlans.sortedBy { it.id },
    categoryPlans = categoryPlans.sortedBy { it.id },
    categoryTargets = categoryTargets.sortedBy { it.id },
    categoryHabits = categoryHabits.sortedBy { it.id },
    weeklyPlanEntries = weeklyPlanEntries.sortedBy { it.id }
)

internal fun auditCopy(source: BackupManager.PreparedImport, restored: BackupData): String {
    val data = source.data
    if (data.ordered() != restored.ordered())
        return "Содержимое таблиц после восстановления отличается. Не используйте копию для переноса."
    // Thresholds live outside Room. Test their file representation without touching preferences.
    val roundTrip = BackupManager.decode(BackupManager.encode(restored, source.thresholds).toString())
    if (roundTrip.data != restored || roundTrip.thresholds != source.thresholds)
        return "Повторный экспорт изменил данные или пороги. Перенос остановлен."
    val known = data.habits.map { it.id }.toSet()
    val missing = (data.categoryHabits.map { it.habitId } + data.weeklyPlanEntries.map { it.habitId })
        .toSet() - known
    val archives = data.pauses.count { it.isArchive }
    val dates = data.entries.map { it.date }
    return buildString {
        appendLine("Копия v${source.version} проверена · совпали 9 таблиц и пороги")
        if (source.version < 6) appendLine("Старая версия. Сверены данные после преобразования. Для переноса сделайте свежий экспорт.")
        appendLine("Привычки — ${data.habits.size} · отметки — ${dates.size}")
        if (dates.isNotEmpty()) appendLine("Даты отметок — ${dates.minOrNull()} … ${dates.maxOrNull()}")
        appendLine("Напоминания — ${data.reminders.size} · паузы — ${data.pauses.size - archives} · архивы — $archives")
        appendLine("Недели — ${data.weeklyPlans.size} · утверждено — ${data.weeklyPlans.count { it.status == "APPROVED" }}")
        appendLine("Категории — ${data.categoryPlans.size} · цели — ${data.categoryTargets.size} · участники — ${data.categoryHabits.size}")
        appendLine("Отметки в снимках — ${data.weeklyPlanEntries.size} · отсутствующие привычки в планах — ${missing.size}")
        appendLine("Сбросы серии — ${data.habits.count { it.streakResetDate != null }} · выполнено к началу паузы или архива — ${data.pauses.count { it.completedAtStart }}")
        append("Проверено локально. Перенос истории на сервер пока недоступен.")
    }
}

private class TooLarge : Exception()

internal suspend fun rehearse(context: Context, uri: Uri): String {
    check(context.packageName == "com.example.habittracker.synctest")
    val prepared = try {
        val text = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (output.size() + n > 8 * 1024 * 1024) throw TooLarge()
                output.write(buffer, 0, n)
            }
            output.toString("UTF-8")
        } ?: return "Не удалось открыть копию."
        BackupManager.decode(text)
    } catch (_: TooLarge) {
        return "Копия больше 8 МиБ. Для проверки в памяти нужен другой способ чтения."
    } catch (_: Exception) {
        return "Не удалось прочитать или проверить файл. Выберите свежую копию .habit."
    }
    // Never use DatabaseProvider, restore(), notification scheduling or the network queue here.
    val scratch = Room.inMemoryDatabaseBuilder(context, HabitDatabase::class.java).build()
    return try {
        BackupManager.replace(scratch, prepared)
        auditCopy(prepared, BackupManager.snapshot(scratch))
    } finally {
        scratch.close()
    }
}
