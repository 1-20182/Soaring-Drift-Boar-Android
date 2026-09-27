package com.melodyflow.app.util

import com.melodyflow.app.model.Song

/**
 * 鸣潮爱弥斯彩蛋匹配器（spec: player-easter-egg-aimisi-video）。
 * 单例 object，负责歌曲-彩蛋条件判断、视频路径选取、24h 提示去重。
 */
object EasterEggManager {

    data class AimisiEgg(val matchedReason: String)

    // 2026-09-27：删除原先的 EGG_DIR = "E:\\彩蛋\\鸣潮\\飞行雪绒" 与 pickVideoPath()。
    // 那是**桌面端（Windows）遗留路径**，Android 上 E:\ 根本不存在；且 pickVideoPath 全仓零调用。
    // 视频源早已改为打包资源 res/raw/bg_mingchao_1.mp4 / bg_mingchao_2.mp4，
    // 由 PlayerActivity.createSpecialBackground() 直接读 raw 资源——留着这条路径只会误导排查。

    // ponytail: 进程内 Map 做 24h 去重；ceiling——进程重启后状态丢失，会重新提示一次。
    // 升级路径：迁到 SharedPreferences 持久化 lastNotifyTime。
    private const val NOTIFY_COOLDOWN_MS = 24 * 60 * 60 * 1000L
    private val notifiedSongIds = mutableMapOf<String, Long>() // songId -> lastNotifyTime

    // ponytail: 鸣潮相关歌手/关键词集合——基于官方 OST、鸣潮先约电台 EP、Shazam/QQ音乐/酷我艺人页整理。
    // 鸣潮先约电台 & 飞行雪绒(Fleet Snowfluff) 是 EP 主艺人；jixwang/詹文雅/VISION SOUND/TLK天翔 为参与演唱/作曲。
    private val MINGCHAO_ARTISTS = listOf(
        "鸣潮先约电台", "飞行雪绒", "Fleet Snowfluff",
        "爱弥斯", "Aimi", "Aimisi",
        "jixwang", "詹文雅", "VISION SOUND", "TLK天翔", "TLK"
    )

    /**
     * 任一条件命中即返回 AimisiEgg，否则 null（spec Requirement「彩蛋匹配条件判断」）。
     * 匹配维度：歌名 / 专辑名 / 歌手名，覆盖鸣潮原声带全部已知艺人与角色。
     *
     * 2026-09-27 修复（"鸣潮视频背景无法触发"）：第一层改为**直接复用 [EggModeManager] 的宽关键词**
     * （鸣潮 / wuthering / wuwa / 库洛 / kuro）。此前本类只维护一份**更窄**的艺人白名单，
     * 于是同一首歌会出现"彩蛋模式认得出、视频背景认不出"的分裂——用户观感就是视频背景触发不了。
     * 现在两套判定共用同一套宽关键词真源，后面的专属曲名/专辑/艺人白名单作为**补充**维度保留。
     *
     * 注意必须判 `== WUWA` 而非 `!= NONE`：卡拉彼丘命中时**不能**触发鸣潮视频背景。
     */
    fun match(song: Song): AimisiEgg? {
        val name = song.name
        val album = song.album
        val artist = song.artist
        // ① 宽关键词层（与 EggModeManager 同源）：明确判定为鸣潮
        if (EggModeManager.detectSong(name, artist) == EggModeManager.EggMode.WUWA) {
            return AimisiEgg("命中鸣潮宽关键词（与彩蛋模式同一真源）")
        }
        // ② 补充层：专属曲名 / 专辑 / 艺人白名单
        return when {
            // 歌名命中鸣潮专属曲名
            name.contains("飞行雪绒") -> AimisiEgg("歌曲名命中「飞行雪绒」")
            name.contains("鸣潮先约电台") -> AimisiEgg("歌曲名命中鸣潮先约电台")
            name.contains("爱弥斯") -> AimisiEgg("歌曲名命中「爱弥斯」")
            name.contains("愿戴荣光坠入天渊") -> AimisiEgg("歌曲名命中鸣潮原声")
            // 专辑名含「鸣潮」——强信号（鸣潮 OST 专辑名均含"鸣潮"二字）
            album.contains("鸣潮") -> AimisiEgg("专辑命中鸣潮原声")
            album.contains("飞行雪绒") -> AimisiEgg("专辑命中飞行雪绒")
            // 歌手名命中鸣潮相关艺人
            MINGCHAO_ARTISTS.any { artist.contains(it, ignoreCase = true) } ->
                AimisiEgg("歌手命中鸣潮相关：${MINGCHAO_ARTISTS.first { artist.contains(it, ignoreCase = true) }}")
            else -> null
        }
    }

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
