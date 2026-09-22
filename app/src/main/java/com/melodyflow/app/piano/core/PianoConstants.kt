package com.melodyflow.app.piano.core

/**
 * 钢琴相关常量与工具。
 *
 * MIDI 音高号与钢琴键映射：
 * - 88 键钢琴范围 = A0(21) 到 C8(108)，共 88 键。
 * - 黑键/白键按半音模 12 判定：黑键集合 {1,3,6,8,10}。
 * - 中央 C = 60。
 */
object PianoConstants {

    /** 88 键钢琴最低音 A0 */
    const val LOWEST_KEY = 21

    /** 88 键钢琴最高音 C8 */
    const val HIGHEST_KEY = 108

    /** 88 键数量 */
    const val KEY_COUNT = 88

    /** 白键集合（0..11 半音内） */
    private val WHITE_SEMITONES = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    /** 黑键集合（0..11 半音内） */
    private val BLACK_SEMITONES = intArrayOf(1, 3, 6, 8, 10)

    /** 音名（Do-Re-Mi 直觉顺序，索引 = 半音 % 12），加 # 用于黑键 */
    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    /** MIDI 音高 → 是否为黑键 */
    fun isBlackKey(pitch: Int): Boolean {
        val pc = ((pitch % 12) + 12) % 12
        return BLACK_SEMITONES.contains(pc)
    }

    /** MIDI 音高 → 是否为白键 */
    fun isWhiteKey(pitch: Int): Boolean {
        val pc = ((pitch % 12) + 12) % 12
        return WHITE_SEMITONES.contains(pc)
    }

    /** MIDI 音高 → 可读音名（如 60 → "C4"） */
    fun noteName(pitch: Int): String {
        val pc = ((pitch % 12) + 12) % 12
        val octave = pitch / 12 - 1
        return NOTE_NAMES[pc] + octave
    }

    /** 88 键上是否为合法钢琴音高 */
    fun inPianoRange(pitch: Int): Boolean = pitch in LOWEST_KEY..HIGHEST_KEY

    /**
     * 88 键内的键索引（0 = 最低白键 A0 对应键位…）。
     * 采用「按实际键从左到右计数」：索引 = pitch - LOWEST_KEY。
     * 保证 [LOWEST_KEY] 返回 0、[HIGHEST_KEY] 返回 87，供键盘绘制线性布局。
     */
    fun keyIndex(pitch: Int): Int = (pitch - LOWEST_KEY).coerceIn(0, KEY_COUNT - 1)
}