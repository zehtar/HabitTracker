package com.example.habittracker.data.database

import androidx.room.*
import com.example.habittracker.data.database.entity.HabitEntity
import com.example.habittracker.data.database.entity.HabitEntryEntity
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.habittracker.sync.tables

@Entity(tableName = "sync_origin")
data class SyncOrigin(@PrimaryKey val id: Int = 1, val source: String, val partial: Int,
    val good: Int, val complete: Int)

@Entity(tableName = "sync_identity", primaryKeys = ["kind", "localId"],
    indices = [Index(value = ["remote"], unique = true)])
data class SyncIdentity(val kind: String, val localId: Int, val remote: String)

// Dirty keys are coalesced, never used as finalized network operations.
@Entity(tableName = "sync_dirty", indices = [Index(value = ["kind", "localId"], unique = true)])
data class DirtyKey(@PrimaryKey(autoGenerate = true) val position: Long = 0,
    val kind: String, val localId: Int, val removed: Boolean)

@Dao
interface SyncMetadataDao {
    @Query("UPDATE sync_records SET baseline=:data WHERE kind='weeklyPlanThresholds' AND version=:version")
    suspend fun finishSettings(version: Long, data: String)
    @Insert suspend fun enqueuePeriod(command: PeriodCommand)
    @Query("SELECT * FROM sync_transitions WHERE position<=:limit ORDER BY position LIMIT 1")
    suspend fun nextPeriod(limit: Long): PeriodCommand?
    @Query("SELECT EXISTS(SELECT 1 FROM sync_transitions WHERE habit=:id)") suspend fun transitioning(id: Int): Boolean
    @Query("DELETE FROM sync_transitions WHERE position<=:limit") suspend fun closePeriods(limit: Long)
    @Query("SELECT * FROM sync_dirty WHERE kind='weekly_plans' AND position<=:limit ORDER BY position LIMIT 1")
    suspend fun nextWeek(limit: Long): DirtyKey?
    @Query("UPDATE weekly_plans SET status=status WHERE id=:id") suspend fun touchWeek(id: Int)
    @Query("DELETE FROM sync_dirty WHERE position<=:limit AND kind IN ('category_plans','category_plan_habits','category_plan_targets','weekly_plan_entries')")
    suspend fun clearChildren(limit: Long)
    @Query("DELETE FROM sync_dirty WHERE position>:start AND kind IN ('category_plans','category_plan_habits','category_plan_targets','weekly_plan_entries')")
    suspend fun clearIncomingChildren(start: Long)
    @Query("UPDATE sync_records SET refreshAlarm=1 WHERE kind='habit_reminders' AND localId IN (SELECT id FROM habit_reminders WHERE habitId=:habit)")
    suspend fun refreshHabitAlarms(habit: Int)
    @Query("DELETE FROM weekly_plan_entries WHERE weeklyPlanId=:id") suspend fun dropSnapshots(id: Int)
    @Query("DELETE FROM category_plans WHERE weeklyPlanId=:id") suspend fun dropGroups(id: Int)
    @Insert suspend fun addMember(row: com.example.habittracker.data.database.entity.CategoryPlanHabitEntity): Long
    @Insert suspend fun addSnapshot(row: com.example.habittracker.data.database.entity.WeeklyPlanEntryEntity): Long
    @Upsert suspend fun upsertPeriod(row: com.example.habittracker.data.database.entity.HabitPauseEntity)
    @Query("DELETE FROM sync_identity WHERE kind=:kind AND localId=:id") suspend fun unlink(kind: String, id: Int)
    @Query("DELETE FROM sync_identity WHERE (kind='category_plans' AND localId IN (SELECT id FROM category_plans WHERE weeklyPlanId=:id)) OR (kind='category_plan_habits' AND localId IN (SELECT id FROM category_plan_habits WHERE categoryPlanId IN (SELECT id FROM category_plans WHERE weeklyPlanId=:id))) OR (kind='category_plan_targets' AND localId IN (SELECT id FROM category_plan_targets WHERE categoryPlanId IN (SELECT id FROM category_plans WHERE weeklyPlanId=:id))) OR (kind='weekly_plan_entries' AND localId IN (SELECT id FROM weekly_plan_entries WHERE weeklyPlanId=:id))")
    suspend fun unlinkWeekChildren(id: Int)
    @Query("SELECT * FROM sync_records WHERE kind=:kind AND localId=:id") suspend fun record(kind: String, id: Int): SyncRecord?
    @Query("SELECT * FROM sync_records WHERE remote=:remote") suspend fun remoteRecord(remote: String): SyncRecord?
    @Query("SELECT * FROM sync_records WHERE request IS NOT NULL LIMIT 1") suspend fun pendingRecord(): SyncRecord?
    @Query("SELECT * FROM sync_records WHERE refreshAlarm=1") suspend fun alarms(): List<SyncRecord>
    @Query("UPDATE sync_records SET refreshAlarm=0 WHERE localId=:id AND kind='habit_reminders' AND version=:version")
    suspend fun alarmDone(id: Int, version: Long)
    @Upsert suspend fun saveRecord(row: SyncRecord)
    @Insert suspend fun seedRecords(rows: List<SyncRecord>)
    @Insert suspend fun insertCard(card: HabitEntity): Long
    @Query("DELETE FROM sync_records") suspend fun forgetRecords()
    @Query("SELECT * FROM sync_dirty WHERE kind IN ('habits','habit_reminders') AND position<=:limit ORDER BY CASE kind WHEN 'habits' THEN 0 ELSE 1 END, position LIMIT 1")
    suspend fun nextRecord(limit: Long): DirtyKey?
    @Query("DELETE FROM sync_dirty WHERE kind=:kind AND localId=:id AND position<=:limit")
    suspend fun confirmRecord(kind: String, id: Int, limit: Long)
    @Insert suspend fun insertRemote(entry: HabitEntryEntity): Long
    @Query("SELECT * FROM sync_days WHERE habit=:habit AND date=:date") suspend fun dayAt(habit: String, date: String): SyncedDay?
    @Query("DELETE FROM weekly_plan_entries WHERE habitId=:habitId AND date=:date AND weeklyPlanId IN (SELECT id FROM weekly_plans WHERE status='DRAFT')")
    suspend fun removeDraftEntry(habitId: Int, date: String)
    @Query("SELECT * FROM sync_days WHERE localId=:id") suspend fun day(id: Int): SyncedDay?
    @Query("SELECT * FROM sync_days WHERE remote=:remote") suspend fun remoteDay(remote: String): SyncedDay?
    @Query("SELECT * FROM sync_days WHERE body IS NOT NULL LIMIT 1") suspend fun pendingDay(): SyncedDay?
    @Upsert suspend fun saveDay(row: SyncedDay)
    @Insert suspend fun seedDays(rows: List<SyncedDay>)
    @Query("DELETE FROM sync_days") suspend fun forgetDays()
    @Query("SELECT * FROM sync_dirty WHERE kind='habit_entries' AND position<=:limit ORDER BY position LIMIT 1")
    suspend fun nextDay(limit: Long): DirtyKey?
    @Query("SELECT * FROM sync_dirty WHERE kind=:kind AND localId=:id") suspend fun dirty(kind: String, id: Int): DirtyKey?
    @Query("DELETE FROM sync_dirty WHERE kind='habit_entries' AND localId=:id AND position<=:limit")
    suspend fun confirmDay(id: Int, limit: Long)
    @Query("SELECT * FROM habit_entries WHERE id=:id") suspend fun entry(id: Int): HabitEntryEntity?
    @Query("DELETE FROM habit_entries WHERE id=:id") suspend fun dropEntry(id: Int)
    @Query("SELECT * FROM sync_identity WHERE kind=:kind AND localId=:id") suspend fun identity(kind: String, id: Int): SyncIdentity?
    @Query("SELECT * FROM sync_identity WHERE kind='habits' AND remote=:remote") suspend fun parent(remote: String): SyncIdentity?
    @Query("SELECT * FROM habits WHERE id=:id") suspend fun card(id: Int): HabitEntity?
    @Query("SELECT * FROM sync_checkpoint WHERE id=1") suspend fun checkpoint(): SyncCheckpoint?
    @Upsert suspend fun checkpoint(value: SyncCheckpoint)
    @Query("DELETE FROM sync_checkpoint") suspend fun forgetCheckpoint()
    @Query("DELETE FROM sync_dirty WHERE position<=:boundary") suspend fun closeThrough(boundary: Long)
    @Query("SELECT COUNT(*) FROM sync_dirty") suspend fun outstanding(): Int
    @Query("SELECT * FROM sync_origin WHERE id=1") suspend fun origin(): SyncOrigin?
    @Upsert suspend fun save(origin: SyncOrigin)
    @Query("SELECT * FROM sync_identity") suspend fun links(): List<SyncIdentity>
    @Insert suspend fun assign(rows: List<SyncIdentity>)
    @Query("SELECT COALESCE(MAX(position),0) FROM sync_dirty") suspend fun boundary(): Long
    @Query("DELETE FROM sync_origin") suspend fun forgetOrigin()
    @Query("DELETE FROM sync_identity") suspend fun forgetLinks()
    @Query("DELETE FROM sync_dirty") suspend fun forgetChanges()
}

