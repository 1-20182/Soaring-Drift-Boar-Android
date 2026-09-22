package com.melodyflow.app.piano.midi

import com.melodyflow.app.piano.core.MidiNote
import java.util.concurrent.ConcurrentHashMap

/**
 * 会话级 MIDI 缓存：按「歌曲标识」缓存音符集，避免同一首歌被重复转写。
 * 仅存内存（不落盘），切歌/App 进程重开自动失效——转录结果天然带有模型/会话时效性，
 * 落盘价值低，故不持久化。
 */
object MidiCache {

    private val entries = ConcurrentHashMap<String, Cached>()

    private data class Cached(val notes: List<MidiNote>, val createdAt: Long)

    fun get(songKey: String): List<MidiNote>? = entries[songKey]?.notes

    fun put(songKey: String, notes: List<MidiNote>) {
        entries[songKey] = Cached(notes, System.currentTimeMillis())
    }

    fun contains(songKey: String): Boolean = entries.containsKey(songKey)

    /** 顺带清理 30 分钟前的旧条目，防无限增长。 */
    fun evictOld(maxAgeMs: Long = 30 * 60 * 1000L) {
        val now = System.currentTimeMillis()
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.createdAt > maxAgeMs) it.remove()
        }
    }

    fun clear() = entries.clear()
}