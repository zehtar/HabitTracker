package com.example.habittracker.sync

import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

internal enum class Failure(val messageRu: String) {
    REPORT("Итоги недели на ПК отличаются. Обмен остановлен, локальный отчёт сохранён."),
    SIZE("Размер снимка превышает лимит сервера."),
    NONEMPTY("Профиль занят. Для переноса нужен отдельный пустой тестовый профиль. Не очищайте рабочую базу."),
    PREVIEW("Нужна новая предварительная проверка."),
    INVALID("Сервер отклонил структуру снимка."),
    FOREIGN("В журнале есть другие данные. Для этой проверки нужен отдельный пустой тестовый профиль. Не очищайте рабочую базу."),
    QR("Приглашение не распознано. Покажите QR из панели Tailap OS."),
    CERT("Не совпадает ключ или IP сертификата, либо истёк срок действия. Передача остановлена."),
    TLS("Не удалось установить защищённое соединение с ПК."),
    NETWORK("ПК недоступен. Проверьте домашнюю сеть и запуск сервера."),
    SERVER("Ошибка сервера. Повторите проверку позже."),
    AUTH("Доступ отклонён. Проверьте в панели, не отозван ли ключ. Для новой привязки нужен новый QR."),
    SCOPE("Нужно приглашение с правом sync. Проверьте и отзовите лишнюю регистрацию на ПК."),
    PAIR("Привязка не подтверждена. Проверьте регистрации на ПК, отзовите лишние и создайте новый QR."),
    KEY("Не удалось прочитать ключ на телефоне. Привяжите устройство заново и проверьте старую регистрацию на ПК."),
    SAVE("Не удалось сохранить доступ. Отзовите новую регистрацию на ПК и создайте другой QR."),
    HISTORY("История на сервере изменилась. Проверка остановлена."),
    CONFLICT("Конфликт данных на сервере. Обмен остановлен."),
    MORE("Журнал содержит непрочитанные изменения."),
    REQUEST("Проверьте версию сервера и адрес запроса."),
    UNKNOWN_TYPE("Неизвестный тип изменения. Обновите клиент."),
    FORMAT("Ответ не соответствует контракту v1.")
}

internal class Stopped(val reason: Failure) : Exception(reason.name)
internal fun stop(reason: Failure): Nothing = throw Stopped(reason)

internal fun httpFailure(status: Int, body: String, pairing: Boolean): Failure = when {
    status in 300..399 -> Failure.REQUEST
    pairing -> Failure.PAIR
    status == 413 -> Failure.SIZE
    status == 422 -> Failure.INVALID
    status == 412 -> if (runCatching { JSONObject(body).optString("error") }.getOrNull() in listOf("preview_required", "snapshot_changed")) Failure.PREVIEW else Failure.REQUEST
    status == 401 -> Failure.AUTH
    status == 403 -> Failure.SCOPE
    status >= 500 -> Failure.SERVER
    status == 409 -> when (runCatching { JSONObject(body).optString("error") }.getOrNull()) {
        "profile_not_empty" -> Failure.NONEMPTY
        "import_reused", "history_changed" -> Failure.HISTORY
        "more_changes" -> Failure.MORE
        else -> Failure.CONFLICT
    }
    else -> Failure.REQUEST
}

internal fun String.uuid(): UUID = UUID.fromString(this).also { require(it.toString().equals(this, true)) }
private fun JSONObject.str(k: String) = get(k) as String
private fun JSONObject.id(k: String = "id") = str(k).uuid()
private fun JSONObject.date(k: String) = LocalDate.parse(str(k))
private fun JSONObject.flag(k: String) = get(k) as Boolean
private fun JSONObject.number(k: String): Long = when (val value = get(k)) {
    is Long -> value
    is Int -> value.toLong()
    else -> stop(Failure.FORMAT)
}
private fun JSONObject.int(k: String) = number(k).also { require(it in 0..Int.MAX_VALUE.toLong()) }.toInt()
private inline fun <T> JSONObject.optional(k: String, read: () -> T): T? = if (isNull(k)) null else read()
private inline fun <T> JSONObject.rows(k: String, read: JSONObject.() -> T): List<T> {
    val array = getJSONArray(k)
    return List(array.length()) { array.getJSONObject(it).read() }
}

internal sealed interface Payload
internal class Period(val id: UUID, val habitId: UUID, val start: LocalDate, val end: LocalDate?,
    val archive: Boolean, val completedAtStart: Boolean, val version: Long, val deleted: Boolean)
internal class Habit(val name: String, val icon: String, val color: Long, val type: String,
    val guideline: String?, val category: String?, val priority: String, val reset: LocalDate?,
    val created: LocalDate, val transition: Period?, val finishedPause: Period?, val periods: List<Period>? = null) : Payload
internal class Day(val habitId: UUID, val date: LocalDate, val completed: Boolean,
    val minutes: Int, val count: Int) : Payload
