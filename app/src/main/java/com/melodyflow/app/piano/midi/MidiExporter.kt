package com.melodyflow.app.piano.midi

import com.melodyflow.app.piano.core.MidiNote
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * 标准 MIDI 文件（SMF）导出器——Format 1，PPQ=480 ticks/四分音符。
 *
 * 结构：header chunk + 两条 track chunk：
 * - 轨道 0（conductor）：Tempo(0xFF 51) + Time Signature(0xFF 58) 元事件 + End of Track。
 * - 轨道 1（钢琴）：按 tick 排序的全部 NoteOn/NoteOff 增量时间事件 + End of Track。
 *
 * 纯 JVM 字节拼接，无 Android 依赖 → Android 端写文件 / JVM 单测两用。
 *
 * ponytail(ceiling): 时间按 bpm 换算 ticks；不写 track name / program / velocity 变化，
 * 导出最简但合法。分数拍/转调不在本层处理（交给 MusicXML）。
 */
object MidiExporter {

    const val PPQ = 480
    const val DEFAULT_BPM = 120
    private const val MICROSECONDS_PER_MINUTE = 60_000_000L

    /** 最大 on/off 事件数预估，避免中途扩容 */
    private const val MAX_EVENTS = 1 shl 16

    /** 导出 SMF 字节。音符自动排序。 */
    fun toSmfBytes(notes: List<MidiNote>, bpm: Int = DEFAULT_BPM): ByteArray {
        val sorted = notes.sorted().filter { it.pitch in 21..108 }
        val header = ByteArrayOutputStream()
        writeHeader(header, trackCount = 2)
        header.write(chunk("MTrk", conductorTrack(bpm)))
        header.write(chunk("MTrk", pianoTrack(sorted, bpm)))
        return header.toByteArray()
    }

    /** 写文件。 */
    fun writeToFile(file: File, notes: List<MidiNote>, bpm: Int = DEFAULT_BPM): Boolean =
        runCatching {
            val bytes = toSmfBytes(notes, bpm)
            FileOutputStream(file).use { it.write(bytes) }
            true
        }.getOrDefault(false)

    // --------------------------------------------------------------

    /** conductor 轨：tempo + time signature + EOT。 */
    private fun conductorTrack(bpm: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val usecPerQuarter = MICROSECONDS_PER_MINUTE / bpm
        out.write(0x00); out.write(0xFF); out.write(0x51); out.write(0x03)
        out.write((usecPerQuarter shr 16).toInt() and 0xFF)
        out.write((usecPerQuarter shr 8).toInt() and 0xFF)
        out.write(usecPerQuarter.toInt() and 0xFF)
        // Time Signature 4/4：beatsPerBar=4，2^2 分母，每拍时钟 24，32 分音符 8
        out.write(0x00); out.write(0xFF); out.write(0x58); out.write(0x04)
        out.write(0x04); out.write(0x02); out.write(0x18); out.write(0x08)
        out.write(0x00); out.write(0xFF); out.write(0x2F); out.write(0x00)
        return out.toByteArray()
    }

    /** 钢琴轨：NoteOn/NoteOff 增量时间事件（同 tick 先 off 后 on）。 */
    private fun pianoTrack(notes: List<MidiNote>, bpm: Int): ByteArray {
        // 原子事件：0=off,1=on
        val events = ArrayList<IntArray>(notes.size * 2)
        for (n in notes) {
            val on = msToTicks(n.startTimeMs, bpm)
            val off = msToTicks(n.endTimeMs, bpm)
            val vel = n.velocity.coerceIn(0, 127)
            if (off <= on) continue
            // 排序键：tick*2 + isOff(off 在前) ，时间、关闭优先
            events += intArrayOf((off.toInt() shl 1), 0, n.pitch, vel)
            events += intArrayOf((on.toInt() shl 1) or 1, 1, n.pitch, vel)
        }
        events.sortWith(compareBy({ it[0] }))
        val out = ByteArrayOutputStream()
        var prevTick = 0L
        for (e in events) {
            val t = (e[0].toLong() shr 1)
            val delta = (t - prevTick).coerceAtLeast(0)
            writeVlq(out, delta)
            out.write(if (e[1] == 1) 0x90 else 0x80)
            out.write(e[2]) // pitch
            out.write(e[3]) // velocity (off 用 64 无实义，仍合法)
            prevTick = t
        }
        out.write(0x00); out.write(0xFF); out.write(0x2F); out.write(0x00)
        return out.toByteArray()
    }

    private fun writeHeader(out: ByteArrayOutputStream, trackCount: Int) {
        // "MThd" + length(4)=6 + format(0,1) + nTracks + division
        out.write(0x4D); out.write(0x54); out.write(0x68); out.write(0x64)
        out.write(0x00); out.write(0x00); out.write(0x00); out.write(0x06)
        out.write(0x00); out.write(0x01)
        out.write((trackCount shr 8) and 0xFF); out.write(trackCount and 0xFF)
        out.write((PPQ shr 8) and 0xFF); out.write(PPQ and 0xFF)
    }

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(type.toByteArray(Charsets.US_ASCII))
        out.write((data.size shr 24) and 0xFF)
        out.write((data.size shr 16) and 0xFF)
        out.write((data.size shr 8) and 0xFF)
        out.write(data.size and 0xFF)
        out.write(data)
        return out.toByteArray()
    }

    /** 64 位 VLQ（除首个字节，其余高位置 1）。 */
    private fun writeVlq(out: ByteArrayOutputStream, value: Long) {
        var v = value
        val tmp = IntArray(4)
        var idx = tmp.size - 1
        tmp[idx--] = (v and 0x7F).toInt()
        v = v shr 7
        while (v > 0) {
            tmp[idx--] = (v and 0x7F).toInt() or 0x80
            v = v shr 7
        }
        for (i in idx + 1 until tmp.size) out.write(tmp[i])
    }

    private fun msToTicks(ms: Long, bpm: Int): Long =
        ((ms / 1000.0) * PPQ * (bpm.toDouble() / 60.0)).toLong()
}