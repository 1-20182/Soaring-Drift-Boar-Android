package com.melodyflow.app.musicintelligence

/**
 * 音乐智能统一特征模型 —— 全 UI 层唯一的音乐数据入口。
 *
 * 铁律：任何 UI(Compose/View) 禁止直接读取 FFT 原始频谱或 `MusicVisualizerEngine` 的
 * 频带字段，只能消费本模型（经 [MusicIntelligenceEngine.feature] 订阅）。
 * 便于未来更换底层分析器（FFT→AI 特征）时 UI 侧零改动。
 *
 * 字段全部归一化到 0..1（除 [bpm]/[notes]），保证 UI 无需自行量纲换算。
 */
data class MusicFeature(
    /** 整体响度能量 0..1（绝对可闻度，驱动背景呼吸 / 液态玻璃脉冲 / 封面缩放） */
    val energy: Float,
    /** 低频能量占比归一 0..1（≈20–250Hz，适配是否"低音轰、有力量"） */
    val bass: Float,
    /** 中频能量占比归一 0..1（≈250–4000Hz，人声/乐器主频段） */
    val mid: Float,
    /** 高频能量占比归一 0..1（≈4000Hz+，镲片/空气感） */
    val treble: Float,
    /** 节拍强度 0..1（鼓点/重拍所在帧趋近 1，间奏趋近 0，已平滑防抖） */
    val beatStrength: Float,
    /** 是否处于节拍命中的瞬间（on-onset 帧置 true，供 UI 做一次性回弹触发） */
    val isOnset: Boolean,
    /** 实时估算 BPM（60–190 内有效；数据不足为 null）。流媒体/本地通用，带缓存 */
    val bpm: Float?,
    /** 情绪推断（CALM/HAPPY/...), 数据不足为 null。可通过 [MoodAnalyzer] 替换法扩展 */
    val mood: MusicMood?,
    /** 当前可识别的音符事件（PitchAnalyzer 预留层携带；未启用时恒为空） */
    val notes: List<NoteEvent>,
    /** 歌曲 DNA（动态/光谱/律动画像）：一段足够能量累积后非空，供 Music Insight 展示 */
    val dna: SongDNA?,
) {
    companion object {
        /** 空闲哨兵：无播放/无数据时发射，驱动 UI 优雅回落而非抖动 */
        val IDLE = MusicFeature(
            energy = 0f, bass = 0f, mid = 0f, treble = 0f,
            beatStrength = 0f, isOnset = false, bpm = null, mood = null, notes = emptyList(),
            dna = null,
        )
    }
}

/** 情绪标签（可扩展：新增枚举值即可，无需改 UI 分支） */
enum class MusicMood {
    CALM, HAPPY, SAD, ENERGETIC, EPIC, RELAXING
}

/** 一次节拍命中事件（供 Beat 同步 UI 做一次性触发，不背状态） */
data class BeatEvent(
    val strength: Float,   // 0..1
    val timeMs: Long,
)

/** 音符事件（AI 钢琴谱/瀑布流/MIDI 导出预留，PitchAnalyzer 未来产出） */
data class NoteEvent(
    val midi: Int,        // MIDI note number 0..127
    val velocity: Float,  // 0..1
    val startMs: Int,
    val endMs: Int,
)

/**
 * 歌曲 DNA —— 一部歌的"静态画像"，随时间微调但稳定（区别于 [MusicFeature] 的时变字段）。
 * 全部 0..1 归一（除 [tempo]），供 Music Insight 页与未来收藏/分享使用，UI 免量纲换算。
 * 数据积累门槛：能量需低于 [SongDnaMath.MIN_VALID_ENERGY] 或时长不足时不产出，避免噪声画像。
 */
data class SongDNA(
    /** 估算 BPM（60–190；不足为 null） */
    val tempo: Float?,
    /** 平均能量（响度）0..1 */
    val energy: Float,
    /** 动态范围：强/弱奏起伏度，0=平淡(极限压缩)，1=大起大落 */
    val dynamicRange: Float,
    /** 光谱平衡：0=低频厚重(偏暗)，1=高频明亮(偏亮)。由 treble 相对 bass 占比得出 */
    val spectralBalance: Float,
    /** 律动/Rhythm：低频推动感与节拍强度的合成 0..1 */
    val rhythm: Float,
)

/**
 * 歌曲 DNA 的纯算法（增量跟踪，无分配，零依赖可单测）。
 * 命名避让：不用 SongDna（与数据类 SongDNA 仅在字符大小写有差异，会在
 * 大小写不敏感文件系统上产生 .class 文件名碰撞，互相覆盖导致残缺）。故用 SongDnaMath。
 */
object SongDnaMath {

    /** 有效能量门槛：低于此认为"无明显信号"，DNA 视作无效（UI 回落展示占位） */
    const val MIN_VALID_ENERGY = 0.03f

    /** 需至少积累的 tick 数（≈1s@30fps），稳画像用的最短窗口 */
    private const val MIN_SAMPLE = 28

    /**
     * 增量状态（每引擎 tick 复用同一实例，不 new）。
     * 峰值慢衰减/谷值慢攀升构成"近期动态窗口"；光谱平衡/律动用一阶 EMA，均无需历史数组。
     */
    class Tracker {
        var peak = 1e-3f
        var trough = 1f
        var avgEnergy = 0f
        var balance = 0.5f
        var avgRhythm = 0f
        var tempo: Float? = null
        var count = 0
    }

    /**
     * 喂一帧能量等，更新画像；未达有效门槛或时长不足返回 null（调用方回落到占位）。
     */
    fun update(
        t: Tracker, energy: Float, bass: Float, treble: Float,
        beatStrength: Float, tempo: Float?,
    ): SongDNA? {
        t.peak = maxOf(energy, t.peak * 0.9996f)
        t.trough = minOf(energy, t.trough * 1.02f + 1e-4f)
        t.avgEnergy += (energy - t.avgEnergy) * 0.02f
        val balNow = treble / (bass + treble).coerceAtLeast(1e-3f)
        t.balance += (balNow - t.balance) * 0.02f
        t.avgRhythm += (((bass + beatStrength) * 0.5f) - t.avgRhythm) * 0.02f
        if (tempo != null) t.tempo = tempo
        t.count++
        if (energy < MIN_VALID_ENERGY) return null
        if (t.count < MIN_SAMPLE) return null
        return SongDNA(
            tempo = t.tempo,
            energy = t.avgEnergy.coerceIn(0f, 1f),
            dynamicRange = (1f - t.trough / t.peak.coerceAtLeast(1e-3f)).coerceIn(0f, 1f),
            spectralBalance = t.balance.coerceIn(0f, 1f),
            rhythm = t.avgRhythm.coerceIn(0f, 1f),
        )
    }
}