package com.melodyflow.app.plugin

import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.Song

/**
 * Meting 封装插件（路线3 的一部分，也是路线2 自定义源的实现底座）。
 *
 * 委托式：直接复用 MusicRepository 已验证的 meting 检索/播放管线
 * （含多镜像并发、meting 兜底、跨源回退），不在本文件再造 HTTP 轮子。
 *
 * 天花板：目前绑定到一个既有 [MusicSource]。要承接真正的独立自定义服务器，
 * 需在 MusicRepository 增加按任意 server 字符串检索/取址的只增网关
 * （升级路径见 PluginManager，后续阶段落地）。
 */
class MetingPlugin(
    private val repo: MusicRepository,
    override val id: String,
    override val name: String,
    private val source: MusicSource
) : MusicPlugin {

    override suspend fun search(keyword: String): List<Song> {
        val r = repo.search(keyword, source)
        return (r as? ApiResult.Success)?.data ?: emptyList()
    }

    override suspend fun getPlayUrl(song: Song): String? =
        repo.getSongUrl(song.id, source, song.mid)

    override suspend fun getLyric(song: Song): String? =
        repo.getLyrics(song.id, source, song.lrc, song.mid, song.name, song.artist)

    override suspend fun getPlaylist(playlistId: String): List<Song> =
        repo.getPlaylist(playlistId, source)
}