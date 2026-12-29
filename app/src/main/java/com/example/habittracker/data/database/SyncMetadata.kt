package com.example.habittracker.data.database

import androidx.room.*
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