internal class Reminder(val habitId: UUID, val hour: Int, val minute: Int, val enabled: Boolean,
    val repeat: String, val requireCompletion: Boolean) : Payload
internal class Thresholds(val id: Int, val partial: Int, val good: Int, val complete: Int) : Payload
internal class Category(val id: UUID, val plan: UUID, val key: String, val name: String)
internal class Member(val id: UUID, val category: UUID, val habit: UUID, val name: String, val type: String)
internal class Target(val id: UUID, val category: UUID, val type: String, val value: Int,
    val unit: String, val actual: Int?)
internal class Snapshot(val id: UUID, val plan: UUID, val type: String, val day: Day)
internal class Week(val start: LocalDate, val end: LocalDate, val created: String,
    val status: String, val note: String?, val rating: String?, val assessment: Int?,
    val categories: List<Category>, val members: List<Member>, val targets: List<Target>,
    val days: List<Snapshot>, val progress: Int?, val load: Int?) : Payload
internal class Change(val sequence: Long, val operationId: UUID, val id: UUID, val version: Long,
    val deleted: Boolean, val payload: Payload)
internal class Page(val nextCursor: String, val hasMore: Boolean, val changes: List<Change>)

private fun JSONObject.period(k: String) = optional(k) {
    getJSONObject(k).readPeriod()
}
private fun JSONObject.readPeriod() = with(this) {
    Period(id(), id("habitId"), date("startDate"), optional("endDate") { date("endDate") },
        flag("isArchive"), flag("completedAtStart"), number("version"), flag("deleted"))
}
private fun JSONObject.day() = Day(id("habitId"), date("date"), flag("completed"), int("minutesSpent"), int("count"))
private fun JSONObject.week(): Week {
    val p = getJSONObject("plan")
    return Week(p.date("weekStartDate"), p.date("weekEndDate"), p.str("createdAt").also { DateTimeFormatter.ISO_DATE_TIME.parse(it) },
        p.str("status"), p.optional("note") { p.str("note") }, p.optional("loadRating") { p.str("loadRating") },
        p.optional("selfAssessment") { p.int("selfAssessment") },
        rows("categories") { Category(id(), id("weeklyPlanId"), str("categoryKey"), str("categoryName")) },
        rows("habits") { Member(id(), id("categoryPlanId"), id("habitId"), str("habitName"), str("habitType")) },
        rows("targets") { Target(id(), id("categoryPlanId"), str("targetType"), int("targetValue"),
            str("unit"), optional("actualValue") { int("actualValue") }) },
        rows("days") { Snapshot(id(), id("weeklyPlanId"), str("habitType"), day()) },
        optional("progress") { int("progress") }, optional("load") { int("load") })
}

private fun JSONObject.change(): Change {
    val type = str("entityType")
    val entity = id("entityId")
    val version = number("version")
    val deleted = flag("deleted")
    val data = getJSONObject("payload")
    val record = when (type) {
        "Habit" -> data.getJSONObject("habit")
        "WeeklyPlan" -> data.getJSONObject("plan")
        "Reminder", "DailyEntry", "Thresholds" -> data
        else -> stop(Failure.UNKNOWN_TYPE)
    }
    require(record.number("version") == version)
    if (type != "Thresholds") require(record.id() == entity && record.flag("deleted") == deleted)
    val payload = with(record) {
        when (type) {
            "Habit" -> Habit(str("name"), str("icon"), number("color"), str("habitType"),
                optional("guideline") { str("guideline") }, optional("category") { str("category") },
                str("priority"), optional("streakResetDate") { date("streakResetDate") }, date("createdDate"),
                data.period("transition"), data.period("finishedPause"), if (!data.has("periods")) null else
                    data.rows("periods") { readPeriod() }.also { all ->
                        require(version == 1L && all.all { it.habitId == entity && it.version == 1L && !it.deleted })
                        require(all.distinctBy { it.id }.size == all.size)
                        require(data.isNull("transition") && data.isNull("finishedPause"))
                    })
            "DailyEntry" -> day()
            "Reminder" -> Reminder(id("habitId"), int("hour"), int("minute"), flag("enabled"),
                str("repeatType"), flag("requireCompletion"))
            "Thresholds" -> Thresholds(int("id"), int("partial"), int("good"), int("complete"))
            else -> data.week()
        }
    }
    return Change(number("sequence"), id("operationId"), entity, version, deleted, payload)
}

internal fun decodePage(body: String): Page = try {
    with(JSONObject(body)) {
        val cursor = str("nextCursor").also { require(it.isNotBlank()) }
        val changes = rows("changes") { change() }
        require(changes.zipWithNext().all { (a, b) -> a.sequence < b.sequence })
        Page(cursor, flag("hasMore"), changes)
    }
} catch (e: Stopped) {
    throw e
} catch (_: Exception) {
    stop(Failure.FORMAT)
}
