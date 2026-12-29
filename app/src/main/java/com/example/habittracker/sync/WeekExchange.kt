package com.example.habittracker.sync

import com.example.habittracker.data.database.*
import com.example.habittracker.data.database.entity.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val WEEK = "weekly_plans"

internal fun weekAction(serverStatus: String, localStatus: String, saved: Boolean): String = when {
    serverStatus == "APPROVED" -> "reopen"
    saved && localStatus == "APPROVED" -> "approve"
    else -> "save"
}

internal class WeekExchange(private val db: HabitDatabase) {
    private val dao = db.syncMetadata()

    suspend fun prepare(limit: Long): SyncRecord? {
        val key = dao.nextWeek(limit) ?: run {
            if (dao.nextWeek(Long.MAX_VALUE) == null) dao.clearChildren(limit)
            return null
        }
        val plan = db.weeklyPlanDao().getById(key.localId) ?: stop(Failure.CONFLICT)
        val previous = dao.record(WEEK, plan.id) ?: run {
            val identity = dao.identity(WEEK, plan.id) ?: SyncIdentity(WEEK, plan.id,
                UUID.randomUUID().toString()).also { dao.assign(listOf(it)) }
            SyncRecord(WEEK, plan.id, identity.remote, 0, "{}")
        }
        val base = JSONObject(previous.baseline)
        val action = weekAction(base.optString("status"), plan.status, base.optLong("saved", -1) == key.position)
        val request = JSONObject().put("action", action).put("baseVersion", previous.version)
            .put("operationId", UUID.randomUUID().toString())
        when (action) {
            "approve" -> {
                if (!base.optBoolean("matches", false) || dao.nextDay(Long.MAX_VALUE) != null)
                    stop(Failure.REPORT)
                request.put("note", plan.note).put("selfAssessment", plan.selfAssessment)
            }
            "save" -> {
                val groups = JSONArray()
                val unique = mutableSetOf<String>()
                for (category in db.categoryPlanDao().getForWeek(plan.id)) {
                    val members = JSONArray()
                    for (member in db.categoryPlanHabitDao().getForCategory(category.id)) {
                        val id = dao.identity("habits", member.habitId)?.remote ?: stop(Failure.CONFLICT)
                        if (!unique.add(id)) stop(Failure.CONFLICT)
                        members.put(id)
                    }
                    val targets = JSONArray()
                    for (target in db.categoryPlanTargetDao().getForCategory(category.id)) {
                        targets.put(JSONObject().put("type", target.targetType).put("unit", target.unit)
                            .put("value", target.targetValue))
                    }
                    groups.put(JSONObject().put("key", category.categoryKey).put("name", category.categoryName)
                        .put("habits", members).put("targets", targets))
                }
                request.put("monday", plan.weekStartDate).put("groups", groups)
            }
        }
        return previous.copy(position = key.position, request = request.toString()).also { dao.saveRecord(it) }
    }

    private suspend fun matches(plan: WeeklyPlanEntity, week: Week): Boolean {
        val groups = db.categoryPlanDao().getForWeek(plan.id)
        if (groups.size != week.categories.size || plan.weekStartDate != week.start.toString() ||
            plan.weekEndDate != week.end.toString()) return false
        for (group in groups) {
            val server = week.categories.singleOrNull { it.key == group.categoryKey } ?: return false
            if (server.name != group.categoryName) return false
            val members = db.categoryPlanHabitDao().getForCategory(group.id)
            val actual = week.members.filter { it.category == server.id }
            if (actual.size != members.size) return false
            for (m in members) {
                val id = dao.identity("habits", m.habitId)?.remote ?: return false
                if (actual.none { it.habit.toString() == id && it.type == m.habitType && it.name == m.habitName }) return false
            }
            val targets = db.categoryPlanTargetDao().getForCategory(group.id)
            val values = week.targets.filter { it.category == server.id }
            if (values.size != targets.size || targets.any { t ->
                values.none { it.type == t.targetType && it.unit == t.unit && it.value == t.targetValue &&
                    (plan.status != "APPROVED" || it.actual == t.actualValue) }
            }) return false
        }
        if (plan.status != "APPROVED") return true
        val days = db.weeklyPlanEntryDao().getForPlan(plan.id)
        if (days.size != week.days.size) return false
        val byKey = week.days.associateBy { it.day.habitId.toString() to it.day.date.toString() }
        return days.all { local ->
            val habit = dao.identity("habits", local.habitId)?.remote ?: return false
            val day = byKey[habit to local.date] ?: return false
            day.type == local.habitType && day.day.completed == local.completed &&
                day.day.minutes == local.minutesSpent && day.day.count == local.count
        }
    }

