
package com.example.habittracker.data.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "habit_pauses",
    indices = [
        Index(value = ["habitId", "startDate"])
    ]
)
data class HabitPauseEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,

    val habitId: Int,

    // Первый день паузы, включительно.
    val startDate: String,

    // Ordinary pauses include endDate. For archives it is the first day back.
    val endDate: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0")
    val isArchive: Boolean = false,
    // Preserve the record set before archiving, even when restored the same day.
    @androidx.room.ColumnInfo(defaultValue = "0")
    val completedAtStart: Boolean = false
)
