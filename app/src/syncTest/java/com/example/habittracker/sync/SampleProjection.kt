package com.example.habittracker.sync

import com.example.habittracker.data.database.entity.*

internal val Payload.kind get() = when (this) {
    is Habit -> "Habit"
    is Day -> "DailyEntry"
    is Reminder -> "Reminder"
    is Week -> "WeeklyPlan"
    is Thresholds -> "Thresholds"
}

// Each database contains a single synthetic week, with one day, reminder and threshold set.
internal class SampleProjection(private val dao: QueueDao, private val sample: Sample) {
    private val history = sample.state.history
    private fun guard(valid: Boolean) { if (!valid) stop(Failure.FOREIGN) }

    private suspend fun habitId(remote: String): Int {
        guard(remote == sample.habit)
        return dao.find(history, "Habit", remote)?.localId ?: stop(Failure.HISTORY)
    }

    private suspend fun period(p: Period, parent: Link) {
        guard(p.habitId.toString() == parent.remote && parent.remote == sample.habit)
        val remote = p.id.toString()
        val old = dao.find(history, "Period", remote)
        if (p.version != (old?.version ?: 0L) + 1) stop(Failure.HISTORY)
        val local = old?.localId ?: ((dao.periods(parent.localId).maxOfOrNull { it.id } ?: 0) + 1)
        val link = Link(history, "Period", local, remote, p.version, p.deleted)
        if (old == null) dao.link(link) else check(dao.updateLink(link) == 1)
        if (p.deleted) dao.dropPeriod(local)
        else dao.savePause(HabitPauseEntity(local, parent.localId, p.start.toString(), p.end?.toString(),
            p.archive, p.completedAtStart))
    }

    suspend fun apply(change: Change, link: Link) {
        val id = link.localId
        if (change.deleted) {
            val day = change.payload
            if (day is Day) {
                guard(link.remote == sample.day && day.habitId.toString() == sample.habit &&
                    day.date.toString() == sample.card.createdDate)
                dao.dropDay(id)
            } else if (link.remote != history) stop(Failure.CONFLICT)
            return
        }
        when (val data = change.payload) {
            is Habit -> {
                data.periods?.forEach { period(it, link) }
                data.finishedPause?.let { period(it, link) }
                data.transition?.let { period(it, link) }
                check(dao.editHabit(HabitEntity(id, data.name, data.icon, data.color, data.type,
                    data.guideline, data.category, data.priority, data.reset?.toString(), data.created.toString())) == 1)
            }
            is Day -> {
                guard(data.date.toString() == sample.card.createdDate)
                dao.saveDay(HabitEntryEntity(id, habitId(data.habitId.toString()), data.date.toString(),
                    data.completed, data.minutes, data.count))
            }
            is Reminder -> dao.saveReminder(HabitReminderEntity(id, habitId(data.habitId.toString()),
                data.hour, data.minute, data.enabled, data.repeat, data.requireCompletion))
            is Thresholds -> {
                guard(data.id == 1 && data.partial < data.good && data.good < data.complete)
                dao.saveMetrics((dao.metrics() ?: TestMetrics()).copy(partial = data.partial,
                    good = data.good, complete = data.complete))
            }
            is Week -> week(data, link)
        }
    }

    private suspend fun week(w: Week, link: Link) {
        val id = link.localId
        guard(w.start.toString() == sample.card.createdDate && w.end == w.start.plusDays(6))
        guard(w.categories.all { it.plan.toString() == link.remote })
        dao.saveWeek(WeeklyPlanEntity(id, w.start.toString(), w.end.toString(), w.created.toString(),
            w.status, w.note, w.rating, w.assessment))
        dao.clearGroups(id)
        dao.clearDays(id)
        val groups = w.categories.associate { c ->
            c.id to dao.category(CategoryPlanEntity(weeklyPlanId = id, categoryKey = c.key,
                categoryName = c.name)).toInt()
        }
        guard(groups.size == w.categories.size)
        w.members.forEach { m ->
            dao.member(CategoryPlanHabitEntity(0, groups.getValue(m.category), habitId(m.habit.toString()),
                m.name, m.type))
        }
        w.targets.forEach { t ->
            dao.target(CategoryPlanTargetEntity(0, groups.getValue(t.category), t.type, t.value, t.unit, t.actual))
        }
        w.days.forEach { snapshot ->
            val day = snapshot.day
            guard(snapshot.plan.toString() == link.remote && day.date in w.start..w.end)
            dao.snapshot(WeeklyPlanEntryEntity(0, id, habitId(day.habitId.toString()), day.date.toString(),
                snapshot.type, day.completed, day.minutes, day.count))
        }
        dao.saveMetrics((dao.metrics() ?: TestMetrics()).copy(progress = w.progress, load = w.load))
    }
}
