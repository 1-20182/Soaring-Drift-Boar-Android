package com.melodyflow.app.piano.midi

import com.melodyflow.app.piano.core.MidiNote
import com.melodyflow.app.piano.core.Quantization
import com.melodyflow.app.piano.core.TranscriptionConfig

/**
 * 音符后处理：把 AI 转录的原始泼墨音符整理成干净的、适合记谱/投到瀑布流的序列。
 *
 * 四道工序（顺序固定）：
 * 1. [mergeNotes]     —— 同音高、相邻/微重叠的碎片音符合并成一条连续音（根除碎音符）。
 * 2. [resolveOverlap] —— 重叠音处理：同音高但仍交叉的音只留一条（取先起音、合后落音）。
 * 3. [quantizeTime]   —— 时间量化到拍网格，支持 1/4、1/8、1/16 拍，消除时序抖动。
 * 4. [smoothVelocity] —— Velocity 平滑：用滑动窗均值压平力度毛刺。
 *
 * ponytail(tinning): 真正的「去碎片」靠票 1（merge）。量化只改时间不改小节，
 * [Quantization] 由其 div 决定网格细分（1/4 拍 → 网格 1 拍；1/16 → 每个 16 分音符一格）。
 */
object MidiPostProcessor {

    /** 对音符集执行完整后处理。返回新的有序 [List]。 */
    fun process(notes: List<MidiNote>, config: TranscriptionConfig): List<MidiNote> {
        if (notes.isEmpty()) return emptyList()
        var result = notes.sorted()
        result = mergeNotes(result, config.mergeGapMs)
        result = resolveOverlap(result, config.overlapWindowMs)
        result = filterTrash(result, config.minNoteDurationMs)
        return result
    }

    /**
     * 按拍量化。拍长 = (60/BPM)*1000 ms，仅归一化到网格整数拍。
     * @param quantization 细分粒度
     * @param bpm 假设拍速（占位/未定速时默认 120，即每拍 500ms）
     */
    fun quantizeTime(
        notes: List<MidiNote>,
        quantization: Quantization,
        bpm: Int = 120
    ): List<MidiNote> {
        if (notes.isEmpty()) return emptyList()
        val beatMs = (60_000.0 / bpm).toDouble()
        val gridMs = beatMs / quantization.divisor()
        return notes.map { n ->
            n.copy(
                startTimeMs = quantizeToGrid(n.startTimeMs, gridMs),
                endTimeMs = quantizeToGrid(n.endTimeMs, gridMs).coerceAtLeast(quantizeToGrid(n.startTimeMs, gridMs) + 1)
            )
        }.sorted()
    }

    private fun quantizeToGrid(ms: Long, gridMs: Double): Long {
        val g = gridMs.coerceAtLeast(1.0)
        return Math.round(ms / g).toLong() * g.toLong()
    }

    // ---- 各工序实现 ----

    /** 同音高相邻（间隔 ≤ gap）音符合并。 */
    private fun mergeNotes(notes: List<MidiNote>, gapMs: Long): List<MidiNote> {
        if (notes.isEmpty()) return emptyList()
        val out = ArrayList<MidiNote>()
        for (n in notes.sorted()) {
            val last = out.lastOrNull()
            if (last != null && last.pitch == n.pitch &&
                n.startTimeMs - last.endTimeMs <= gapMs
            ) {
                val newEnd = maxOf(last.endTimeMs, n.endTimeMs)
                out[out.size - 1] = last.copy(endTimeMs = newEnd)
            } else {
                out += n
            }
        }
        return out
    }

    /** 同音高交叉重叠（音头差 ≤ timeOverlap）只保留一条。 */
    private fun resolveOverlap(notes: List<MidiNote>, timeOverlapMs: Long): List<MidiNote> {
        if (notes.size < 2) return notes
        val sorted = notes.sorted()
        val out = ArrayList<MidiNote>()
        for (n in sorted) {
            val last = out.lastOrNull()
            if (last != null && last.pitch == n.pitch &&
                n.startTimeMs - last.startTimeMs <= timeOverlapMs &&
                n.endTimeMs > last.endTimeMs
            ) {
                out[out.size - 1] = last.copy(endTimeMs = n.endTimeMs)
            } else {
                out += n
            }
        }
        return out
    }

    /** 丢弃比某阈值短的碎音符。 */
    private fun filterTrash(notes: List<MidiNote>, minDurMs: Long): List<MidiNote> {
        return notes.filter { it.endTimeMs - it.startTimeMs >= minDurMs }
    }

    /** 滑动窗 Velocity 平滑（窗口 5）。 */
    fun smoothVelocity(notes: List<MidiNote>): List<MidiNote> {
        if (notes.size < 3) return notes
        val n = notes.size
        val smoothed = IntArray(n)
        val win = 2
        for (i in 0 until n) {
            var sum = 0
            var cnt = 0
            for (j in (i - win).coerceAtLeast(0)..(i + win).coerceAtMost(n - 1)) {
                sum += notes[j].velocity
                cnt++
            }
            smoothed[i] = (sum / cnt).coerceIn(0, 127)
        }
        return notes.mapIndexed { idx, note -> note.copy(velocity = smoothed[idx]) }
    }
}