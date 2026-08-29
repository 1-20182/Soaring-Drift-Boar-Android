package com.melodyflow.app.ui.view

/**
 * 黑胶转盘运动状态机（移植自 Codex 版 Soaring-Drift-Boar 的 TurntableMotion）。
 *
 * 纯逻辑、无 Android 依赖，可单测。负责把「播放状态 + 切歌 + 降级设置」翻译成
 * 转盘的相位（IDLE / SPINNING / DECELERATING / CHANGING_TRACK），并决定哪些
 * 装饰性动效应当开启。
 */
enum class TurntablePhase {
    IDLE,
    SPINNING,
    DECELERATING,
    CHANGING_TRACK,
}

data class TurntableMotionState(
    val phase: TurntablePhase,
    val animatePlatter: Boolean,
    val animateTrackTransition: Boolean,
)

object TurntableMotion {

    /**
     * 节拍脉动缩放：黑胶半径随实时节拍电平轻微放大（最多 +1.2%）。
     * 降级模式下恒为 1f（不脉动）。
     */
    fun vinylPulseScale(beatLevel: Float, reduceMotion: Boolean): Float =
        if (reduceMotion) 1f else 1f + beatLevel.coerceIn(0f, 1f) * 0.012f

    /**
     * 根据播放/切歌状态推进相位。
     * @param wasPlaying 上一帧是否在播放
     * @param isPlaying  当前是否在播放
     * @param trackChanged 是否发生了切歌（封面更换）
     * @param reduceMotion App 内「减弱动效」开关
     */
    fun next(
        wasPlaying: Boolean,
        isPlaying: Boolean,
        trackChanged: Boolean,
        reduceMotion: Boolean = false,
    ): TurntableMotionState {
        val phase = when {
            trackChanged -> TurntablePhase.CHANGING_TRACK
            isPlaying -> TurntablePhase.SPINNING
            wasPlaying -> TurntablePhase.DECELERATING
            else -> TurntablePhase.IDLE
        }
        return TurntableMotionState(
            phase = phase,
            animatePlatter = !reduceMotion && (
                phase == TurntablePhase.SPINNING || phase == TurntablePhase.DECELERATING
            ),
            animateTrackTransition = !reduceMotion && phase == TurntablePhase.CHANGING_TRACK,
        )
    }
}
