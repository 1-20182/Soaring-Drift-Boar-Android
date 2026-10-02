package com.melodyflow.app.util

import android.content.Context
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.File

/**
 * 歌词磁盘缓存：把原始歌词文本（lrc + 翻译 + 罗马音 + YRC 词级）按 songId 落盘，
 * 应用重启后 PlayerActivity.loadLyrics 先查内存 LyricsCache，再查本磁盘缓存，最后才走网络。
 *
 * 存原始文本而非解析结果——翻译/罗马音开关变化时可按当前偏好重新解析，不产生陈旧缓存。
 * 天花板：internal cacheDir 可能被系统清理，属可接受缓存语义；升级路径：换外部存储需处理权限。
 *
 * ## 2026-09-30 事故与修复（用户报「有歌词的歌找不到歌词 / 整条链路都坏了」）
 * 本类此前是**一个会永久毒化单曲歌词的 bug 源**：
 * 1. [LyricBundle] 无 `@SerializedName`，Gson 用**运行时反射字段名**做映射，而本类在
 *    `util` 包——混淆规则只 `-keep com.melodyflow.app.data.**`，于是 release 构建里
 *    `lrc` 被 R8 重命名成 `a` 之类。debug 写的 `{"lrc":…}` 到 release 里找不到 `lrc` 字段，
 *    反序列化出的对象 `lrc == null`（Kotlin 声明的非空被反射绕过）。
 * 2. 该 null 一路传到 `LyricParser.parse(lrcText: String)` → Kotlin 非空参数校验抛
 *    `NullPointerException: Parameter specified as non-null is null … parameter lrcText`
 *    → `PlayerActivity.loadLyrics` 的 catch 兜成「歌词加载失败」。
 * 3. **永不自愈**：`get()` 只 catch Gson 抛的异常、不校验字段完整性，坏文件不删、负缓存也不写，
 *    于是这首歌每次进播放器都必然失败——正是用户看到的现象（同版本内 debug 正常、release 全灭）。
 *
 * 修复三件套：`@SerializedName` 固定 JSON key（与混淆无关）+ 字段全部可空（缺字段不再是非法值）
 * + `get()` 校验完整性并**删除**坏文件（自愈，下次走网络重建）。同时在 proguard-rules 里
 * 显式 keep 本类，双保险。
 */
class LyricDiskCache(context: Context) {

    /** JSON key 显式固定，禁止依赖运行时字段名（R8 会改）。字段可空：文件可能来自旧版本/别的构建。 */
    data class LyricBundle(
        @SerializedName("lrc") val lrc: String?,
        @SerializedName("translation") val translation: String?,
        @SerializedName("romaji") val romaji: String?,
        @SerializedName("yrc") val yrc: String?
    )

    private val dir = File(context.cacheDir, "lyric_cache")
    private val gson = Gson()

    init {
        dir.mkdirs()
    }

    fun get(songId: String): LyricBundle? {
        val file = fileFor(songId)
        if (!file.exists()) return null
        val bundle = try {
            gson.fromJson(file.readText(), LyricBundle::class.java)
        } catch (e: Exception) {
            Logger.w("LyricDiskCache", "read failed for $songId: ${e.message}")
            null
        }
        // 反序列化「成功」但内容不完整（旧版本字段名、被截断、空 JSON）→ 当未命中并删文件自愈；
        // 绝不能把 lrc=null 的 bundle 交出去（下游 parse(String) 会崩成「歌词加载失败」）。
        if (bundle == null || bundle.lrc.isNullOrBlank()) {
            Logger.w("LyricDiskCache", "stale/incomplete bundle for $songId -> drop & refetch")
            file.delete()
            return null
        }
        return bundle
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
