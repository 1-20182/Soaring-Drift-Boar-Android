package com.melodyflow.app.util

import com.melodyflow.app.model.LyricLine

/**
 * In-memory LRU cache for parsed lyrics.
 * Caches up to [MAX_SIZE] songs to avoid repeated network requests.
 * Uses a pure Kotlin implementation for JVM test compatibility.
 */
object LyricsCache {
    private const val MAX_SIZE = 20
    // K1: 负缓存 TTL——确定「无词」的歌曲在 10 分钟内不再发起网络请求
    private const val MISS_TTL_MS = 10 * 60 * 1000L

    private val cache = object : LinkedHashMap<String, List<LyricLine>>(MAX_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LyricLine>>?): Boolean {
            return size > MAX_SIZE
        }
    }

    /** K1: negative cache — songId -> timestamp of last "no lyrics" confirmation. */
    private val missCache = LinkedHashMap<String, Long>()

    @Synchronized
    fun get(songId: String): List<LyricLine>? {
        val result = cache[songId]
        if (result != null) {
            Logger.d("LyricsCache", "Cache hit for songId=$songId")
        } else {
            Logger.d("LyricsCache", "Cache miss for songId=$songId")
        }
        return result
    }

    @Synchronized
    fun put(songId: String, lyrics: List<LyricLine>) {
        cache[songId] = lyrics
        missCache.remove(songId) // 已有歌词，清除负缓存
        Logger.d("LyricsCache", "Cached ${lyrics.size} lines for songId=$songId")
    }

    /** Record that this song was confirmed to have no lyrics, so we skip re-requesting. */
    @Synchronized
    fun putMissing(songId: String) {
        missCache[songId] = System.currentTimeMillis()
        // 容量保护：与正缓存同上限，超限逐出最旧项（插入序）
        if (missCache.size > MAX_SIZE) {
            val it = missCache.keys.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            }
        }
        Logger.d("LyricsCache", "Negative cache set for songId=$songId")
    }

    /** True if the song is in the negative cache and still within TTL (lazy expiry). */
    @Synchronized
    fun isMissCached(songId: String): Boolean {
        val ts = missCache[songId] ?: return false
        if (System.currentTimeMillis() - ts > MISS_TTL_MS) {
            missCache.remove(songId)
            return false
        }
        return true
    }

    @Synchronized
    fun clear() {
        cache.clear()
        missCache.clear()
        Logger.d("LyricsCache", "Cache cleared")
    }
}