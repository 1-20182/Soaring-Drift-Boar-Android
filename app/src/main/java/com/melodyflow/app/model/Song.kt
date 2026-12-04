package com.melodyflow.app.model

import android.os.Parcelable
import com.google.gson.annotations.SerializedName
import kotlinx.parcelize.Parcelize

// ============================================================
// SearchType enum
// ============================================================

enum class SearchType(val type: String) {
    SONG("song"),
    ARTIST("artist"),
    ALBUM("album")
}

// ============================================================
// Album data class
// ============================================================

@Parcelize
data class Album(
    val id: String,
    val name: String,
    val artist: String = "",
    val pic: String = "",
    val songCount: Int = 0,
    val description: String = ""
) : Parcelable {
    fun getCoverUrl(): String {
        val safePic = if (pic.startsWith("http://")) pic.replace("http://", "https://") else pic
        return if (safePic.startsWith("https://")) safePic else ""
    }
}

// ============================================================
// Artist data class
// ============================================================

@Parcelize
data class Artist(
    val id: String,
    val name: String,
    val pic: String = "",
    val songCount: Int = 0,
    val description: String = ""
) : Parcelable {
    fun getCoverUrl(): String {
        val safePic = if (pic.startsWith("http://")) pic.replace("http://", "https://") else pic
        return if (safePic.startsWith("https://")) safePic else ""
    }
}

// ============================================================
// Song
// ============================================================

@Parcelize
data class Song(
    val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val pic: String,
    val url: String? = null,
    val lrc: String? = null,
    val duration: Long = 0,
    val isCached: Boolean = false,
    val source: String = "netease",
    val vid: String? = null, // ponytail: 汽水音乐 video_id
    val mid: String? = null, // ponytail: QQ音乐 songmid，getSongUrl 需要 mid 而非数字 id
    val authHeader: String? = null // 计划③ 网盘(WebDAV) 在线播放：Basic 鉴权头，仅 source=="webdav" 使用
) : Parcelable {
    fun getCoverUrl(): String {
        // ponytail: Android 9+ 禁止明文 HTTP，网易云等 API 返回 http:// 封面统一转 https
        val safePic = if (pic.startsWith("http://")) pic.replace("http://", "https://") else pic
        return if (safePic.startsWith("https://")) {
            safePic
        } else if (safePic.startsWith("/sdcard/") || safePic.startsWith("/storage/") ||
                   safePic.startsWith("/data/")) {
            safePic
        } else {
            ""
        }
    }
}

// ============================================================
// SearchResult (API raw response mapping)
// ============================================================

data class SearchResult(
    @SerializedName("name") val title: String = "",
    @SerializedName("artist") val artist: String = "",
    @SerializedName("album") val album: String = "",
    @SerializedName("pic") val pic: String = "",
    @SerializedName("url") val url: String = "",
    @SerializedName("lrc") val lrc: String = "",
    @SerializedName("author") val author: String = "",
    @SerializedName("duration") val duration: Long = 0
)

// ============================================================
// Chart
// ============================================================

data class Chart(
    val id: String,
    val name: String,
    val server: String,
    var isPlaylist: Boolean = false
) {
    // ponytail: 异步填充——HomeFragmentV3 加载榜单第一首歌封面后写入此处。
    // 默认 null，getCoverUrl() 返回空串走 ic_music_note 占位，与旧行为兼容。
    // 字段名避开 coverUrl，否则 Kotlin 自动 getter 与 getCoverUrl() 在 JVM 层签名冲突。
    var picUrl: String? = null

    fun getCoverUrl(): String = picUrl ?: ""
}

// ============================================================
// UnplayableSongsHolder - tracks songs that failed to play
// ============================================================
object UnplayableSongsHolder {
    private val unplayableIds: MutableSet<String> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private var prefs: android.content.SharedPreferences? = null
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private const val RETRY_DELAY_MS = 30 * 60 * 1000L // 30 minutes
    private const val TIMESTAMP_SUFFIX = "_ts"  // Shorter suffix to avoid conflicts

    fun init(context: android.content.Context) {
        prefs = context.getSharedPreferences("unplayable_songs", android.content.Context.MODE_PRIVATE)
        // ponytail: KeySetView.clear() 是 API24+；用迭代删除规避老设备 NoSuchMethodError
        unplayableIds.removeAll(unplayableIds.toMutableSet())
        
        val allPrefs = prefs?.all ?: emptyMap()
        val now = System.currentTimeMillis()
        
        // Find all song IDs (keys that have corresponding timestamp keys)
        for ((key, _) in allPrefs) {
            // Skip timestamp keys directly
            if (key.endsWith(TIMESTAMP_SUFFIX)) continue
            
            // Check if this key has a corresponding timestamp
            val timestampKey = "$key$TIMESTAMP_SUFFIX"
            val timestamp = allPrefs[timestampKey] as? Long ?: 0L
            
            // Only add if within retry window
            if (now - timestamp < RETRY_DELAY_MS) {
                unplayableIds.add(key)
                android.util.Log.d("UnplayableSongs", "Loaded unplayable song: $key (added at ${timestamp})")
            } else {
                // Clean up expired entry
                prefs?.edit()?.apply {
                    remove(key)
                    remove(timestampKey)
                    apply()
                }
                android.util.Log.d("UnplayableSongs", "Cleaned up expired song: $key")
            }
        }
        android.util.Log.i("UnplayableSongs", "Init complete. Total unplayable songs: ${unplayableIds.size}")
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyChanged() {
        val snapshot = listeners.toList()
        snapshot.forEach { it.invoke() }
    }

    fun add(songId: String) {
        unplayableIds.add(songId)
        val timestampKey = "$songId$TIMESTAMP_SUFFIX"
        val now = System.currentTimeMillis()
        // Save with timestamp for expiration check (synchronous write)
        prefs?.edit()?.apply {
            putBoolean(songId, true)
            putLong(timestampKey, now)
            commit()
        }
        android.util.Log.i("UnplayableSongs", "Added song to unplayable list: $songId at $now")
        notifyChanged()
    }

    fun contains(songId: String): Boolean = unplayableIds.contains(songId)

    fun clear() {
        // ponytail: KeySetView.clear() 是 API24+；用迭代删除规避老设备 NoSuchMethodError
        unplayableIds.removeAll(unplayableIds.toMutableSet())
        prefs?.edit()?.clear()?.apply()
        notifyChanged()
    }

    fun remove(songId: String) {
        unplayableIds.remove(songId)
        val timestampKey = "$songId$TIMESTAMP_SUFFIX"
        // Use commit() for synchronous write to ensure it's saved before app exit
        prefs?.edit()?.apply {
            remove(songId)
            remove(timestampKey)
            commit()
        }
        android.util.Log.i("UnplayableSongs", "Removed song from unplayable list: $songId")
        notifyChanged()
    }
}
