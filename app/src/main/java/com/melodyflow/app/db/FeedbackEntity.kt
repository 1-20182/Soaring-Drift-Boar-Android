package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 负反馈记录实体（不感兴趣闭环）
 *
 * type 取值见 [FeedbackType]；weight 用于 BehaviorReRanker 按时间衰减打分。
 */
@Entity(
    tableName = "feedbacks",
    indices = [Index("songId"), Index("artist"), Index("createdAt")]
)
data class FeedbackEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val songId: String,
    val artist: String,
    val genre: String?,
    val type: String,          // FeedbackType.name
    val weight: Float = 1.0f,
    val createdAt: Long = System.currentTimeMillis()
)

enum class FeedbackType {
    DISLIKE_SONG,      // 不喜欢这首歌
    DISLIKE_ARTIST,    // 不喜欢这个歌手
    DISLIKE_GENRE      // 少推这个风格
}
