package com.melodyflow.app.data

import com.melodyflow.app.R
import com.melodyflow.app.model.Song

/**
 * Phase 2 二级页占位数据（设计稿 design-glass 保真用）。
 *
 * 里程碑数据策略：当真实数据源（收藏/历史/本地/缓存、关注艺人、歌单）为空或
 * 尚未就绪时，用 SAMPLE 列表保证玻璃 UI 100% 可见（封面走渐变占位兜底，离线可用）。
 * 关注艺人走真实 [FollowArtistStore]；下载走真实 [DownloadProgressBus]；音源/外观为真实可交互。
 *
 * 注意：song.pic 留空 → 适配器自动按 id 哈希生成粉彩渐变封面（见 util.GlassUi），
 * 不依赖网络，彻底避免"新旧混血"白块。
 */
object SampleData {

    // ---------- 歌单 / 艺人模型（二级页内部用）----------

    data class GlassPlaylist(
        val name: String,
        val songCount: Int,
        val durationLabel: String,
        val seed: String = name
    )

    data class GlassArtist(
        val name: String,
        val accent: Int, // 0..5 对应封面色板索引
        val songCount: Int
    )

    data class GlassDownload(
        val id: String,
        val name: String,
        val sub: String,
        val progress: Int, // 0..100
        val status: String // "downloading" / "completed" / "paused"
    )

    data class TextSection(
        val title: String,
        val body: String,
        val iconRes: Int
    )

    // ---------- Song 构造（pic 留空 → 渐变占位）----------

    private fun song(
        id: String,
        name: String,
        artist: String,
        album: String = "",
        source: String = "netease",
        duration: Long = 215000L
    ): Song = Song(
        id = id,
        name = name,
        artist = artist,
        album = album,
        pic = "",
        url = null,
        lrc = null,
        duration = duration,
        isCached = false,
        source = source,
        vid = null,
        mid = null
    )

    // ---------- 收藏（favorites）----------

    fun favorites(): List<Song> = listOf(
        song("f1", "晚风心里吹", "阿梨粤", "晚风心里吹", "netease"),
        song("f2", "可能", "程响", "可能", "netease"),
        song("f3", "错位时空", "艾辰", "错位时空", "qq", 198000L),
        song("f4", "起风了", "买辣椒也用券", "起风了", "netease"),
        song("f5", "孤勇者", "陈奕迅", "孤勇者", "tencent"),
        song("f6", "罗刹海市", "刀郎", "山歌寥哉", "netease"),
        song("f7", "雪Distance", "黄霄雲", "雪Distance", "qq"),
        song("f8", "若月亮没来", "王宇宙", "若月亮没来", "netease"),
        song("f9", "此生不换", "青鸟飞鱼", "仙剑奇侠传三", "netease"),
        song("f10", "雾里", "姚六一", "雾里", "netease"),
        song("f11", "白鸽", "你的上好佳", "白鸽", "netease"),
        song("f12", "想自由", "林宥嘉", "美妙生活", "netease")
    )

    // ---------- 本地歌曲（localsongs）----------

    fun localSongs(): List<Song> = listOf(
        song("l1", "我的录音 01", "未知艺人", "本地文件", "local"),
        song("l2", "现场 Live 2023", "未知艺人", "本地文件", "local"),
        song("l3", "翻唱 Demo", "未知艺人", "本地文件", "local"),
        song("l4", "钢琴即兴", "未知艺人", "本地文件", "local"),
        song("l5", "采样片段", "未知艺人", "本地文件", "local"),
        song("l6", "手机录音-生日", "未知艺人", "本地文件", "local"),
        song("l7", "吉他练习", "未知艺人", "本地文件", "local"),
        song("l8", "老歌翻拍", "未知艺人", "本地文件", "local")
    )

    // ---------- 已缓存（cached，可离线）----------

    fun cachedSongs(): List<Song> {
        val base = favorites()
        return base.mapIndexed { i, s -> s.copy(id = "c$i", isCached = true) }
    }

    // ---------- 历史记录（history，第一首视为最近播放 → A12 频谱）----------

    fun historySongs(): List<Song> = listOf(
        song("h1", "悬溺", "葛东琪", "悬溺", "netease"),
        song("h2", "茫", "李润祺", "茫", "netease"),
        song("h3", "水星记", "郭顶", "飞行器的执行周期", "netease"),
        song("h4", "夜空中最亮的星", "逃跑计划", "世界", "netease"),
        song("h5", "小幸运", "田馥甄", "我的少女时代", "tencent"),
        song("h6", "体面", "于文文", "前任3", "tencent"),
        song("h7", "光年之外", "邓紫棋", "光年之外", "netease"),
        song("h8", "关键词", "陈奕迅", "米·闪", "netease"),
        song("h9", "模特", "李荣浩", "模特", "netease"),
        song("h10", "晴天", "周杰伦", "叶惠美", "tencent")
    )

