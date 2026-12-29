package com.example.habittracker.sync

import android.content.Context
import androidx.room.withTransaction
import com.example.habittracker.data.backup.BackupManager
import com.example.habittracker.data.database.*
import com.example.habittracker.data.repository.WeeklyPlanEvaluationPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

internal data class LocalSnapshot(val body: String, val source: String, val boundary: Long)

internal suspend fun localSnapshot(context: Context, db: HabitDatabase, operation: UUID = UUID.randomUUID(),
    readThresholds: () -> com.example.habittracker.data.repository.WeeklyPlanThresholds = {
        WeeklyPlanEvaluationPreferences.get(context)
    }): LocalSnapshot =
    db.withTransaction {
        val dao = db.syncMetadata()
        val source = dao.origin()?.source ?: UUID.randomUUID().toString()
        val thresholds = readThresholds()
        val diary = BackupManager.snapshot(db)
        val links = JSONObject()
        val existing = dao.links().associateBy { "$source:${it.kind}:${it.localId}" }
        existing.forEach { (key, value) -> links.put(key, value.remote) }
        val body = buildSnapshot(UUID.fromString(source), operation, links, diary, thresholds)
        val fresh = links.keys().asSequence().filterNot { it in existing }.map { key ->
            val (_, table, id) = key.split(':')
            SyncIdentity(table, id.toInt(), links.getString(key))
        }.toList()
        if (fresh.isNotEmpty()) dao.assign(fresh)
        check(readThresholds() == thresholds)
        dao.save(SyncOrigin(source = source, partial = thresholds.partial,
            good = thresholds.good, complete = thresholds.complete))
        LocalSnapshot(body, source, dao.boundary())
    }

internal suspend fun inspectLocalDiary(context: Context): String = withContext(Dispatchers.IO) {
    val snapshot = localSnapshot(context, DatabaseProvider.getDatabase(context))
    val size = snapshot.body.toByteArray(Charsets.UTF_8).size
    val limit = if (size > 16 * 1024 * 1024) "Превышен лимит 16 МиБ." else "Размер в пределах лимита 16 МиБ."
    "Снимок — $size байт. $limit\n\nПроверены локальные связи и пороги. Данные не отправлялись."
}