    suspend fun apply(change: Change, week: Week) {
        val remote = change.id.toString()
        val previous = dao.remoteRecord(remote)
        if (change.deleted || previous != null && previous.kind != WEEK ||
            change.version != (previous?.version ?: 0L) + 1 ||
            week.end != week.start.plusDays(6) || week.status !in setOf("APPROVED","DRAFT"))
            stop(Failure.CONFLICT)
        val base = JSONObject().put("status", week.status)
        val id: Int
        if (previous?.request != null) {
            id = previous.localId
            val request = JSONObject(previous.request)
            val action = request.getString("action")
            if (change.operationId.toString() != request.getString("operationId") ||
                (action == "approve") != (week.status == "APPROVED")) stop(Failure.CONFLICT)
            val plan = db.weeklyPlanDao().getById(id) ?: stop(Failure.CONFLICT)
            if (dao.dirty(WEEK, id)?.position == previous.position && action != "reopen") {
                val same = matches(plan, week)
                if (action == "save" && plan.status == "APPROVED") {
                    base.put("saved", previous.position).put("matches", same)
                } else {
                    if (!same || (action == "approve" && (plan.loadRating != week.rating ||
                        plan.selfAssessment != week.assessment || plan.note != week.note))) stop(Failure.REPORT)
                    dao.confirmRecord(WEEK, id, requireNotNull(previous.position))
                }
            }
        } else {
            if (previous != null && dao.dirty(WEEK, previous.localId) != null ||
                dao.nextDay(Long.MAX_VALUE) != null) stop(Failure.CONFLICT)
            id = install(previous?.localId, change.id, week)
        }
        dao.saveRecord(SyncRecord(WEEK, id, remote, change.version, base.toString()))
    }

    private suspend fun install(local: Int?, remote: UUID, week: Week): Int {
        val start = dao.boundary()
        val existing = db.weeklyPlanDao().getByWeekStart(week.start.toString())
        if (existing?.id != local || week.categories.any { it.plan != remote }) stop(Failure.CONFLICT)
        val plan = WeeklyPlanEntity(local ?: 0, week.start.toString(), week.end.toString(),
            week.created, week.status, week.note, week.rating, week.assessment)
        val id = if (local == null) db.weeklyPlanDao().insert(plan).toInt().also {
            dao.assign(listOf(SyncIdentity(WEEK, it, remote.toString())))
        } else {
            if (existing?.status == "APPROVED" && week.status != "DRAFT") stop(Failure.REPORT)
            db.weeklyPlanDao().update(plan)
            dao.unlinkWeekChildren(local)
            dao.dropSnapshots(local)
            dao.dropGroups(local)
            local
        }
        val links = mutableListOf<SyncIdentity>()
        val groups = week.categories.associate { c ->
            val group = db.categoryPlanDao().insert(CategoryPlanEntity(0, id, c.key, c.name)).toInt()
            links.add(SyncIdentity("category_plans", group, c.id.toString()))
            c.id to group
        }
        for (m in week.members) {
            val habit = dao.parent(m.habit.toString()) ?: stop(Failure.CONFLICT)
            val member = dao.addMember(CategoryPlanHabitEntity(0, groups.getValue(m.category),
                habit.localId, m.name, m.type))
            links.add(SyncIdentity("category_plan_habits", member.toInt(), m.id.toString()))
        }
        for (t in week.targets) {
            val target = db.categoryPlanTargetDao().insert(CategoryPlanTargetEntity(0, groups.getValue(t.category),
                t.type, t.value, t.unit, t.actual.takeIf { week.status == "APPROVED" }))
            links.add(SyncIdentity("category_plan_targets", target.toInt(), t.id.toString()))
        }
        for (s in week.days) {
            val d = s.day
            if (s.plan != remote || d.date !in week.start..week.end ||
                week.members.none { it.habit == d.habitId && it.type == s.type }) stop(Failure.FORMAT)
            val habit = dao.parent(d.habitId.toString()) ?: stop(Failure.CONFLICT)
            val entry = dao.addSnapshot(WeeklyPlanEntryEntity(0, id, habit.localId, d.date.toString(),
                s.type, d.completed, d.minutes, d.count))
            // The server can reuse a daily entry ID for the corresponding weekly snapshot.
            val key = UUID.nameUUIDFromBytes("week:$remote:${s.id}".toByteArray())
            links.add(SyncIdentity("weekly_plan_entries", entry.toInt(), key.toString()))
        }
        dao.assign(links)
        dao.confirmRecord(WEEK, id, Long.MAX_VALUE)
        dao.clearIncomingChildren(start)
        return id
    }
}
