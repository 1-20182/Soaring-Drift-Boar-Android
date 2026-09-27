package com.melodyflow.app.musicintelligence

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * Compose 统一接入层 —— UI 只消费 [MusicFeature]，禁止任何组件直接读 FFT/频带字段。
 *
 * [rememberMusicFeature] 订阅 [MusicIntelligenceEngine.feature]（唯一分析路径），
 * 断播自动回落 [MusicFeature.IDLE]，UI 不必自己判空。
 */
@Composable
fun rememberMusicFeature(): MusicFeature {
    val feature by MusicIntelligenceEngine.feature.collectAsState()
    return feature
}

/** 与 [rememberMusicFeature] 等价但不触发重组浪费的 State 形态（需要时用） */
@Composable
fun rememberMusicFeatureState(): State<MusicFeature> =
    MusicIntelligenceEngine.feature.collectAsState()

/**
 * 音乐驱动 UI 的各类脉冲（全部由 [MusicFeature] 派生，禁碰 FFT）。
 *
 * 铁律落地：这些是 UI 唯一可用的"呼吸量"。各 pulse 取已平滑字段（energy/beatStrength），
 * 幅度刻意克制，观看时"会呼吸但不干扰阅读"。
 */
object MusicPulses {

    /** 背面/背景整体呼吸：能量驱动亮度，低频驱动色温漂移 */
    data class Background(val intensity: Float, val bassKick: Float)
    fun background(f: MusicFeature) =
        Background(intensity = f.energy, bassKick = f.bass)

    /** 液态玻璃脉冲：能量做缩放增量，treble 做镜面高光闪烁 */
    data class Glass(val scale: Float, val glow: Float)
    fun glass(f: MusicFeature): Glass {
        val scale = 1f + f.energy * 0.03f + f.beatStrength * 0.012f
        val glow = 0.5f * f.energy + 0.5f * f.treble
        return Glass(scale, glow)
    }

    /** 封面动画：缩放 + 若命中节拍做一次性"呼吸弹"（供 IS_ONSET 触发动画） */
    data class Cover(val scale: Float, val rotate: Float, val onBeat: Boolean)
    fun cover(f: MusicFeature): Cover =
        Cover(scale = 1f + f.energy * 0.02f, rotate = f.beatStrength * 1.5f, onBeat = f.isOnset)

    /** 歌词动画：能量驱动高亮不透明度，节拍驱动换步/推进 */
    data class Lyric(val glow: Float, val beatAdvance: Boolean)
    fun lyric(f: MusicFeature) =
        Lyric(glow = f.energy, beatAdvance = f.isOnset)

    /** Beat 同步：平滑节拍强度 + 命中触发 */
    data class Beat(val strength: Float, val hit: Boolean)
    fun beat(f: MusicFeature) =
        Beat(strength = f.beatStrength, hit = f.isOnset)
}