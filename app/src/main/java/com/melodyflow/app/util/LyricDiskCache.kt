package com.melodyflow.app.util

import android.content.Context
import com.google.gson.Gson
import java.io.File

/**
 * 歌词磁盘缓存：把原始歌词文本（lrc + 翻译 + 罗马音 + YRC 词级）按 songId 落盘，
 * 应用重启后 PlayerActivity.loadLyrics 先查内存 LyricsCache，再查本磁盘缓存，最后才走网络。
 *
 * 存原始文本而非解析结果——翻译/罗马音开关变化时可按当前偏好重新解析，不产生陈旧缓存。
 * 天花板：internal cacheDir 可能被系统清理，属可接受缓存语义；升级路径：换外部存储需处理权限。
 */
class LyricDiskCache(context: Context) {

    data class LyricBundle(
        val lrc: String,
        val translation: String?,
        val romaji: String?,
        val yrc: String?
    )

    private val dir = File(context.cacheDir, "lyric_cache")
    private val gson = Gson()

    init {
        dir.mkdirs()
    }

    fun get(songId: String): LyricBundle? {
        val file = fileFor(songId)
        if (!file.exists()) return null
        return try {
            gson.fromJson(file.readText(), LyricBundle::class.java)
        } catch (e: Exception) {
            Logger.w("LyricDiskCache", "read failed for $songId: ${e.message}")
            file.delete()
            null
        }
    }

    fun put(songId: String, bundle: LyricBundle) {
        try {
            fileFor(songId).writeText(gson.toJson(bundle))
        } catch (e: Exception) {
            Logger.w("LyricDiskCache", "write failed for $songId: ${e.message}")
        }
    }

    private fun fileFor(songId: String): File = File(dir, "${sanitize(songId)}.json")

    companion object {
        /** 防 songId 含路径分隔符等非法字符导致目录穿越/写错位置 */
        internal fun sanitize(songId: String): String =
            songId.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
    }
}
