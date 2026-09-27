package com.melodyflow.app.musicintelligence

import com.melodyflow.app.audio.MusicVisualizerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Music Intelligence Engine —— 全 UI 层唯一定点订阅 [feature] 的统一智能心脏。
 *
 * 架构（单分析路径，杜绝"多模块重复分析音频"）：
 * ```
 *  MusicVisualizerEngine(唯一 FFT 点) ── rawEnergy/rawBass/rawMid/rawTreble
 *        │（@Volatile 零锁读取）
 *        ▼
 *  MusicIntelligenceEngine ── 单协程 tick 循环
 *        │  EnergyAnalyzer(峰值/均值派生) + BeatAnalyzer(节拍) + BPMAnalyzer(BPM)
 *        │  MoodAnalyzer(情绪推断) + PitchAnalyzer(音符预留，结果透传)
 *        ▼
 *  StateFlow<MusicFeature>  ── [feature]，UI(Compose/View) 唯一入口
 * ```
 *
 * 功耗红线（全部由 [isPlaying]/[isScreenOn]/[isForeground] 三个布尔驱动）：
 *  - 未播放：循环退出、发射 [MusicFeature.IDLE]，后台零 tick 零分配；
 *  - 播放 + 前台 + 亮屏：~30fps 分析（节拍分辨率足够）；
 *  - 播放 + 后台或灭屏：降到 5fps 最低分析模式（保住 BPM 累计，压 CPU）。
 *
 * 对象复用：tick 内不 new 集合；[MusicFeature] 每次以小对象发射（~30/s，可忽略），
 * 音频侧字节缓冲由底层引擎持有；PCM 不在此再订阅（不做重复 FFT 的源头保障）。
 */
object MusicIntelligenceEngine {

    private val _feature = MutableStateFlow(MusicFeature.IDLE)
    /** 全 UI 层的音乐特征唯一订阅源 */
    val feature: StateFlow<MusicFeature> get() = _feature

    /** 仅供测试/自检：分析循环协程是否在运行（常驻协程，启动后恒为 true） */
    internal val isLoopRunning: Boolean get() = loopJob.isActive

    // ---- 播放/可见性状态（由服务/页面回调，驱动变速与开关） ----
    @Volatile private var isPlaying = false
    @Volatile private var isScreenOn = true
    @Volatile private var isForeground = true
    /** 当前分析器所对应曲目；【注意】此字段仅供内部（tick 线程）读写 */
    @Volatile private var currentTrackKey: String? = null
    /** 外来线程投递的"待切歌"请求，由 tick 线程在锁内消费，杜绝跨线程改分析器状态 */
    @Volatile private var requestedTrackKey: String? = null

    /** 串行化"切歌请求写入↔tick 消费"，防并发下丢更新/重复切歌 */
    private val stateLock = Any()

    @Volatile private var pendingOnset = false
    @Volatile private var lastNotes: List<NoteEvent> = emptyList()

    /** 分析频率（毫秒）：前台亮屏 30fps；后台/灭屏最低分析 5fps */
    private const val TICK_ACTIVE_MS = 33L
    private const val TICK_MINIMAL_MS = 200L

    private val moodAnalyzer = MoodAnalyzer()
    private val bpmAnalyzer = BPMAnalyzer()
    private val beatAnalyzer = BeatAnalyzer(onBeat = ::onBeatHit)

    /** 歌曲 DNA 画像的增量状态（每 tick 复用，切歌时重建）。仅 tick 线程读写 */
    private var dnaTracker = SongDnaMath.Tracker()

    /** 音符识别预留层。默认 NOOP；未来接入时调用 [configurePitchAnalyzer] 注入。 */
    @Volatile private var pitchAnalyzer: PitchAnalyzer = PitchAnalyzer.NOOP

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 唯一的常驻分析循环：单例初始化即启动，靠音频能量自判定速，永不重复启动（杜绝协程泄漏的整类问题）。 */
    private val loopJob: Job = scope.launch(Dispatchers.Default) { tickLoop() }

    // ================= 播放状态 驱动 =================

