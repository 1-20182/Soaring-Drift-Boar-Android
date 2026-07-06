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

    fun search(query: String) {
        if (query.isBlank()) return
        _state.update { it.copy(query = query, isLoading = true, error = null) }
        historyManager.addQuery(query)

        viewModelScope.launch {
            try {
                // ponytail: 并行搜索网易云+QQ音乐，合并结果确保总能有内容
                val neteaseDeferred = async { repository.search(query, com.melodyflow.app.model.MusicSource.NETEASE) }
                val qqDeferred = async { repository.search(query, com.melodyflow.app.model.MusicSource.QQ) }
                val neteaseSongs = (neteaseDeferred.await() as? ApiResult.Success)?.data ?: emptyList()
                val qqSongs = (qqDeferred.await() as? ApiResult.Success)?.data ?: emptyList()
                val songs = neteaseSongs + qqSongs
                val artists = songs.groupBy { it.artist.lowercase() }
                    .mapNotNull { (_, group) -> group.firstOrNull { it.artist.isNotBlank() } }
                val albums = songs.groupBy { it.album.lowercase() }
                    .mapNotNull { (_, group) -> group.firstOrNull { it.album.isNotBlank() } }
                _state.update {
                    it.copy(
                        results = songs,
                        artistResults = artists,
                        albumResults = albums,
                        isLoading = false,
                        error = null
                    )
                }
                Logger.d(TAG, "search '$query' -> songs=${songs.size} (netease=${neteaseSongs.size}, qq=${qqSongs.size})")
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
