package com.melodyflow.app.plugin

import com.melodyflow.app.model.Song

/**
 * 音源插件契约（插件化·路线3 规格化）。
 *
 * 统一所有音源的四项能力，作为：
 * - 内置源（网易云 / QQ 音乐）的 meting 封装
 * - 用户自定义音源（路线2，填一个 meting 端点即成为独立可切换源）
 * - 落雪式 JS 插件（路线1，运行时加载 .js 暴露同名方法）
 * 的统一载体。
 *
 * 只增不改：本契约是新增的独立层，绝不碰 MusicRepository 已验证的
 * 直连 + meting 兜底 + 跨源回退主链路；落地时各插件复用既有能力。
 */
interface MusicPlugin {
    /** 唯一标识：URL 安全、可作持久化键 / 缓存键 / UI 选中键 */
    val id: String
    /** 展示名（音源管理 / 选择器） */
    val name: String

    /** 搜索歌曲 */
    suspend fun search(keyword: String): List<Song>

    /** 取可播放音频 URL（可能返回 302 详情 URL 字符串，MediaPlayer 原生处理重定向） */
    suspend fun getPlayUrl(song: Song): String?

    /** 歌词（LRC 文本）；不支持返回 "" */
    suspend fun getLyric(song: Song): String?

    /** 歌单（id → 歌曲列表）；不支持返回 emptyList */
    suspend fun getPlaylist(playlistId: String): List<Song>
}

/**
 * 插件注册表（单例）。内置源在 App 启动时注册，自定义/JS 插件运行时可增删。
 */
object PluginRegistry {
    private val plugins = java.util.concurrent.CopyOnWriteArrayList<MusicPlugin>()

    fun register(plugin: MusicPlugin) {
        // 幂等：同 id 注册时用新实例替换
        plugins.removeAll { it.id == plugin.id }
        plugins.add(plugin)
    }

    fun unregister(id: String) {
        plugins.removeAll { it.id == id }
    }

    fun byId(id: String): MusicPlugin? = plugins.firstOrNull { it.id == id }

    fun all(): List<MusicPlugin> = plugins.toList()

    fun reset() = plugins.clear()
}