package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 音频声学特征实体（TarsosDSP 提取，仅对已缓存到本地的歌曲计算）
 *
 * - mfccJson：13 维 MFCC 均值向量，Gson 序列化为 JSON 字符串
 * - bpm：节拍速度
 * - energy：均方根能量（RMS）
 * - musicalKey：调性估计（0-11，C-B）
 */
@Entity(tableName = "audio_features")
data class AudioFeatureEntity(
    @PrimaryKey
    val songId: String,
    val mfccJson: String,
    val bpm: Float,
    val energy: Float,
    val musicalKey: Int,
    val extractedAt: Long = System.currentTimeMillis()
)
