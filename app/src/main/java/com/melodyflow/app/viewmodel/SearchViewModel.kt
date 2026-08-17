package com.melodyflow.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.CacheManager
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.Logger
import com.melodyflow.app.util.SearchHistoryManager
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class SearchState(
    val query: String = "",
    val results: List<Song> = emptyList(),
    val artistResults: List<Song> = emptyList(),
    val albumResults: List<Song> = emptyList(),
    val hotSearch: List<Chart> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val cachedSongIds: Set<String> = emptySet(),
    val downloadingIds: Set<String> = emptySet()
)

class SearchViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as MelodyFlowApp).repository
    private val cacheManager = CacheManager.getInstance(application)
    private val historyManager = SearchHistoryManager(application)

    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state.asStateFlow()

    init {
        loadHistory()
        loadCachedIds()
        loadHotSearch()
    }

    fun search(query: String, kugouOnly: Boolean = false) {
        if (query.isBlank()) return
        _state.update { it.copy(query = query, isLoading = true, error = null) }
        historyManager.addQuery(query)

        viewModelScope.launch {
            try {
                if (kugouOnly) {
                    // ponytail: 仅酷狗模式——只搜酷狗，不跨源聚合
                    val kugouDeferred = async { repository.search(query, com.melodyflow.app.model.MusicSource.KUGOU) }
                    val kugouSongs = (kugouDeferred.await() as? ApiResult.Success)?.data ?: emptyList()
                    _state.update {
                        it.copy(
                            results = kugouSongs,
                            artistResults = emptyList(),
                            albumResults = emptyList(),
                            isLoading = false,
                            error = null
                        )
                    }
                    Logger.d(TAG, "search(kugouOnly) '$query' -> songs=${kugouSongs.size}")
                    return@launch
                }

                // ponytail: 三源并行跨源搜索（网易云/QQ/酷狗），合并歌曲+歌手+专辑结果
                val neteaseDeferred = async { repository.search(query, com.melodyflow.app.model.MusicSource.NETEASE) }
                val qqDeferred = async { repository.search(query, com.melodyflow.app.model.MusicSource.QQ) }
                val kugouDeferred = async { repository.search(query, com.melodyflow.app.model.MusicSource.KUGOU) }
                val artistNeteaseDeferred = async { repository.searchArtist(query, com.melodyflow.app.model.MusicSource.NETEASE) }
                val artistQqDeferred = async { repository.searchArtist(query, com.melodyflow.app.model.MusicSource.QQ) }
                val albumNeteaseDeferred = async { repository.searchAlbum(query, com.melodyflow.app.model.MusicSource.NETEASE) }
                val albumQqDeferred = async { repository.searchAlbum(query, com.melodyflow.app.model.MusicSource.QQ) }

                val neteaseResult = neteaseDeferred.await()
                val qqResult = qqDeferred.await()
                val kugouResult = kugouDeferred.await()
                // ponytail: 错误反馈质量——三源任一失败即记 flag；若最终全空，UI 显示"网络错误"
                // 而非误报"未找到相关歌曲"（断网/服务不可达时结果为空但语义不同）
                val anySourceFailed = neteaseResult is ApiResult.Error || qqResult is ApiResult.Error || kugouResult is ApiResult.Error
                val neteaseSongs = (neteaseResult as? ApiResult.Success)?.data ?: emptyList()
                val qqSongs = (qqResult as? ApiResult.Success)?.data ?: emptyList()
                val kugouSongs = (kugouResult as? ApiResult.Success)?.data ?: emptyList()
                // ponytail: 跨源聚合——不去重，三源结果全部展示，UI 用 source 标签区分平台。
                // 用户明确要求"看到跨源匹配"：同一首歌在网易/QQ/酷狗各显示一条，让用户自选播放源。
                // 天花板：同歌名多版本会重复展示（这正是用户想要的"跨源"可见性）；
                // 升级路径：若未来要折叠，可按 normalizeTitle+artist 分组并提供"多源"徽标。
                val songs = neteaseSongs + qqSongs + kugouSongs
                // ponytail: debug 日志——查看三源结果分布（不去重）
                val sourceDist = songs.groupingBy { it.source }.eachCount()
                Logger.d(TAG, "cross-source result: total=${songs.size}, bySource=$sourceDist")

                // 歌手：专用搜索优先，fallback 到歌曲 groupBy
                val artistResults = (
                    ((artistNeteaseDeferred.await() as? ApiResult.Success)?.data ?: emptyList()) +
                    ((artistQqDeferred.await() as? ApiResult.Success)?.data ?: emptyList())
                ).takeIf { it.isNotEmpty() }
                    ?: songs.groupBy { it.artist.lowercase() }
                        .mapNotNull { (_, group) -> group.firstOrNull { it.artist.isNotBlank() } }

                // 专辑：专用搜索优先，fallback 到歌曲 groupBy
                val albumResults = (
                    ((albumNeteaseDeferred.await() as? ApiResult.Success)?.data ?: emptyList()) +
                    ((albumQqDeferred.await() as? ApiResult.Success)?.data ?: emptyList())
                ).takeIf { it.isNotEmpty() }
                    ?: songs.groupBy { it.album.lowercase() }
                        .mapNotNull { (_, group) -> group.firstOrNull { it.album.isNotBlank() } }

                _state.update {
                    it.copy(
                        results = songs,
                        artistResults = artistResults,
                        albumResults = albumResults,
                        isLoading = false,
                        // ponytail: 全空且任一源失败 → 报网络错误；全空但无失败 → 真无结果
                        error = if (songs.isEmpty() && anySourceFailed) "网络错误" else null
                    )
                }
                Logger.d(TAG, "search '$query' -> songs=${songs.size} (netease=${neteaseSongs.size}, qq=${qqSongs.size}, kugou=${kugouSongs.size}), artists=${artistResults.size}, albums=${albumResults.size}")
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message, isLoading = false) }
                Logger.e(TAG, "search failed: ${e.message}", e)
            }
        }
    }

    fun loadHistory() {
        _state.update { it.copy(searchHistory = historyManager.getHistory()) }
    }

    fun removeHistoryItem(query: String) {
        historyManager.removeQuery(query)
        loadHistory()
    }

    fun clearHistory() {
        historyManager.clearHistory()
        loadHistory()
    }

    private fun loadHotSearch() {
        viewModelScope.launch {
            try {
                val charts = repository.getCharts()
                _state.update { it.copy(hotSearch = charts) }
                Logger.d(TAG, "loadHotSearch -> ${charts.size}")
            } catch (e: Exception) {
                Logger.e(TAG, "loadHotSearch failed: ${e.message}", e)
            }
        }
    }

    private fun loadCachedIds() {
        viewModelScope.launch {
            cacheManager.getCachedSongs().collect { list ->
                _state.update { it.copy(cachedSongIds = list.map { e -> e.songId }.toSet()) }
            }
        }
    }

    companion object {
        private const val TAG = "SearchViewModel"
    }
}
