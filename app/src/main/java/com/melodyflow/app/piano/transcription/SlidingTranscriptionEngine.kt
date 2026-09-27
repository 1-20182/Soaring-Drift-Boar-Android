package com.melodyflow.app.piano.transcription

import com.melodyflow.app.piano.audio.PianoCapture
import com.melodyflow.app.piano.audio.PianoRingBuffer
import com.melodyflow.app.piano.core.MidiNote
import com.melodyflow.app.piano.core.TranscriptionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 实时滑动窗口转录引擎：**不必等歌曲播完**，按 [TranscriptionConfig.audioWindowMs] 窗口 /
 * [TranscriptionConfig.audioStepMs] 步长滑窗持续推理。
 *
 * 数据流：
 *   [PianoCapture] 连续 PCM → 每 stepMs 快照最近一窗 → 重采样到模型采样率 →
 *   [MidiTranscriber.transcribe] → 音符换算成歌曲绝对时间 → 去重合并 → 两个 Flow 流出。
 *
 * 输出：
 *   - [liveNotes]：StateFlow，**当前已转写的完整音符集**（供瀑布流/键盘/导出）。
 *   - [windows]：SharedFlow，每窗新产出的音符增量（供瀑布流动画、追加剧增）。
 *
 * 时间对齐（ponytail）：实时路径快照窗口时以「最近 N 毫秒」为窗；窗口末尾对齐
 * 传入的 [currentPositionMs]（播放器真实进度），音符 start/end 以该时刻为基准回投影到
 * 歌曲绝对时间。seek/切歌会破坏连续性，由 [resetSession] 清空缓冲与已转写集合。
 *
 * 并发：内置单一 Job 串行跑窗口（保证同一时刻只推理一个窗口，天然防 CPU 抢占）。
 * 在 [Dispatchers.Default] 推理，不阻塞 [scope] 所在线程（通常为主线程）。
 */
class SlidingTranscriptionEngine(
    private val transcriber: MidiTranscriber,
    private val config: TranscriptionConfig = TranscriptionConfig.DEFAULT,
    private val ringProvider: () -> PianoRingBuffer = { PianoCapture.get() }
) {

    private val _liveNotes = MutableStateFlow<List<MidiNote>>(emptyList())
    val liveNotes: StateFlow<List<MidiNote>> = _liveNotes.asStateFlow()

    private val _windows = MutableSharedFlow<List<MidiNote>>(extraBufferCapacity = 4)
    val windows: SharedFlow<List<MidiNote>> = _windows.asSharedFlow()

    private val _sampleRate = MutableStateFlow(0)
    /** 当前模型输入采样率（未开始或未就绪为 0），供裁剪用 */
    val sampleRate: StateFlow<Int> = _sampleRate.asStateFlow()

    @Volatile
    private var running = false
    private var job: Job? = null

    @Volatile
    private var lastEmittedEndMs = 0L

    /** 聚合的已转写音符（保序、已去重） */
    @Volatile
    private var accumulated: MutableList<MidiNote> = ArrayList()

    /** 所有权：Caller 必须持有 scope（通常 = 宿主 Activity 的 lifecycleScope）。 */
    fun start(scope: CoroutineScope) {
        if (running) return
        running = true
        // 推理是重 CPU 活，跑在 Default 上，避免卡死主线程（此前挂调用方 scope 的 Main）导致
        // 播放线/键盘高亮"非实时"。
        job = scope.launch(Dispatchers.Default) {
            while (running) {
                runCatching {
                    val ring = ringProvider()
                    runWindowOnce(ring)
                }
                // 若真模型推理慢，步长仍按 config 节流，避免堆积
                delay(config.audioStepMs)
            }
        }
    }

    /** 单窗口推理（同步，供 start 的协程循环调用；也暴露给离线全量路径复用）。 */
    suspend fun runWindowOnce(ring: PianoRingBuffer) {
        val sr = ring.sampleRate
        android.util.Log.i("PianoDbg", "engine: sr=$sr running=$running")
        if (sr <= 0) return
        _sampleRate.value = sr
        val windowSamples = (config.audioWindowMs * sr / 1000).toInt()
        val src = ring.readLast(windowSamples)
        if (src.isEmpty()) return
        val pcm = resample(src, sr, config.targetSampleRate)
        val currentPosMs = currentPositionMs() // 播放器真实进度（引擎外部注入）
        if (currentPosMs % 3000 < 500) android.util.Log.i("PianoDbg", "ring sr=$sr samples=${src.size} metaPos=$currentPosMs")
        // 窗口覆盖 [currentPosMs - windowMs, currentPosMs]
        val windowStartMs = (currentPosMs - config.audioWindowMs).coerceAtLeast(0)
        _sampleRate.value = config.targetSampleRate

        val notes = transcriber.transcribe(pcm, config.targetSampleRate, 0)
        val shifted = notes
            .filter { it.startTimeMs in 0..config.audioWindowMs }
            .map { n ->
                // 占位转写器返回的就是绝对窗口局部；TFLite 返回 pcmStartMs=0 的局部偏移。
                n.copy(startTimeMs = n.startTimeMs + windowStartMs, endTimeMs = n.endTimeMs + windowStartMs)
            }

        // 去重合并：丢弃已在 [lastEmittedEndMs] 之前出现的音符
        val fresh = shifted.filter { n -> n.startTimeMs >= lastEmittedEndMs - fastGapMs }
        if (fresh.isNotEmpty()) {
            android.util.Log.i("PianoDbg", "window metaPos=$currentPosMs start=$windowStartMs raw=${notes.size} fresh=${fresh.size}")
            synchronized(accumulated) {
                accumulated.addAll(fresh)
                lastEmittedEndMs = maxOf(lastEmittedEndMs, fresh.maxOf { it.endTimeMs })
            }
            _liveNotes.value = accumulated.sorted()
            _windows.tryEmit(fresh)
        }
    }

    /** 播放器当前进度（真实时钟）——由宿主注入，默认 0（离线模式用）。 */
    @Volatile
    var currentPositionMs: () -> Long = { 0L }

    /** 停止转录，保留已聚合数据（可再次 start 续推）。 */
    fun stop() {
        running = false
        job?.cancel()
        job = null
    }

    /** 切歌/seek：清空缓冲、聚合音符、时间轴，重新开始。 */
    fun resetSession(clearRing: Boolean = true) {
        stop()
        synchronized(accumulated) { accumulated.clear(); lastEmittedEndMs = 0L }
        _liveNotes.value = emptyList()
        if (clearRing) ringProvider().clear()
        _sampleRate.value = 0
    }

    private companion object {
        /** 去重时容忍的微缝（ms），避免窗口边界丢音 */
        const val fastGapMs = 20L
    }

    /** 线性重采样到 [targetRate]。 */
    private fun resample(src: FloatArray, inRate: Int, targetRate: Int): FloatArray {
        if (targetRate <= 0 || inRate <= 0 || src.isEmpty()) return src
        if (inRate == targetRate) return src
        val ratio = inRate.toDouble() / targetRate
        val outSize = (src.size / ratio).toInt().coerceAtLeast(1)
        val out = FloatArray(outSize)
        for (i in 0 until outSize) {
            val pos = i * ratio
            val i0 = pos.toInt().coerceAtMost(src.size - 1)
            val i1 = (i0 + 1).coerceAtMost(src.size - 1)
            val frac = (pos - i0).toFloat()
            out[i] = src[i0] * (1f - frac) + src[i1] * frac
        }
        return out
    }
}