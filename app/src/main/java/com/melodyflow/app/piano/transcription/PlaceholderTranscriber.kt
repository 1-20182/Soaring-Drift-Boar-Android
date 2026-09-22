package com.melodyflow.app.piano.transcription

import com.melodyflow.app.piano.core.MidiNote

/**
 * **占位转写器（非 AI，非 FFT 频率检测）**。
 *
 * 作用：让整条「滑动窗口 → MIDI 事件 → 瀑布流 → 键盘高亮 → MIDI/MusicXML 导出 → 五线谱」
 * 管线在**没有模型权重时也能端到端地看到效果**，便于联调 UI 与验证数据流，等 basic_pitch.tflite
 * 放入 assets 后由 [MidiTranscriberFactory] 自动切换真后端（[TfliteBasicPitchTranscriber]）。
 *
 * 它不是 FFT→频率→音符 的简化方案——它跑一套**确定性的旋律合成器**，按窗口时间生成
 * 一串预置钢琴琶音（C 大调三和弦滚动 + 低音根音），保证：
 * 1. 产出的是结构正确的 [MidiNote] 事件（pitch/velocity/start/end）；
 * 2. 跨窗口时间连续、无重叠、可量化，模拟真实转录的形状。
 *
 * ponytail: 该实现刻意简单，音高映射固定；绝不影响真模型的接入。UI 顶部会标注当前后端名，
 * 用户能明确知道此刻看到的是占位序列而非真实转写。
 */
class PlaceholderTranscriber : MidiTranscriber {

    override val name = "占位（模拟琶音）"

    override fun isAvailable(): Boolean = true

    override suspend fun transcribe(pcm: FloatArray, sampleRate: Int, pcmStartMs: Long): List<MidiNote> {
        // 与窗口长度无关，仅按起点生成一段覆盖该窗口的琶音。
        // 每 250ms 一个 16 分音符，四组上行 C 大调琶音 + 每拍低音根音。
        val notes = ArrayList<MidiNote>()
        val step = 250L
        // 琶音根音（MIDI 音高）：C3=48, F3=53?, 用到 C 大调正三和弦：C/A/F/G
        val chords = listOf(
            listOf(48, 55, 60, 64), // C (C3 G3 C4 E4)
            listOf(45, 52, 57, 60), // A- 根音 A2
            listOf(41, 48, 53, 57), // F 根音 F2->A2
            listOf(43, 50, 55, 59)  // G 根音 G2
        )
        // 每小节的低音根音（MIDI）
        val bassNotes = listOf(36, 33, 29, 31)

        // 每 2 秒一个小节（4 个和弦，每个 0.5 秒）
        val barMs = 2000L
        // 计算窗口起点所在的小节与小节内起始偏移
        var t = pcmStartMs
        val barStart = (t / barMs) * barMs
        val chordDur = 500L
        val noteDur = 220L
        var barIdx = ((barStart / barMs) % 4L).toInt()
        var tLocal = t - barStart

        // 生成从当前小节开始、覆盖 4 个小节的琶音，保证滑动窗口叠加后连续
        repeat(4) { barStep ->
            val bar = (barIdx + barStep) % chords.size
            for (ci in 0 until 4) {
                val noteTime = barStart + barStep * barMs + ci * chordDur
                if (noteTime < pcmStartMs) continue
                // 琶音三连：3 个上行音符铺满 500ms，每音约 160ms
                val arp = chords[bar]
                repeat(3) { a ->
                    val nt = noteTime + a * (chordDur / 3)
                    if (nt < pcmStartMs) return@repeat
                    val pitch = arp[a]
                    if (pitch >= 21 && pitch <= 108) {
                        notes += MidiNote(pitch, 74, nt, nt + noteDur)
                    }
                }
                // 每和弦起点放下方低音根音（略偏低、更长，模拟左手声部）
                val bassPitch = bassNotes[bar]
                notes += MidiNote(bassPitch, 90, noteTime, noteTime + chordDur - 20)
            }
            tLocal -= barMs
        }
        return notes.sorted()
    }
}