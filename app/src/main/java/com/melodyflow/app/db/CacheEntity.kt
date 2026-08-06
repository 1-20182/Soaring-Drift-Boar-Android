package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// ponytail: infoCompleted 索引用于 WHERE infoCompleted=0；
// cachedAt 索引用于 ORDER BY cachedAt ASC（清理旧缓存）
@Entity(
    tableName = "cache",
    indices = [Index(value = ["infoCompleted"]), Index(value = ["cachedAt"])]
)
data class CacheEntity(
    @PrimaryKey
    val songId: String,
    val songName: String,
    val artist: String,
    val album: String = "",
    val pic: String = "",
    val lrc: String = "",
    val filePath: String,
    val fileSize: Long,
    val cachedAt: Long = System.currentTimeMillis(),
    val infoCompleted: Boolean = false  // 标记是否已完成信息补全
)