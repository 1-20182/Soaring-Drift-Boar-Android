package com.melodyflow.app.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "local_songs", indices = [Index(value = ["filePath"], unique = true)])
data class LocalSongEntity(
    @PrimaryKey(autoGenerate = true)
    val dbId: Long = 0,
    val filePath: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long = 0,
    val fileSize: Long = 0,
    val lastModified: Long = 0,
    val dateAdded: Long = System.currentTimeMillis(),
    /** FEAT-B：端侧 BPM 检测结果（次/分钟），0 = 未分析。分析管线见 util/BpmAnalyzer */
    val bpm: Int = 0,
    /** FEAT-E：Camelot 调性记号（如 "8A"），null = 未分析。预留列，KeyDetector 后续接入 */
    val musicKey: String? = null
)
