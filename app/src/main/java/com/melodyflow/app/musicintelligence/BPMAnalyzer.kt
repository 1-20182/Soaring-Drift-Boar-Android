package com.melodyflow.app.musicintelligence

import kotlin.math.roundToInt

/**
 * 实时 BPM 估算器 —— 由节拍命中间隔（中位数）推算，含倍频校正与按曲缓存。
 *
 * 与 [BeatAnalyzer] 协作：每次节拍命中把时间戳喂给 [recordBeat]，本类维护最近若干
 * 拍间间隔，取**中位数**（抗偶发误拍）→ BPM = 60000/median，再做八度校正
 * （>190 折半、<60 倍增，就近拉回 60–190 的稳定区间，避免把快歌读成倍、慢歌读成半）。
 *
 * 流媒体/本地通用；可实时把结果写入 [cache] 供切歌回来秒回（无需重新累计）。
 */
class BPMAnalyzer {

    companion object {
        private const val MAX_INTERVALS = 24      // 保留最近 ~24 个拍间（约数十秒）
        private const val MIN_BPM = 60f
        private const val MAX_BPM = 190f
        /** 曲标识 → 上次估出的 BPM（切歌缓存，命中即回）。 */
        val cache = HashMap<String, Int>()
    }

    private val intervals = FloatArray(MAX_INTERVALS)
    private var count = 0
    private var idx = 0
    private var lastBeatMs = -1L
    private var _bpm: Float? = null

    /** 当前估算 BPM（数据不足仍为 null） */
    val bpm: Float? get() = _bpm

    /** 以缓存值起手（切歌命中缓存时调用，避免重等累计） */
    fun seedBpm(bpm: Float) {
        if (bpm in MIN_BPM..MAX_BPM) _bpm = bpm
    }

    /** 记录一次节拍命中（毫秒）。 */
    fun recordBeat(timeMs: Long) {
        if (lastBeatMs > 0) {
            val delta = timeMs - lastBeatMs
            if (delta >= 200L && delta <= 1200L) {        // 120BPM≥500ms：防御偶发双拍/长休
                if (count < MAX_INTERVALS) count++
                intervals[idx] = delta.toFloat()
                idx = (idx + 1) % MAX_INTERVALS
                _bpm = compute()
            }
        }
        lastBeatMs = timeMs
    }

    private fun compute(): Float {
        val sorted = intervals.copyOf(count).sortedArray()
        val median = if (count % 2 == 1) sorted[count / 2] else (sorted[count / 2 - 1] + sorted[count / 2]) / 2f
        if (median <= 0f) return _bpm ?: 0f
        var b = 60000f / median
        // 八度校正：就近拉回稳定区间。删除全程循环投保险（异常时最多折几次即收敛）
        var guard = 0
        while (b > MAX_BPM && guard++ < 8) b /= 2f
        while (b < MIN_BPM && guard++ < 8) b *= 2f
        return b
    }

    /** 把当前 BPM 按曲写入缓存。 */
    fun cacheFor(trackKey: String?) {
        val b = _bpm ?: return
        if (trackKey != null) cache[trackKey] = b.roundToInt()
    }

    fun reset() {
        count = 0; idx = 0; lastBeatMs = -1L; _bpm = null
    }
}