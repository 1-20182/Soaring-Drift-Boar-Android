package com.melodyflow.app.piano.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.melodyflow.app.piano.core.MidiNote
import com.melodyflow.app.piano.core.TranscriptionConfig
import com.melodyflow.app.piano.midi.MidiPostProcessor
import com.melodyflow.app.piano.transcription.MidiTranscriber
import com.melodyflow.app.piano.transcription.SlidingTranscriptionEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 钢琴谱页 UI 状态中心。持有 [SlidingTranscriptionEngine]，把引擎的两条 Flow
 * （完整音符集 liveNotes / 增量 windows）转换为 UI 可直接消费的状态：
 * 已转写音符、播放位置、当前按下的键、后端名。避免 UI 直接耦合转录层。
 */
class PianoRollViewModel(
    private val engine: SlidingTranscriptionEngine
) : ViewModel() {

    private val _notes = MutableStateFlow<List<MidiNote>>(emptyList())
    val notes: StateFlow<List<MidiNote>> = _notes.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    /** 当前高亮按下的一组键（同一和弦）—— 由 position 处的活动音符推出 */
    private val _activeKeys = MutableStateFlow<Set<Int>>(emptySet())
    val activeKeys: StateFlow<Set<Int>> = _activeKeys.asStateFlow()

    private val _backendName = MutableStateFlow("转录未启动")
    val backendName: StateFlow<String> = _backendName.asStateFlow()

    private val _transcribing = MutableStateFlow(false)
    val transcribing: StateFlow<Boolean> = _transcribing.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 供引擎后台线程读取的播放位置槽（主线程写入，@Volatile 保证可见）。
     *  引擎 curveball: category 不要直接跨线程调 MusicService.getCurrentPosition()（后台读恒 0）。 */
    @Volatile
    var runtimePosMs: Long = 0L

    fun setBackend(name: String) {
        _backendName.value = name
    }

    /** 由宿主播放桥实时喂入播放位置（毫秒）。 */
    fun updatePosition(ms: Long) {
        _positionMs.value = ms
        runtimePosMs = ms
        // 由位置推导当前高亮键
        val n = _notes.value
        val active = HashSet<Int>()
        for (note in n) {
            if (ms in note.startTimeMs until note.endTimeMs) active.add(note.pitch)
        }
        _activeKeys.value = active
    }

    /** 每窗增量：追加（去重已由引擎做）并重算。 */
    fun onWindowsEmitted(fresh: List<MidiNote>) {
        if (fresh.isEmpty()) return
        val merged = (_notes.value + fresh).sorted()
        _notes.value = merged
        _transcribing.value = true
    }

    /** 全量替换（离线转写 / MidiCache 命中 / seek 后重算）。 */
    fun setNotes(newNotes: List<MidiNote>) {
        _notes.value = newNotes.sorted()
        _transcribing.value = false
    }

    fun clear() {
        _notes.value = emptyList()
        _activeKeys.value = emptySet()
        _positionMs.value = 0L
        _transcribing.value = false
    }

    fun notify(msg: String) { _message.value = msg }
    fun consumeMessage() { _message.value = null }

    /** 启动实时引擎。positionProvider 返回播放器真实进度。 */
    fun startRealtime(positionProvider: () -> Long) {
        engine.currentPositionMs = positionProvider
        // 先订阅再启动引擎：SharedFlow 无订阅时 send 会丢，先收集再 start 首个窗口不丢。
        // ① 订阅引擎增量窗口 → 累积进 notes（此前漏接：Canvas/键盘/导出读的是 viewModel.notes，
        //   不接则永远空。一处接线，瀑布流/键盘/导出/乐谱全链生效）
        viewModelScope.launch {
            engine.windows.collect { onWindowsEmitted(it) }
        }
        // ② 启动引擎循环
        engine.start(viewModelScope)
    }

    fun stopRealtime() = engine.stop()
    fun resetSession(clearRing: Boolean) = engine.resetSession(clearRing)

    override fun onCleared() {
        engine.stop()
        super.onCleared()
    }
}