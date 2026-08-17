package com.melodyflow.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 轻量下载进度总线：DownloadManagerActivity 与「缓存当前歌曲」动作共享同一份
 * 「进行中下载」状态。CacheManager.cacheSong 的 progressCallback 把进度写到这里，
 * DownloadManagerActivity 订阅后渲染进度环。进程被杀后自然清空（非持久需求）。
 */
data class ActiveDownload(
    val songId: String,
    val title: String,
    val artist: String,
    val progress: Int // 0..100
)

object DownloadProgressBus {
    private val _active = MutableStateFlow<Map<String, ActiveDownload>>(emptyMap())
    val active: StateFlow<Map<String, ActiveDownload>> = _active.asStateFlow()

    fun start(songId: String, title: String, artist: String) {
        val map = _active.value.toMutableMap()
        map[songId] = ActiveDownload(songId, title, artist, 0)
        _active.value = map
    }

    fun update(songId: String, progress: Int) {
        val cur = _active.value[songId] ?: return
        val map = _active.value.toMutableMap()
        map[songId] = cur.copy(progress = progress.coerceIn(0, 100))
        _active.value = map
    }

    fun finish(songId: String) {
        val map = _active.value.toMutableMap()
        map.remove(songId)
        _active.value = map
    }
}
