package com.melodyflow.app.util

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.melodyflow.app.service.ExoPlayerEngine
import kotlin.math.PI
import kotlin.math.cos

/**
 * ponytail: 音量渐弱管理器。余弦 S 曲线降音量，50ms 步长。
 * 曲线: vol = original * (0.5 - 0.5 * cos(π * t))，t=剩余比例(1→0)。
 *   t=1（开始）→ vol=original；t=0（结束）→ vol=0；初期降慢末期降快，符合入睡感知。
 * originalVolume 由 AudioManager STREAM_MUSIC 当前音量归一化捕获（修复硬编码 1f bug）。
 * 天花板: audioManager 为 null 时回退 1f（MusicService Phase 4 接入 context 前保持兼容）。
 * 升级路径: 暴露曲线类型参数（指数/线性/余弦）供 VolumeAnimator 配置。
 */
class VolumeFader(
    private val mediaPlayer: ExoPlayerEngine,
    private val handler: Handler = Handler(Looper.getMainLooper()),
    private val audioManager: AudioManager? = null
) {
    private var originalVolume: Float = 1f
    // ponytail: @Volatile 保证释放/换台时从其它线程调用 cancel() 对主线程 runnable 立即可见，中断残留渐弱
    @Volatile
    private var isFading = false
    private var stepRunnable: Runnable? = null

    companion object {
        private const val TAG = "VolumeFader"
        private const val STEP_MS = 50L

        // ponytail: 纯函数 — 余弦 S 曲线音量。t=剩余比例(1→0)，返回 vol(original→0)。
        // t=1: vol=original, t=0: vol=0, 单调递减（t 递减时 vol 递减）。自检用。
        fun volumeAt(t: Float, original: Float): Float {
            val tt = t.coerceIn(0f, 1f)
            return (original * (0.5 - 0.5 * cos(PI * tt)).toFloat()).coerceIn(0f, original)
        }

        // ponytail: 纯函数 — 计算渐弱步数。保留 decrementPerStep 向后兼容（余弦曲线不使用）。
        fun computeSteps(durationMs: Long): Pair<Int, Float> {
            val steps = (durationMs / STEP_MS).toInt().coerceAtLeast(1)
            val decrementPerStep = 1f / steps
            return steps to decrementPerStep
        }

        @JvmStatic
        fun main(args: Array<String>) {
            // ponytail: 自检 — 余弦 S 曲线 t:1→0 时 vol 单调递减（即渐弱过程）
            var prev = Float.MAX_VALUE
            for (i in 100 downTo 0) {
                val t = i / 100f
                val v = volumeAt(t, 1f)
                assert(v <= prev + 1e-6f) { "VolumeFader not monotonic at t=$t v=$v prev=$prev" }
                prev = v
            }
            assert(volumeAt(0f, 1f) == 0f) { "endpoint t=0 should be 0" }
            assert(volumeAt(1f, 1f) == 1f) { "endpoint t=1 should be original" }
            println("VolumeFader selfCheck OK: v(0)=${volumeAt(0f, 1f)} v(1)=${volumeAt(1f, 1f)}")
        }
    }

    fun fadeOut(durationMs: Long, onComplete: () -> Unit) {
        if (isFading) return
        isFading = true
        originalVolume = captureOriginalVolume()
        Logger.d(TAG, "fadeOut: durationMs=$durationMs originalVolume=$originalVolume")

        val (steps, _) = computeSteps(durationMs)
        var currentStep = 0

        stepRunnable = object : Runnable {
            override fun run() {
                if (!isFading) return
                currentStep++
                // t=剩余比例(1→0)，vol=original*(0.5-0.5*cos(π*t))
                val tRemaining = 1f - currentStep.toFloat() / steps
                val currentVolume = volumeAt(tRemaining, originalVolume)
                try {
                    mediaPlayer.setVolume(currentVolume, currentVolume)
                } catch (e: Exception) { Logger.d(TAG, "setVolume skipped: ${e.message}") }

                if (currentStep >= steps) {
                    isFading = false
                    Logger.d(TAG, "fadeOut complete")
                    onComplete()
                } else {
                    handler.postDelayed(this, STEP_MS)
                }
            }
        }
        handler.post(stepRunnable!!)
    }

    // ponytail: 捕获用户实际音量 — AudioManager STREAM_MUSIC 当前音量 / 最大音量归一化。
    // audioManager 为 null（MusicService 未注入）时回退 1f，Phase 4 接入后激活真实捕获。
    private fun captureOriginalVolume(): Float {
        val am = audioManager ?: return 1f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (cur.toFloat() / max).coerceIn(0f, 1f)
    }

    fun cancel() {
        if (isFading) Logger.d(TAG, "cancel: restoring originalVolume=$originalVolume")
        isFading = false
        stepRunnable?.let { handler.removeCallbacks(it) }
        stepRunnable = null
        try {
            mediaPlayer.setVolume(originalVolume, originalVolume)
        } catch (e: Exception) { Logger.d(TAG, "restoreVolume skipped: ${e.message}") }
    }

    fun isFading(): Boolean = isFading
}
