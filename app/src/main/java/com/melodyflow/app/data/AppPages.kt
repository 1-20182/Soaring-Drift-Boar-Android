package com.melodyflow.app.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.util.Log
import android.view.View
import com.melodyflow.app.model.Song
import kotlin.collections.ArrayDeque

/**
 * 二级页路由注册表（Phase 2）。
 *
 * 9 类二级页 + text/bg 说明页统一收口到 SecondaryFragment(kind)，
 * 取代旧版白底 Activity（FavoritesActivity 等，已成为不可达但保留）。
 *
 * - [registry]：key → PageSpec（kind / title / sub / icon / data）。
 * - [open]：从资料库 9 瓷砖 / 设置入口触发，启动 SecondaryFragment 并以
 *   源 View（瓷砖）圆心执行 A3 圆形扩散 + A1 涟漪。
 * - [subStack]：多层钻取栈（关注艺人 → 某艺人 → 歌曲详情），栈顶即当前页。
 */
object AppPages {

    /** 页面规格（设计稿 PageSpec） */
    data class PageSpec(
        val key: String,
        val kind: String,
        val title: String,
        val sub: String,
        val icon: String,
        val data: Bundle? = null
    )

    /** 多层钻取栈元素：规格 + 进入圆心（全局屏幕坐标，用于 A3 入栈 / A4 收敛） */
    data class PageState(val spec: PageSpec, val cx: Int, val cy: Int)

    private val registry: MutableMap<String, PageSpec> = LinkedHashMap()

    init {
        register(
            "favorites",
            PageSpec("favorites", "songs", "我的收藏", "你点亮过的每一首歌", "heart",
                Bundle().apply { putString("badge", "收藏") })
        )
        register(
            "playlists",
            PageSpec("playlists", "playlists", "我的歌单", "收藏与自建的歌单", "playlist")
        )
        register(
            "localsongs",
            PageSpec("localsongs", "songs", "本地歌曲", "本机扫描到的音乐文件", "local",
                Bundle().apply { putString("badge", "本地") })
        )
        register(
            "artists",
            PageSpec("artists", "artists", "关注的艺人", "你关注的艺人", "people")
        )
        register(
            "history",
            PageSpec("history", "history", "历史记录", "你的听歌足迹", "clock")
        )
        register(
            "cached",
            PageSpec("cached", "songs", "已缓存", "已下载到本地、可离线收听", "cache",
                Bundle().apply { putString("badge", "缓存") })
        )
        register(
            "downloads",
            PageSpec("downloads", "downloads", "下载管理", "正在下载与已完成", "download")
        )
        register(
            "storage",
            PageSpec("storage", "storage", "存储管理", "缓存与文件占用", "storage")
        )
        register(
            "sources",
            PageSpec("sources", "sources", "音源管理", "实验性功能 · 开放第三方音源聚合", "source")
        )
        // 设置页相关：外观（背景预设）/ 功能说明（text）
        register(
            "bg",
            PageSpec("bg", "bg", "外观", "选择整体背景渐变，立即生效", "source")
        )
        register(
            "features",
            PageSpec("features", "text", "功能特性", "悠音流能为你做什么", "star")
        )
    }

    private fun register(key: String, spec: PageSpec) {
        registry[key] = spec
    }

    fun getSpec(key: String): PageSpec? = registry[key]

    /** 多层钻取栈（全局唯一，因 SecondaryFragment 单例常驻） */
    val subStack: ArrayDeque<PageState> = ArrayDeque()

    // ===================== 入口 =====================

    fun open(key: String, originView: View) {
        val spec = registry[key] ?: run {
            Log.w("AppPages", "unknown page key: $key")
            return
        }
        open(spec, originView)
    }

    fun open(spec: PageSpec, originView: View) {
        // 空白壳阶段：v13 前端尚未重建，二级页路由降级为 no-op。
        // 重建后由 MainActivity.openSecondary(spec, originView) 恢复（A3 圆形扩散 + A1 涟漪）。
    }

    private fun resolveActivity(ctx: Context?): Activity? {
        var c: Context? = ctx
        while (c != null) {
            if (c is Activity) return c
            c = (c as? ContextWrapper)?.baseContext
        }
        return null
    }

    // ===================== 钻取规格构造 =====================

    /** 关注艺人 → 歌曲详情（A3 入栈）。
     *
     * 红线：原 [SampleData.artistSongs] 返回"陈奕迅的热门单曲"等假名 → 改为
     * 真实 Meting 搜索（兜底空态）。结果直接通过 Bundle 传给 SecondaryFragment.bindSongs()
     * （已存在 fromBundle 分支优先于 loadXxx 名种真实数据源）。
     */
    fun artistSongsSpec(artistName: String, realSongs: List<Song> = emptyList()): PageSpec {
        return PageSpec(
            key = "artist_$artistName",
            kind = "songs",
            title = artistName,
            sub = "艺人热门",
            icon = "bars",
            data = Bundle().apply {
                putParcelableArrayList("songs", ArrayList(realSongs))
            }
        )
    }

    /** 歌单 → 歌曲详情（A3 入栈）。
     *
     * 红线：原 [SampleData.playlistSongs] 返回"清晨·曲目1"等假名 → 改为外部传入
     * 真实歌单歌曲列表；调用方通常来自主理人/各资料库二级页传真列表，调用前应保证
     * 真数据已备；未传则空态 Toast。
     */
    fun playlistSongsSpec(name: String, realSongs: List<Song> = emptyList()): PageSpec {
        return PageSpec(
            key = "pl_$name",
            kind = "songs",
            title = name,
            sub = "歌单",
            icon = "bars",
            data = Bundle().apply {
                putParcelableArrayList("songs", ArrayList(realSongs))
            }
        )
    }

    // ponytail: 我的歌单点击行专用——只带 名字+server+id，不传歌曲数组（避免大歌单 Parcel 超限闪退）。
    // 详情页自己异步拉歌单逐条渲染，进页面秒开不等待。
    fun playlistSongsSpec(name: String, server: String, id: String): PageSpec = PageSpec(
        key = "pl_$name",
        kind = "songs",
        title = name,
        sub = "歌单",
        icon = "bars",
        data = Bundle().apply {
            putString("playlistServer", server)
            putString("playlistId", id)
        }
    )
}
