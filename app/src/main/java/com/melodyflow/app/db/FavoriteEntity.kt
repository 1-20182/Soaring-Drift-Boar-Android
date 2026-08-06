package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// ponytail: addedAt 索引用于 ORDER BY addedAt DESC；source 索引用于按源过滤
@Entity(
    tableName = "favorites",
    indices = [Index(value = ["addedAt"]), Index(value = ["source"])]
)
data class FavoriteEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val pic: String,
    val url: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val vid: String? = null, // ponytail: 汽水音乐 video_id
    val source: String = "netease", // ponytail: 歌曲来源
    val mid: String? = null // ponytail: QQ音乐 songmid
)
