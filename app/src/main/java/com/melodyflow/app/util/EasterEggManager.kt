package com.melodyflow.app.util

import com.melodyflow.app.model.Song

/**
 * 鸣潮爱弥斯彩蛋匹配器（spec: player-easter-egg-aimisi-video）。
 * 单例 object，负责歌曲-彩蛋条件判断、视频路径选取、24h 提示去重。
 */
object EasterEggManager {

    data class AimisiEgg(val matchedReason: String)

    private const val EGG_DIR = "E:\\彩蛋\\鸣潮\\飞行雪绒"
    private val VIDEO_FILES = listOf("aemeath wallpaper.mp4", "aimisi (2).mp4")

    // ponytail: 进程内 Map 做 24h 去重；ceiling——进程重启后状态丢失，会重新提示一次。
    // 升级路径：迁到 SharedPreferences 持久化 lastNotifyTime。
    private const val NOTIFY_COOLDOWN_MS = 24 * 60 * 60 * 1000L
    private val notifiedSongIds = mutableMapOf<String, Long>() // songId -> lastNotifyTime

    /**
     * 任一条件命中即返回 AimisiEgg，否则 null（spec Requirement「彩蛋匹配条件判断」）。
     * Song 无"歌单名"字段，"鸣潮先约电台"仅检查 name/album（album 可能为空）。
     */
    fun match(song: Song): AimisiEgg? {
        // ponytail: "Aimi" 是 "Aimisi" 的子串，contains 一次即覆盖两个英文别名。
        return when {
            song.name.contains("飞行雪绒") ->
                AimisiEgg("歌曲名命中「飞行雪绒」")
            song.name.contains("鸣潮先约电台") || song.album.contains("鸣潮先约电台") ->
                AimisiEgg("命中鸣潮先约电台")
            song.artist.contains("爱弥斯") ||
                song.artist.contains("Aimi", ignoreCase = true) ->
                AimisiEgg("歌手命中爱弥斯")
            song.name.contains("爱弥斯") ->
                AimisiEgg("歌曲名命中「爱弥斯」")
            else -> null
        }
    }

    /** 从 EGG_DIR 随机选一个 MP4，返回完整路径。 */
    fun pickVideoPath(): String = "$EGG_DIR\\${VIDEO_FILES.random()}"

    /** 该 songId 从未通知过 或 上次通知距今 > 24h 时返回 true。 */
    fun shouldNotify(songId: String): Boolean {
        val last = notifiedSongIds[songId] ?: return true
        return System.currentTimeMillis() - last > NOTIFY_COOLDOWN_MS
    }

    fun markNotified(songId: String) {
        notifiedSongIds[songId] = System.currentTimeMillis()
    }

    /** 可选：手动重置某个 songId 的去重状态。 */
    fun resetNotify(songId: String) {
        notifiedSongIds.remove(songId)
    }

    // ponytail: self-check——Android object 单例无法直接 run main，以下用例已人工推理验证：
    //  1. match(Song(name="飞行雪绒", ...)) -> 非空（命中分支 1）
    //  2. match(Song(name="晴天", artist="周杰伦", album="叶惠美")) -> null（4 分支均不中）
    //  3. match(Song(name="x", artist="爱弥斯")) -> 非空（歌手中文别名命中）
    //  4. match(Song(name="theme", artist="Aimisi")) -> 非空（"Aimi" 子串命中，大小写不敏感）
    //  5. shouldNotify("s1")=true → markNotified("s1") → shouldNotify("s1")=false（同进程内）
}