internal val metadataSql = listOf(
    "CREATE TABLE sync_origin (id INTEGER NOT NULL PRIMARY KEY, source TEXT NOT NULL, partial INTEGER NOT NULL, good INTEGER NOT NULL, complete INTEGER NOT NULL)",
    "CREATE TABLE sync_identity (kind TEXT NOT NULL, localId INTEGER NOT NULL, remote TEXT NOT NULL, PRIMARY KEY(kind, localId))",
    "CREATE UNIQUE INDEX index_sync_identity_remote ON sync_identity(remote)",
    "CREATE TABLE sync_dirty (position INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, kind TEXT NOT NULL, localId INTEGER NOT NULL, removed INTEGER NOT NULL)",
    "CREATE UNIQUE INDEX index_sync_dirty_kind_localId ON sync_dirty(kind,localId)"
)

internal val captureSql = tables.values.flatMap { table ->
    listOf("INSERT", "UPDATE", "DELETE").map { event ->
        val removed = event == "DELETE"
        val row = if (removed) "OLD" else "NEW"
        // Explicit DELETE avoids inherited ON CONFLICT policies from Room upserts.
        """CREATE TRIGGER IF NOT EXISTS track_${table}_$event AFTER $event ON $table
            WHEN EXISTS(SELECT 1 FROM sync_origin WHERE id=1)
            BEGIN
                DELETE FROM sync_dirty WHERE kind='$table' AND localId=$row.id;
                INSERT INTO sync_dirty(kind,localId,removed) VALUES('$table',$row.id,${if (removed) 1 else 0});
            END"""
    }
}

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        metadataSql.forEach { db.execSQL(it) }
        captureSql.forEach { db.execSQL(it) }
    }
}

