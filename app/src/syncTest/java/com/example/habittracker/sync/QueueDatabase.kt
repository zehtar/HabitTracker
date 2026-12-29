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

// Only compiled into syncTest. The production database and its migrations stay at 12.
@Database(entities = [HabitEntity::class, HabitEntryEntity::class, HabitReminderEntity::class,
    HabitPauseEntity::class, WeeklyPlanEntity::class, CategoryPlanEntity::class,
    CategoryPlanTargetEntity::class, CategoryPlanHabitEntity::class, WeeklyPlanEntryEntity::class,
    History::class, Link::class, Pending::class, Conflict::class], version = 13, exportSchema = true)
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
