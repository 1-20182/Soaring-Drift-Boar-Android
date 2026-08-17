package com.melodyflow.app.util

import android.content.Context
import android.content.SharedPreferences

/**
 * ponytail: F2 — 歌词时间轴偏移管理。
 * 多源聚合播放器的特有痛点：同一首歌换个音源，音频起点可能差半秒，歌词整体错位。
 * 按 songId 把用户微调的偏移量（毫秒）持久化到 SharedPreferences，切歌自动应用。
 *
 * 取值范围约定：调用方（设置页滑杆）约束在 [-5000, 5000] ms，步长 100ms。
 */
object LyricOffsetManager {

    const val ACTION_LYRIC_OFFSET_CHANGED = "com.melodyflow.app.ACTION_LYRIC_OFFSET_CHANGED"
    const val EXTRA_OFFSET_MS = "offset_ms"
    const val EXTRA_SONG_ID = "song_id"

    private const val PREFS_NAME = "MelodyFlow"
    private const val KEY_PREFIX = "lyric_offset_"
    private const val KEY_CURRENT_SONG = "current_song_id"

    // 内存缓存，避免每次切歌都读磁盘
    private val memoryCache = mutableMapOf<String, Long>()

    @Synchronized
    fun getOffset(context: Context, songId: String): Long {
        memoryCache[songId]?.let { return it }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val value = prefs.getLong(KEY_PREFIX + songId, 0L)
        memoryCache[songId] = value
        return value
    }

    @Synchronized
    fun setOffset(context: Context, songId: String, offsetMs: Long) {
        memoryCache[songId] = offsetMs
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_PREFIX + songId, offsetMs).apply()
    }

    @Synchronized
    fun setCurrentSongId(context: Context, songId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_CURRENT_SONG, songId).apply()
    }

    fun getCurrentSongId(context: Context): String? {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CURRENT_SONG, null)
    }
}