internal val syncCreation = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        captureSql.forEach { db.execSQL(it) }
    }
}

@Entity(tableName = "sync_checkpoint")
data class SyncCheckpoint(@PrimaryKey val id: Int = 1, val source: String, val device: String,
    val pin: String, val operation: String, val stage: String, val digest: String,
    val cursor: String, val boundary: Long, val checkedAt: Long, val summary: String,
    val receipt: String? = null)

internal const val checkpointSql = """CREATE TABLE sync_checkpoint (id INTEGER NOT NULL PRIMARY KEY, source TEXT NOT NULL,
            device TEXT NOT NULL, pin TEXT NOT NULL, operation TEXT NOT NULL, stage TEXT NOT NULL,
            digest TEXT NOT NULL, cursor TEXT NOT NULL, boundary INTEGER NOT NULL, checkedAt INTEGER NOT NULL,
            summary TEXT NOT NULL, receipt TEXT)"""

val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(checkpointSql)
    }
}

@Entity(tableName = "sync_days", indices = [Index(value = ["habit", "date"], unique = true)])
data class SyncedDay(@PrimaryKey val localId: Int, val remote: String, val habit: String,
    val date: String, val version: Long, val position: Long? = null, val body: String? = null)

internal val daySql = listOf(
    "CREATE TABLE sync_days (localId INTEGER NOT NULL PRIMARY KEY, remote TEXT NOT NULL, habit TEXT NOT NULL, date TEXT NOT NULL, version INTEGER NOT NULL, position INTEGER, body TEXT)",
    "CREATE UNIQUE INDEX index_sync_days_habit_date ON sync_days(habit,date)"
)

val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        daySql.forEach { db.execSQL(it) }
    }
}

@Entity(tableName = "sync_records", primaryKeys = ["kind","localId"],
    indices = [Index(value = ["remote"], unique = true)])
data class SyncRecord(val kind: String, val localId: Int, val remote: String, val version: Long,
    val baseline: String, val position: Long? = null, val request: String? = null,
    val refreshAlarm: Boolean = false)

internal val recordSql = listOf(
    "CREATE TABLE sync_records (kind TEXT NOT NULL, localId INTEGER NOT NULL, remote TEXT NOT NULL, version INTEGER NOT NULL, baseline TEXT NOT NULL, position INTEGER, request TEXT, refreshAlarm INTEGER NOT NULL, PRIMARY KEY(kind,localId))",
    "CREATE UNIQUE INDEX index_sync_records_remote ON sync_records(remote)"
)

val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        recordSql.forEach { db.execSQL(it) }
    }
}

@Entity(tableName = "sync_transitions")
data class PeriodCommand(@PrimaryKey val position: Long, val habit: Int, val local: Int,
    val action: String, val date: String, val end: String?, val finished: Int?, val completed: Boolean)

internal const val transitionSql = """CREATE TABLE sync_transitions (position INTEGER NOT NULL PRIMARY KEY,
    habit INTEGER NOT NULL, local INTEGER NOT NULL, action TEXT NOT NULL, date TEXT NOT NULL,
    end TEXT, finished INTEGER, completed INTEGER NOT NULL)"""

val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(transitionSql)
}

internal suspend fun HabitDatabase.trackPeriod(habit: Int, local: Int, action: String,
    date: String, end: String? = null, finished: Int? = null, completed: Boolean = false) {
    val dao = syncMetadata()
    if (dao.origin() == null) return
    dao.enqueuePeriod(PeriodCommand(dao.boundary(), habit, local, action, date, end, finished, completed))
}
