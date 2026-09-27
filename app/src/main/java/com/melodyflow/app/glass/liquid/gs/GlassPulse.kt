package com.melodyflow.app.glass.liquid.gs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import com.melodyflow.app.musicintelligence.rememberMusicFeature
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * 音乐驱动玻璃 —— 全局时钟（第九步：Glass Pulse）。
 *
 * 单一帧循环驱动两个 **Compose snapshot 状态**；任何在 drawBehind / graphicsLayer 里读取
 * [pulse] 或 [now] 的玻璃层都会随帧重绘（只重绘该绘制层，不重排整棵子树），
 * 从而得到「会呼吸」的液态玻璃。读数集中在此，避免每张玻璃各自开协程。
 *
 * - [pulse]：±相差量（已乘幅度系数），直接做 scale / glow 增量；音乐时随能量，静音时慢正弦。
 * - [now]  ：单调毫秒，供给 shader 做慢速漂移 / 流光相位。
 */
@Stable
object GlassClock {
    private val _pulse = mutableFloatStateOf(0f)
    private val _now = mutableLongStateOf(0L)

    /** 归一化音乐能量 0..1；-1 表示无音乐 → 走慢呼吸模式 */
    @JvmField
    @Volatile
    var musicEnergy: Float = -1f

    /** 呼吸量（≈±0.6% 量级，叠加到 scale/glow）—— snapshot 状态，读取即订阅重绘 */
    val pulse: Float get() = _pulse.floatValue

    /** 单调毫秒 */
    val now: Long get() = _now.longValue

    /** 仅由 [ProvideGlassClock] 的帧循环驱动 */
    fun tick(nowMs: Long, pulse: Float) {
        _now.longValue = nowMs
        _pulse.floatValue = pulse
    }
}

/**
 * 全局时钟驱动器。挂在 app 根节点一次（`GlassHomeActivity` 的 `GlassRootContent` 顶层）。
 *
 * 帧公式（幅度克制在 GlassSystem.PulseScaleAmplitude ≈ ±0.6%）：
 * - 有音乐（energy>0）：`(energy-0.5)*2*幅 + 0.4*幅*sin慢呼吸` —— 与低频能量同起伏；
 * - 无音乐：纯 `0.7*幅*sin` 慢呼吸 —— 静止玻璃也"活着"，但极轻。
 */
@Composable
fun ProvideGlassClock(enabled: Boolean = true, content: @Composable () -> Unit) {
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        // 慢呼吸节流间隔：无音乐时 ~10fps（每分钟 600 次状态写→60fps 的 1/6），
        // 避免"空转"在无音乐/后台时也 60fps 写 snapshot、连累读 pulse/now 的玻璃层逐帧重绘。
        // 有音乐时仍走 withFrameNanos 跟屏 60fps，保住能量节奏（慢正弦周期 ~秒级，10fps 无感）。
        val idleIntervalMs = 100L
        while (true) {
            val e = GlassClock.musicEnergy
            val ms: Long = if (e > 0f) {
                withFrameNanos { it / 1_000_000L }
            } else {
                delay(idleIntervalMs)
                System.currentTimeMillis()
            }
            val idleBreath = sin(ms / GlassSystem.IdleBreathMs * 2.0 * PI).toFloat()
            val pulse = if (e > 0f) {
                val energy = min(1f, e)
                GlassSystem.PulseScaleAmplitude * ((energy - 0.5f) * 2f) +
                    GlassSystem.PulseScaleAmplitude * 0.4f * idleBreath
            } else {
                GlassSystem.PulseScaleAmplitude * 0.7f * idleBreath
            }
            GlassClock.tick(ms, pulse)
        }
    }
    content()
}

/**
 * 把一次性音乐能量馈入 [GlassClock.musicEnergy]。
 * 例：`FeedGlassMusic(rememberMusicFeature().energy)`。
 * 能量 ≈0（未播放）时自动回落到慢呼吸模式。
 */
@Composable
fun FeedGlassMusic(energy: Float) {
    LaunchedEffect(energy) {
        GlassClock.musicEnergy = if (energy <= 0.01f) -1f else energy.coerceIn(0f, 1f)
    }
}

/**
 * 玻璃呼吸总开关：包住 App 根节点一次。
 * 内部即 [ProvideGlassClock] + [FeedGlassMusic]（音乐能量取自 [com.melodyflow.app.musicintelligence.MusicFeature]）。
 * 无音乐时自动回落到慢呼吸模式。[GlassClock] 为全局状态，套哪层都生效。
 */
@Composable
fun ProvideLiquidGlass(content: @Composable () -> Unit) {
    ProvideGlassClock {
        FeedGlassMusic(rememberMusicFeature().energy)
        content()
    }
}