    // ---------- 今日推荐扇形（A9，与原型 fan 区同名示例歌；pic 留空 → 渐变占位） ----------

    fun fanSongs(): List<Song> = listOf(
        song("fan1", "星屑散步", "二次元燃向合集", "", "netease"),
        song("fan2", "薄荷汽水味的夏天", "橘子海 · 夏日晚风", "", "netease"),
        song("fan3", "深夜电台 · Lo-Fi", "眠り猫 · 助眠节拍", "", "netease"),
        song("fan4", "粉色信笺", "甜系 · 心动", "", "netease"),
        song("fan5", "云隙光", "Aimer · 氛围电子", "", "netease"),
        song("fan6", "樱吹雪", "日系 · 治愈", "", "netease"),
        song("fan7", "雨夜钢琴", "治愈 · 纯音乐", "", "tencent")
    )

    // ---------- 艺人 → 歌曲（钻取 songs）----------

    fun artistSongs(artistName: String): List<Song> {
        val suffixes = listOf("热门单曲", "现场版", "翻唱", "Acoustic", "Remix", "Live", "钢琴版", "深夜版")
        return (0 until 10).map { i ->
            song(
                id = "a_${artistName}_$i",
                name = "${artistName}的${suffixes[i % suffixes.size]}",
                artist = artistName,
                album = "${artistName}精选集",
                source = if (i % 2 == 0) "netease" else "tencent"
            )
        }
    }

    // ---------- 歌单 → 歌曲（钻取 songs）----------

    fun playlistSongs(name: String): List<Song> {
        val themes = listOf("清晨", "通勤", "运动", "深夜", "学习", "治愈", "怀旧", "派对")
        return (0 until 12).map { i ->
            song(
                id = "pl_${name}_$i",
                name = "${themes[i % themes.size]}·曲目${i + 1}",
                artist = "多位艺人",
                album = name,
                source = listOf("netease", "tencent", "kugou")[i % 3]
            )
        }
    }

    // ---------- 我的歌单（playlists 2 列网格）----------

    fun playlists(): List<GlassPlaylist> = listOf(
        GlassPlaylist("我喜欢的音乐", 128, "约 8 小时 12 分"),
        GlassPlaylist("华语流行精选", 86, "约 5 小时 40 分"),
        GlassPlaylist("深夜emo时刻", 54, "约 3 小时 20 分"),
        GlassPlaylist("运动燃脂BPM", 72, "约 4 小时 05 分"),
        GlassPlaylist("专注白噪音", 33, "约 2 小时 10 分"),
        GlassPlaylist("通勤路上", 61, "约 3 小时 55 分")
    )

    // ---------- 下载示例（无真实任务时兜底展示）----------

    fun downloads(): List<GlassDownload> = listOf(
        GlassDownload("d1", "孤勇者", "陈奕迅 · 已下载完成", 100, "completed"),
        GlassDownload("d2", "起风了", "买辣椒也用券 · 下载中", 62, "downloading"),
        GlassDownload("d3", "罗刹海市", "刀郎 · 已暂停", 28, "paused"),
        GlassDownload("d4", "若月亮没来", "王宇宙 · 已下载完成", 100, "completed")
    )

    // ---------- 功能特性（text 页）----------

    fun featureSections(): List<TextSection> = listOf(
        TextSection("开放音源聚合", "通过开放第三方音源聚合多个音乐平台，尊重各平台版权，仅做检索与播放聚合。", R.drawable.ic_lga_star),
        TextSection("玻璃拟态界面", "以粉金三停渐变为底色，所有卡片采用白玻璃材质，层次清晰、温润不刺眼。", R.drawable.ic_lga_heart),
        TextSection("极光动效", "封面光晕、按钮弹簧、圆形扩散转场等动效统一收口，带来连贯而克制的灵动观感。", R.drawable.ic_lga_mic),
        TextSection("本地与缓存", "扫描本机音乐文件，支持歌曲缓存离线收听；存储管理一目了然，清理无忧。", R.drawable.ic_lga_storage),
        TextSection("专注聆听", "迷你播放器常驻，频谱可视化，歌词逐字高亮，让每一段旋律都被温柔看见。", R.drawable.ic_lga_volume)
    )
}