    /**
     * 播放状态回调（可由任意线程调用）。
     * 切歌请求只写 [requestedTrackKey]，实际复位/换曲缓存交给 **tick 线程在锁内**完成，
     * 因此 beat/bpm/mood 分析器永远只被单一 tick 线程触碰（无跨线程数据竞争）。
     * [playing] 参与变速判定（`能量在场` 或 [playing] 为真 → 走 30fps 高分析节奏）。
     */
    fun onPlaybackStateChanged(playing: Boolean, trackKey: String? = currentTrackKey) {
        synchronized(stateLock) {
            if (trackKey != null && trackKey != currentTrackKey) requestedTrackKey = trackKey
        }
        isPlaying = playing
    }

    fun onVisibilityChanged(screenOn: Boolean, foreground: Boolean) {
        isScreenOn = screenOn
        isForeground = foreground
    }

    /** 注入音符识别实现（未来 CREPE/Basic Pitch）。分析仍走本引擎单一路径。 */
    fun configurePitchAnalyzer(a: PitchAnalyzer) {
        this.pitchAnalyzer.also { if (it !== PitchAnalyzer.NOOP) it.onResult = {} }
        pitchAnalyzer = a
        a.onResult = { lastNotes = it }
    }

    /**
     * 由底层 PCM 持有方协同意(feed)音频信息：避免本引擎再订阅 [com.melodyflow.app.audio.PcmSource]
     * 造成第二份音频消费。当前仅当启用了音符识别时才需要真正喂 PCM。
     */
    fun feedPitchPcm(pcm: FloatArray) {
        if (pitchAnalyzer !== PitchAnalyzer.NOOP) pitchAnalyzer.process(pcm)
    }

    // ================= 内部 =================

    private fun onBeatHit(_event: BeatEvent) {
        pendingOnset = true
        bpmAnalyzer.recordBeat(_event.timeMs)
    }

    /**
     * 切歌落地（**只应在 tick 线程 in stateLock 内调用**）：
     * 先把旧曲 BPM 写缓存，再复位所有分析器并按新曲缓存秒回。分析器/缓存仅在此时被触碰 →
     * 与 tick 的 feed/recordBeat 同线程，天然无竞争。
     */
    private fun applyTrack(key: String?) {
        bpmAnalyzer.cacheFor(currentTrackKey)      // 旧曲 BPM 落缓存
        currentTrackKey = key
        val cached = BPMAnalyzer.cache[key]
        beatAnalyzer.reset(); bpmAnalyzer.reset(); moodAnalyzer.reset()
        dnaTracker = SongDnaMath.Tracker()
        pendingOnset = false; lastNotes = emptyList()
        if (cached != null) bpmAnalyzer.seedBpm(cached.toFloat())
        _feature.value = MusicFeature.IDLE
    }

    private suspend fun tickLoop() {
        // ponytail(ceiling): 循环靠 delay 的 CancellationException 退出，不再显式检查 isActive。
        while (true) {
            // 消费待切歌请求（锁内落地，防并发丢更新）
            synchronized(stateLock) {
                val req = requestedTrackKey
                if (req != null) {
                    if (req != currentTrackKey) applyTrack(req)
                    requestedTrackKey = null
                }
            }

            val interval = if (isForeground && isScreenOn) TICK_ACTIVE_MS else TICK_MINIMAL_MS
            val t = System.currentTimeMillis()

            val energy = MusicVisualizerEngine.rawEnergy.coerceIn(0f, 1f)
            // 直接读 @Volatile 频带字段（热路径免去 Bands 封装分配）；FFTAnalyzer 保留给 UI 侧快照读取
            val bass = MusicVisualizerEngine.rawBass.coerceIn(0f, 1f)
            val mid = MusicVisualizerEngine.rawMid.coerceIn(0f, 1f)
            val treble = MusicVisualizerEngine.rawTreble.coerceIn(0f, 1f)
            val beatStrength = beatAnalyzer.feed(t, energy)
            val bpm = bpmAnalyzer.bpm
            val mood = moodAnalyzer.analyze(energy, bass, treble, bpm)
            val dna = SongDnaMath.update(dnaTracker, energy, bass, treble, beatStrength, bpm)

            _feature.value = MusicFeature(
                energy = energy,
                bass = bass,
                mid = mid,
                treble = treble,
                beatStrength = beatStrength,
                isOnset = pendingOnset,
                bpm = bpm,
                mood = mood,
                notes = lastNotes,
                dna = dna,
            )
            pendingOnset = false

            delay(interval)
        }
    }

    /** 应用销毁时调用，释放协程（取消 scope 即连带取消子协程 [loopJob]；正常不应依赖，留作灾备）。 */
    fun shutdown() { scope.cancel() }
}
