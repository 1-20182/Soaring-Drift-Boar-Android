package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// ponytail: 加索引——listening_logs 随使用时长线性增长，
// 听歌统计/星座/Widget 每次都 WHERE listenedAt>=? GROUP BY songId/artist，
// 无索引会全表扫描。eventId 用于事件关联查询也加索引。
@Entity(
    tableName = "listening_logs",
    indices = [
        Index(value = ["listenedAt"]),
        Index(value = ["songId"]),
        Index(value = ["artist"]),
        Index(value = ["eventId"])
    ]
)
data class ListeningLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String,
    val songName: String,
    val artist: String,
    val listenedAt: Long,
    val duration: Long,
    val eventId: Long? = null
)