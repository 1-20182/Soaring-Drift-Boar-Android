package com.melodyflow.app.piano.core

/**
 * 一条 MIDI 音符事件。这是整个 AI 钢琴谱系统的核心数据单元——
 * 上游 AI 转录层输出它，下游 MIDI 导出 / MusicXML / 瀑布流 / 键盘高亮全部消费它。
 *
 * 时间轴约定：全系统统一使用**歌曲播放时间为基准**的毫秒绝对时间
 * — startTimeMs / endTimeMs 均为相对歌曲第 0 秒的偏移，与播放位置对齐。
 *
 * ponytail(ceiling): velocity 为 0-127 的音量；占位/离线路径可能无法从音频精确推 velocity，
 * 此时取固定值（默认 80）。真实 TFLite 后端会估算音符强度。
 */
data class MidiNote(
    val pitch: Int,          // MIDI 音高号。88 键钢琴范围 21(A0)..108(C8)，键盘外音符仍保留。
    val velocity: Int,       // 力度 0-127
    val startTimeMs: Long,   // 起音，歌曲绝对毫秒
    val endTimeMs: Long      // 落音，歌曲绝对毫秒（>= startTimeMs）
) : Comparable<MidiNote> {

    /** 保持与声学一致的先决：end 不得早于 start */
    init {
        require(endTimeMs >= startTimeMs) { "endTime($endTimeMs) < startTime($startTimeMs)" }
    }

    val durationMs: Long get() = endTimeMs - startTimeMs

    override fun compareTo(other: MidiNote): Int {
        val byStart = startTimeMs.compareTo(other.startTimeMs)
        if (byStart != 0) return byStart
        return pitch.compareTo(other.pitch)
    }

    /** 判断是否与 [other] 在时间上（含尾首相接）重叠或首尾紧邻。 */
    fun overlapsTime(other: MidiNote): Boolean =
        startTimeMs <= other.endTimeMs && other.startTimeMs <= endTimeMs

    companion object {
        /** 未检出力度时的中性值 */
        const val DEFAULT_VELOCITY = 80
    }
}