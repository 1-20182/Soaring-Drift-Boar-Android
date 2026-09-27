package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 播放队列持久化：单行表（id 恒为 0），songsJson 存 Gson 序列化的 List<Song>。
 * 应用重启后 MusicService 据此恢复队列与当前歌曲索引。
 */
@Entity(tableName = "playback_queue")
data class QueueEntity(
    @PrimaryKey val id: Int = 0,
    val songsJson: String,
    val currentIndex: Int,
    val updatedAt: Long = System.currentTimeMillis()
)
