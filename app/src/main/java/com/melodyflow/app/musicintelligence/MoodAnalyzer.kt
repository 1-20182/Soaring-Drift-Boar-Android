package com.melodyflow.app.musicintelligence

/**
 * 情绪分析器 —— 由 (BPM, Energy, Bass 占比, 高频) 启发式推断，规则化可扩展。
 *
 * 用「离散规则打分」而非硬编码 if-else，便于未来追加维度（如 AI 特征、和声、音量起伏率）：
 * 只需新增一个 [MoodRule] 加入 [rules]。默认规则集基于通用音乐直觉：
 *  - ENERGETIC：快节奏 + 高能量；
 *  - EPIC：快节奏 + 极强低频力量感（低音主导）；
 *  - HAPPY：中快节奏 + 亮（高频不弱）+ 中高能量；
 *  - RELAXING：慢节奏 + 低能量；
 *  - CALM：中慢节奏 + 中等能量；
 *  - SAD：低能量 + 高频弱（暗淡）+ 中慢节奏。
 *
 * 数据不足（BPM 未知且能量接近 0）返回 null，UI 走中性态。
 */
class MoodAnalyzer {

    /**
     * 一次情绪评估的输入快照。
     * 普通类而非 data class：热路径复用同一实例、由 [set] 覆写字段，
     * 消除每 tick 的堆分配（分析器单线程内安全复用——score() 同步、瞬时读取字段）。
     */
    class Sample {
        var bpm: Float? = null      // 60..190 或 null
        var energy = 0f             // 0..1
        var bass = 0f               // 0..1
        var treble = 0f             // 0..1

        fun set(bpm: Float?, energy: Float, bass: Float, treble: Float) {
            this.bpm = bpm
            this.energy = energy
            this.bass = bass
            this.treble = treble
        }
    }

    /** 复用快照（热路径零分配） */
    private val s = Sample()

    /** 情绪规则：输入打分 0..1，>选中阈值的最高分者胜出 */
    fun interface MoodRule {
        fun score(s: Sample): Float
    }

    private val rules: List<Pair<MusicMood, MoodRule>> = listOf(
        MusicMood.ENERGETIC to MoodRule { s -> s.bpm?.let { b -> b / 190f } ?: 0f * s.energy },
        MusicMood.EPIC to MoodRule { s -> (s.bpm ?: 0f) / 190f * s.energy * (0.5f + s.bass) },
        MusicMood.HAPPY to MoodRule { s -> (s.bpm ?: 130f) / 190f * (0.4f + s.energy) * (0.5f + s.treble) },
        MusicMood.RELAXING to MoodRule { s -> (1f - (s.bpm ?: 60f) / 190f).coerceIn(0f, 1f) * (1f - s.energy) },
        MusicMood.CALM to MoodRule { s -> (0.6f - kotlin.math.abs((s.bpm ?: 90f) - 90f) / 190f).coerceIn(0f, 1f) * (0.3f + s.energy) },
        MusicMood.SAD to MoodRule { s -> (1f - s.energy) * (1f - s.treble) * (s.bpm?.let { b -> (1f - b / 190f) } ?: 0.5f) },
    )

    /** 规则胜出门限（过低的分数视为"判断不了"，返回 null） */
    private val selectThreshold = 0.22f

    /** 当前选中的情绪；无足够数据时为 null */
    var mood: MusicMood? = null
        private set

    /** 推断情绪。返回胜出标（null=数据不足）。传入并持有结果到 [musicMood]。 */
    fun analyze(energy: Float, bass: Float, treble: Float, bpm: Float?): MusicMood? {
        s.set(bpm = bpm, energy = energy.coerceIn(0f, 1f),
            bass = bass.coerceIn(0f, 1f), treble = treble.coerceIn(0f, 1f))
        // 能量过低 + 无 BPM：判定不了 → 中性
        if (s.energy < 0.03f && s.bpm == null) {
            return null.also { mood = null }
        }
        var best: MusicMood? = null
        var bestScore = 0f
        for ((label, rule) in rules) {
            val sc = (rule.score(s) * 100f).round1()
            if (sc > bestScore) { bestScore = sc; best = label }
        }
        mood = if (best != null && bestScore >= selectThreshold) best else null
        return mood
    }

    fun reset() { mood = null }

    private fun Float.round1(): Float = (this * 10f).toInt() / 10f
}