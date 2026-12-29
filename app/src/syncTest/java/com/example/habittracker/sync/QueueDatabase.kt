package com.example.habittracker.sync

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.habittracker.data.database.entity.*

@Entity(tableName = "sync_history")
data class History(@PrimaryKey val history: String, val device: String, val cursor: String?)

@Entity(tableName = "sync_links", primaryKeys = ["history","kind","localId"],
    indices = [Index(value = ["history","kind","remote"], unique = true)])
data class Link(val history: String, val kind: String, val localId: Int, val remote: String,
    val version: Long, val deleted: Boolean)

@Entity(tableName = "sync_queue", indices = [Index(value = ["operation"], unique = true)])
data class Pending(@PrimaryKey(autoGenerate = true) val position: Long = 0,
    val history: String, val device: String, val kind: String, val remote: String,
    val operation: String, val baseVersion: Long, val path: String, val body: String)

@Entity(tableName = "sync_conflicts")
data class Conflict(@PrimaryKey val operation: String, val history: String,
    val localBody: String, val serverBody: String, val serverVersion: Long)

@Dao
interface QueueDao {
    @Upsert suspend fun saveDay(row: HabitEntryEntity)
    @Upsert suspend fun saveReminder(row: HabitReminderEntity)
    @Upsert suspend fun savePause(row: HabitPauseEntity)
    @Upsert suspend fun saveWeek(row: WeeklyPlanEntity)
    @Insert suspend fun category(row: CategoryPlanEntity): Long
    @Insert suspend fun member(row: CategoryPlanHabitEntity)
    @Insert suspend fun target(row: CategoryPlanTargetEntity)
    @Insert suspend fun snapshot(row: WeeklyPlanEntryEntity)
    @Upsert suspend fun saveMetrics(row: TestMetrics)
    @Query("SELECT * FROM test_metrics WHERE id=1") suspend fun metrics(): TestMetrics?
    @Query("DELETE FROM category_plans WHERE weeklyPlanId=:id") suspend fun clearGroups(id: Int)
    @Query("DELETE FROM weekly_plan_entries WHERE weeklyPlanId=:id") suspend fun clearDays(id: Int)
    @Query("DELETE FROM habit_pauses WHERE id=:id") suspend fun dropPeriod(id: Int)
    @Query("DELETE FROM habit_entries WHERE id=:id") suspend fun dropDay(id: Int)
    @Query("SELECT * FROM habit_entries WHERE id=1") suspend fun liveDay(): HabitEntryEntity?
    @Query("SELECT * FROM weekly_plan_entries WHERE weeklyPlanId=1") suspend fun snapshots(): List<WeeklyPlanEntryEntity>
    @Query("SELECT * FROM habit_reminders WHERE id=1") suspend fun alarm(): HabitReminderEntity?
    @Query("SELECT * FROM habit_pauses WHERE habitId=:id") suspend fun periods(id: Int): List<HabitPauseEntity>
    @Query("SELECT * FROM weekly_plans WHERE id=1") suspend fun plan(): WeeklyPlanEntity?
    @Query("SELECT * FROM category_plan_targets WHERE categoryPlanId IN (SELECT id FROM category_plans WHERE weeklyPlanId=1)")
    suspend fun goals(): List<CategoryPlanTargetEntity>
    @Insert suspend fun insertHabit(habit: HabitEntity): Long
    @Update suspend fun editHabit(habit: HabitEntity): Int
    @Query("SELECT * FROM habits WHERE id=:id") suspend fun habit(id: Int): HabitEntity?
    @Insert suspend fun start(row: History)
    @Query("SELECT * FROM sync_history WHERE history=:id") suspend fun history(id: String): History?
    @Update suspend fun advance(row: History): Int
    @Insert suspend fun link(row: Link)
    @Update suspend fun updateLink(row: Link): Int
    @Query("SELECT * FROM sync_links WHERE history=:h AND kind=:kind AND remote=:id")
    suspend fun find(h: String, kind: String, id: String): Link?
    @Insert suspend fun enqueue(row: Pending)
    @Query("SELECT * FROM sync_queue WHERE history=:h ORDER BY position")
    suspend fun queue(h: String): List<Pending>
    @Delete suspend fun remove(row: Pending): Int
    @Insert suspend fun conflict(row: Conflict)
    @Query("SELECT * FROM sync_conflicts WHERE operation=:id") suspend fun blocked(id: String): Conflict?
}

// Only compiled into syncTest. This isolated schema has its own migration chain from Room 12.
@Database(entities = [HabitEntity::class, HabitEntryEntity::class, HabitReminderEntity::class,
    HabitPauseEntity::class, WeeklyPlanEntity::class, CategoryPlanEntity::class,
    CategoryPlanTargetEntity::class, CategoryPlanHabitEntity::class, WeeklyPlanEntryEntity::class,
    History::class, Link::class, Pending::class, Conflict::class, TestMetrics::class], version = 14, exportSchema = true)
abstract class QueueDatabase : RoomDatabase() {
    abstract fun operations(): QueueDao
}

val queueMigration = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE sync_history (history TEXT NOT NULL PRIMARY KEY, device TEXT NOT NULL, cursor TEXT)")
        db.execSQL("CREATE TABLE sync_links (history TEXT NOT NULL, kind TEXT NOT NULL, localId INTEGER NOT NULL, remote TEXT NOT NULL, version INTEGER NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(history,kind,localId))")
        db.execSQL("CREATE UNIQUE INDEX index_sync_links_history_kind_remote ON sync_links(history,kind,remote)")
        db.execSQL("CREATE TABLE sync_queue (position INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, history TEXT NOT NULL, device TEXT NOT NULL, kind TEXT NOT NULL, remote TEXT NOT NULL, operation TEXT NOT NULL, baseVersion INTEGER NOT NULL, path TEXT NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX index_sync_queue_operation ON sync_queue(operation)")
        db.execSQL("CREATE TABLE sync_conflicts (operation TEXT NOT NULL PRIMARY KEY, history TEXT NOT NULL, localBody TEXT NOT NULL, serverBody TEXT NOT NULL, serverVersion INTEGER NOT NULL)")
    }
}

@Entity(tableName = "test_metrics")
data class TestMetrics(@PrimaryKey val id: Int = 1, val partial: Int = 50, val good: Int = 80,
    val complete: Int = 100, val progress: Int? = null, val load: Int? = null)

val metricsMigration = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE test_metrics (id INTEGER NOT NULL PRIMARY KEY, partial INTEGER NOT NULL, good INTEGER NOT NULL, complete INTEGER NOT NULL, progress INTEGER, load INTEGER)")
    }
}
