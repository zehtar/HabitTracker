package com.example.habittracker

import com.example.habittracker.data.database.captureSql
import com.example.habittracker.data.database.metadataSql
import com.example.habittracker.sync.tables
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SyncMigrationTest {
    @Test fun preservesAllDiarySchemasAndTracksEveryTable() {
        fun schema(version: Int): Map<String, String> {
            val file = File("schemas/com.example.habittracker.data.database.HabitDatabase/$version.json")
            val rows = JSONObject(file.readText()).getJSONObject("database").getJSONArray("entities")
            return (0 until rows.length()).associate {
                val row = rows.getJSONObject(it)
                row.getString("tableName") to row.toString()
            }
        }
        val old = schema(12)
        val current = schema(13)
        assertEquals(old.keys, tables.values.toSet())
        old.forEach { (name, definition) -> assertEquals(definition, current[name]) }
        assertEquals(setOf("sync_dirty", "sync_origin", "sync_identity"), current.keys - old.keys)
        assertEquals(27, captureSql.distinct().size)
        File("build/bootstrap-check/migration.sql").apply {
            parentFile.mkdirs()
            writeText((metadataSql + captureSql).joinToString(";\n", postfix = ";"))
        }
    }
}
