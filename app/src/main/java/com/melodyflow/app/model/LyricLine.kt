package com.melodyflow.app.model

/**
 * ponytail: V3 歌词舞台扩展，支持逐字进度。
 *
 * - [words] = null：行级 LRC（向后兼容，现有源都是这种）
 * - [words] 非空：增强型 LRC，每个 LyricWord 有独立时间戳，可逐字填充
 *
 * 升级路径：源 API 提供词级 LRC 时填 words；否则 null 走行级线性填充兜底。
 */
data class LyricLine(
    val time: Long,
    val text: String,
    val words: List<LyricWord>? = null
) {
    data class LyricWord(
        val time: Long,
        val text: String
    )
}
