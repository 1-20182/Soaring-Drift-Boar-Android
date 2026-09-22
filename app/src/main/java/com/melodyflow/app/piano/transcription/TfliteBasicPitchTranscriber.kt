package com.melodyflow.app.piano.transcription

import android.content.Context
import com.melodyflow.app.piano.core.MidiNote
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.tensorflow.lite.Interpreter

/**
 * Basic Pitch（Spotify）TensorFlow Lite 设备端多音转录后端。
 *
 * 与官方 `basic-pitch` 导出模型对齐（icassp_2022，`nmp.tflite`）：
 * - **输入**：裸单声道波形，22050Hz，[batch, 43844(=2s), 1]（模型自带 STFT/对数谱前端，
 *   应用**不做**频谱预处理）。
 * - **输出**（经 SignatureRunner 按名取张量，避免多输出索引顺序歧义）：
 *   `note`/`onset` [batch,172,88]、`contour` [batch,172,264]（本后端只消费 note/onset）。
 * - **推理管线**（逐项对齐 official `inference.py` / `note_creation.py`）：
 *   前置 padding 15 帧 → 36164-hop 重叠窗口 → 每窗推理 → 去头尾 15 帧拼接 →
 *   onset 峰值 + melodia 后处理 → 帧→秒（含窗口校正）→ [MidiNote]。
 *
 * ponytail(ceiling)：不做 pitch bend（contour 仅参与可选金属滑音，钢琴曲可忽略）；
 * 秒级对齐沿用官方 `model_frames_to_time` 的窗口校正常数 0.0018 与 172-笔形修正，
 * 若换非 icassp_2022 模型需按 model_spec 重校。模型缺失/加载失败时 isAvailable=false，
 * 由 [MidiTranscriberFactory] 透明退回 [PlaceholderTranscriber]。
 */
