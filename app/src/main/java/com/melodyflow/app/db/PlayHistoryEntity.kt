package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "play_history", indices = [Index("timestamp")])
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String,
    val songTitle: String,
    val artist: String,
    val source: String,
    val timestamp: Long,
    val energy: Float,
    val excitement: Float
)
