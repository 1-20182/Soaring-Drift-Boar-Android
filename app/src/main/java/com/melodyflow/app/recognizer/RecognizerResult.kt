package com.melodyflow.app.recognizer

import com.melodyflow.app.model.Song

/**
 * 歌曲识别结果。
 *
 * ACRCloud 对一段 10s 样本通常只命中 1 首主歌；为便于用户应对识别不精准的情况，
 * 识别后还会按「歌名+歌手」跨源扩充出可播放的多个版本候选（[playable] 直接携带对应
 * [Song]，点击即可精确播放该版本，无需再次搜索）。
 *
 * @property isMatch 当置信度 > 0.3 时判定为匹配成功
 * @property playable 该候选若为跨源版本，携带可直接播放的 [Song]；ACRCloud 命中项为空
 * @property source 跨源版本的来源展示名（如「网易云音乐」）；ACRCloud 命中项为空
 */
data class RecognizerResult(
    val songId: String = "",
    val title: String = "",
    val artist: String = "",
    /** 置信度 0.0 ~ 1.0（跨源版本为 0） */
    val confidence: Float = 0f,
    /** 匹配到的哈希数量 */
    val score: Int = 0,
    /** 匹配到的哈希数量（同 score，保留语义） */
    val matchCount: Int = 0,
    val playable: Song? = null,
    val source: String = ""
) {
    val isMatch: Boolean get() = confidence > 0.3f

    companion object {
        val NO_MATCH = RecognizerResult(
            title = "未识别",
            artist = "未找到匹配的歌曲",
            confidence = 0f
        )
    }
}