class TfliteBasicPitchTranscriber(
    context: Context,
    modelFileName: String = "basic_pitch.tflite"
) : MidiTranscriber {

    override val name = "Basic Pitch"

    // ---- 模型契约常数（official basic_pitch/constants.py，icassp_2022）----
    private val sampleRate = 22050
    private val fftHop = 256
    private val audioNSamples = 43844            // 2s 窗口采样数
    private val annotNFrames = 172               // 每窗口输出帧数
    private val nFreqBins = 88                   // note/onset 音高数
    private val midiOffset = 21
    private val overlapFrames = 30               // 官方 run_inference 重叠帧
    private val nOlap = overlapFrames / 2        // 拼接时去头尾各 15 帧
    private val onsetThresh = 0.5f
    private val frameThresh = 0.3f
    private val minNoteLen = 11                  // 127.70ms → 帧
    private val energyTol = 11

    private var interpreter: Interpreter? = null
    private var inIndex = 0
    private var noteIndex = 0
    private var onsetIndex = 1
    private var contourIndex = 2

    init {
        interpreter = try {
            val buffer = ByteBuffer.allocateDirect(assetsByteCount(context, modelFileName))
                .order(ByteOrder.nativeOrder())
            context.assets.open(modelFileName).use { input ->
                val chunk = ByteArray(8192)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buffer.put(chunk, 0, n)
                }
            }
            buffer.flip()
            val it = Interpreter(buffer)
            it.allocateTensors()
            // 精简版 tensorflow-lite 无 getInputDetails/SignatureRunner，只提供 getInputTensor(int)/getOutputTensor(int)。
            // 探测真实张量名并解析索引，便于排查模型契约；找不到对应名字时退回按位置取。
            val inNames = tensorNames(it, out = false)
            val outNames = tensorNames(it, out = true)
            android.util.Log.i("PianoTranscribe", "tflite in=$inNames out=$outNames")
            inIndex = inNames.indexOfFirst { n -> "input" in n }.let { if (it >= 0) it else 0 }
            noteIndex = resolveOutput(outNames, "note", 0)
            onsetIndex = resolveOutput(outNames, "onset", 1)
            contourIndex = resolveOutput(outNames, "contour", 2)
            it
        } catch (e: Exception) {
            android.util.Log.w("PianoTranscribe", "TFLite model load skipped: ${e.message}")
            null
        }
    }

    /** 探测模型输入/输出张量名（到越界抛错为止）。 */
    private fun tensorNames(interp: Interpreter, out: Boolean): List<String> {
        val names = ArrayList<String>()
        var i = 0
        while (true) {
            val t = try { if (out) interp.getOutputTensor(i) else interp.getInputTensor(i) }
            catch (e: Exception) { null }
            if (t == null) break
            names.add(runCatching { t.name() }.getOrElse { "?" })
            i++
        }
        return names
    }

    private fun resolveOutput(names: List<String>, name: String, fallback: Int): Int {
        val idx = names.indexOfFirst { n -> name in n }
        return if (idx >= 0) idx else fallback
    }

    override fun isAvailable(): Boolean = interpreter != null

    override suspend fun transcribe(pcm: FloatArray, sampleRateIn: Int, pcmStartMs: Long): List<MidiNote> {
        val interp = interpreter ?: return emptyList()
        val mono = if (sampleRateIn == sampleRate) pcm else resampleMono(pcm, sampleRateIn, sampleRate)
        return runCatching { infer(interp, mono) }
            .getOrElse {
                android.util.Log.w("PianoTranscribe", "infer failed: ${it.message}")
                emptyList()
            }
    }

    /** 官方窗口化 + 重叠拼接 + polyphonic 解码 → MidiNote（时间相对 pcm 开头）。 */
    private fun infer(interp: Interpreter, audio: FloatArray): List<MidiNote> {
        val frontPad = nOlap * fftHop                    // 3840 采样
        val hop = audioNSamples - overlapFrames * fftHop // 36164
        val paddedLen = audio.size + frontPad

        // ① 前置补零并切重叠窗口
        val winNote = ArrayList<FloatArray>()
        val winOnset = ArrayList<FloatArray>()
        var w = 0
        while (w < paddedLen) {
            val win = FloatArray(audioNSamples)
            for (i in 0 until audioNSamples) {
                val src = w + i - frontPad
                if (src >= 0 && src < audio.size) win[i] = audio[src]
            }
            predictWindow(interp, win)?.let { res ->
                // ② 去头尾 nOlap 帧
                for (f in nOlap until annotNFrames - nOlap) {
                    winNote.add(res.first[f])
                    winOnset.add(res.second[f])
                }
            }
            w += hop
        }
        if (winNote.isEmpty()) return emptyList()

        // ③ 裁剪到原始音频时长对应的帧数
        val nOut = ((audio.size.toLong() * 86) / sampleRate).toInt() // ANNOTATIONS_FPS=86
        val noteM = winNote.take(nOut.coerceAtMost(winNote.size))
        val onsetM = winOnset.take(nOut.coerceAtMost(winOnset.size))
        if (noteM.isEmpty()) return emptyList()

        // ④ 解码音符（onset 峰值 + melodia）
        val events = decodePolyphonic(noteM, onsetM)
        if (events.isEmpty()) return emptyList()

        // ⑤ 帧 → 秒 → MidiNote
        return events.mapNotNull { (startF, endF, midi, amp) ->
            val sMs = (frameToSec(startF) * 1000).toLong()
            val eMs = (frameToSec(endF) * 1000).toLong()
            if (eMs <= sMs) null
            else MidiNote(midi, (amp * 127).toInt().coerceIn(1, 127), sMs, eMs)
        }.sorted()
    }

    /** 单窗口推理 → Pair(note[annotNFrames][88], onset[annotNFrames][88])。 */
    private fun predictWindow(interp: Interpreter, win: FloatArray): Pair<Array<FloatArray>, Array<FloatArray>>? {
        return runCatching {
            val input = ByteBuffer.allocateDirect(audioNSamples * 4).order(ByteOrder.nativeOrder())
            for (s in win) input.putFloat(s)
            input.rewind()

            val note = ByteBuffer.allocateDirect(annotNFrames * nFreqBins * 4).order(ByteOrder.nativeOrder())
            val onset = ByteBuffer.allocateDirect(annotNFrames * nFreqBins * 4).order(ByteOrder.nativeOrder())
            val contour = ByteBuffer.allocateDirect(annotNFrames * 264 * 4).order(ByteOrder.nativeOrder())

            interp.runForMultipleInputsOutputs(
                arrayOf(input),
                mapOf(
                    noteIndex to note,
                    onsetIndex to onset,
                    contourIndex to contour
                )
            )

            note.rewind(); onset.rewind()
            note to onset
        }.getOrNull()?.let { (n, o) ->
            val noteF = FloatArray(n.capacity() / 4); n.asFloatBuffer().get(noteF)
            val onsetF = FloatArray(o.capacity() / 4); o.asFloatBuffer().get(onsetF)
            val nr = Array(annotNFrames) { FloatArray(nFreqBins) }
            val or = Array(annotNFrames) { FloatArray(nFreqBins) }
            for (f in 0 until annotNFrames) for (b in 0 until nFreqBins) {
                nr[f][b] = noteF[f * nFreqBins + b]
                or[f][b] = onsetF[f * nFreqBins + b]
            }
            nr to or
        }
    }

    // ---- 帧→秒（official model_frames_to_time）----
    private fun frameToSec(f: Int): Double {
        val hopSec = fftHop.toDouble() / sampleRate
        val windowOffset = hopSec * (annotNFrames - audioNSamples.toDouble() / fftHop) + 0.0018
        val windowNumber = f / annotNFrames
        return f * hopSec - windowOffset * windowNumber
    }

    // ---- polyphonic 解码（official output_to_notes_polyphonic，无 pitch bend）----
    private fun decodePolyphonic(
        frames: List<FloatArray>,
        onsets: List<FloatArray>
    ): List<IntArray4> {
        val nF = frames.size
        val nB = frames[0].size
        val peakOnset = inferOnsets(onsets, frames, nF, nB)

        // 局部极大值（argrelmax, order=1, mode=clip）
        val peaks = ArrayList<Pair<Int, Int>>()
        for (b in 0 until nB) {
            for (t in 1 until nF - 1) {
                if (peakOnset[t][b] > peakOnset[t - 1][b] && peakOnset[t][b] > peakOnset[t + 1][b])
                    peaks.add(t to b)
            }
            if (nF > 1) {
                if (peakOnset[0][b] > peakOnset[1][b]) peaks.add(0 to b)
                if (peakOnset[nF - 1][b] > peakOnset[nF - 2][b]) peaks.add(nF - 1 to b)
            }
        }
        val onsetEvents = peaks.filter { peakOnset[it.first][it.second] >= onsetThresh }
            .sortedByDescending { it.first } // 时间倒序（official）

        val remaining = Array(nF) { frames[it].copyOf() }
        val out = ArrayList<IntArray4>()

        for ((startF, freq) in onsetEvents) {
            if (startF >= nF - 1) continue
            var i = startF + 1
            var k = 0
            while (i < nF - 1 && k < energyTol) {
                if (remaining[i][freq] < frameThresh) k++ else k = 0
                i++
            }
            i -= k
            if (i - startF <= minNoteLen) continue
            zeroOut(remaining, startF, i, freq, nB)
            out.add(IntArray4(startF, i, freq + midiOffset, mean(frames, startF, i, freq)))
        }

        // melodia_trick
        while (true) {
            var best = 0f
            var midX = -1; var midY = -1
            for (t in 0 until nF) for (b in 0 until nB) if (remaining[t][b] > best) {
                best = remaining[t][b]; midX = t; midY = b
            }
            if (midX < 0 || best <= frameThresh) break
            remaining[midX][midY] = 0f

            var j = midX + 1; var kF = 0
            while (j < nF - 1 && kF < energyTol) {
                if (remaining[j][midY] < frameThresh) kF++ else kF = 0
                zeroOut(remaining, j, j + 1, midY, nB)
                j++
            }
            val iEnd = j - 1 - kF

            j = midX - 1
            while (j > 0 && kF < energyTol) {
                if (remaining[j][midY] < frameThresh) kF++ else kF = 0
                zeroOut(remaining, j, j + 1, midY, nB)
                j--
            }
            val iStart = j + 1 + kF

            if (iStart < 0 || iEnd >= nF || iEnd - iStart <= minNoteLen) continue
            out.add(IntArray4(iStart, iEnd, midY + midiOffset, mean(frames, iStart, iEnd, midY)))
        }
        return out
    }

    private fun inferOnsets(
        onsets: List<FloatArray>, frames: List<FloatArray>, nF: Int, nB: Int
    ): Array<FloatArray> {
        // get_infered_onsets (n_diff=2)
        val d1 = Array(nF) { FloatArray(nB) }; val d2 = Array(nF) { FloatArray(nB) }
        for (b in 0 until nB) {
            for (t in 1 until nF) d1[t][b] = frames[t][b] - frames[t - 1][b]
            for (t in 2 until nF) d2[t][b] = frames[t][b] - frames[t - 2][b]
        }
        val res = Array(nF) { FloatArray(nB) }
        var maxD = 1e-30f
        for (t in 0 until nF) for (b in 0 until nB) {
            var mn = d1[t][b]
            if (d2[t][b] < mn) mn = d2[t][b]
            res[t][b] = if (mn < 0) 0f else mn
        }
        for (b in 0 until nB) for (t in 0 until 2) res[t][b] = 0f
        var maxRes = 0f
        for (t in 0 until nF) for (b in 0 until nB) if (res[t][b] > maxRes) maxRes = res[t][b]
        val scale = if (maxRes > 0) maxOnset(onsets) / maxRes else 0f
        if (scale > 0) for (t in 0 until nF) for (b in 0 until nB) res[t][b] *= scale
        val out = Array(nF) { FloatArray(nB) }
        for (t in 0 until nF) for (b in 0 until nB)
            out[t][b] = if (onsets[t][b] > res[t][b]) onsets[t][b] else res[t][b]
        return out
    }

    private fun maxOnset(onsets: List<FloatArray>): Float {
        var m = 1e-30f
        for (r in onsets) for (v in r) if (v > m) m = v
        return m
    }

    private fun zeroOut(m: Array<FloatArray>, from: Int, to: Int, freq: Int, nB: Int) {
        for (t in from until to) {
            m[t][freq] = 0f
            if (freq + 1 < nB) m[t][freq + 1] = 0f
            if (freq > 0) m[t][freq - 1] = 0f
        }
    }

    private fun mean(frames: List<FloatArray>, from: Int, to: Int, col: Int): Float {
        var s = 0f
        for (t in from until to) s += frames[t][col]
        val n = (to - from).coerceAtLeast(1)
        return s / n
    }

    private data class IntArray4(val a: Int, val b: Int, val c: Int, val d: Float)

    private fun resampleMono(src: FloatArray, inRate: Int, outRate: Int): FloatArray {
        if (inRate == outRate || src.isEmpty()) return src.copyOf()
        val outSize = (src.size.toLong() * outRate / inRate).toInt().coerceAtLeast(1)
        val ratio = inRate.toDouble() / outRate
        val out = FloatArray(outSize)
        for (i in 0 until outSize) {
            val pos = i * ratio
            val i0 = pos.toInt()
            if (i0 >= src.size - 1) { out[i] = src.last(); continue }
            val frac = (pos - i0).toFloat()
            out[i] = src[i0] * (1f - frac) + src[i0 + 1] * frac
        }
        return out
    }

    private fun assetsByteCount(context: Context, name: String): Int =
        context.assets.openFd(name).use { it.length.toInt() }
}