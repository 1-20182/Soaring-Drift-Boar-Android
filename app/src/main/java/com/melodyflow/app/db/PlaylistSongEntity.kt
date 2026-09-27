package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "playlist_songs",
    foreignKeys = [ForeignKey(
        entity = PlaylistEntity::class,
        parentColumns = ["id"],
        childColumns = ["playlistId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["playlistId"])]
)
data class PlaylistSongEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val playlistId: Long,
    val orderIndex: Int,
    val songId: String,
    val songName: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String = "",
    val source: String = "netease",
    val mid: String? = null,
    val addedAt: Long = System.currentTimeMillis()
)