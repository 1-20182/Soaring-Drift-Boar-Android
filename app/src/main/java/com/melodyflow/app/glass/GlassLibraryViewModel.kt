package com.melodyflow.app.glass

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.LibraryStatsCache
import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Glass Music 2.0 · 收藏 / 播放历史状态层（搜索、我喜欢、播放历史三页共用）。
 *
 * 独立于 [GlassHomeViewModel]：搜索与历史页只需要"收藏集合 + 历史列表"，
 * 不应顺带触发首页的推荐网络拉取，故单列一个只读本地库的 ViewModel。
 */
class GlassLibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val repository get() = getApplication<MelodyFlowApp>().repository

    private val _favorites = MutableStateFlow<List<Song>>(emptyList())
    val favorites = _favorites.asStateFlow()

    private val _history = MutableStateFlow<List<Song>>(emptyList())
    val history = _history.asStateFlow()

    private val _favoriteIds = MutableStateFlow<Set<String>>(emptySet())
    val favoriteIds = _favoriteIds.asStateFlow()

    /** 首帧读库期间为 true；与"空收藏/空历史"严格区分，避免闪一次空态。 */
    var loading by mutableStateOf(true); private set

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val favs = runCatching { repository.getAllFavoritesDirect() }.getOrNull()
            val hist = runCatching { repository.getHistoryOnce() }.getOrNull()
            if (favs != null) {
                _favorites.value = favs.map { it.toSong() }
                _favoriteIds.value = favs.map { it.id }.toSet()
                LibraryStatsCache.setFavoriteCount(favs.size)
            }
            if (hist != null) _history.value = hist.map { it.toSong() }
            loading = false
        }
    }

    /** 行内心形：切换收藏后立即重读，保证心形态与计数同步。 */
    fun toggleFavorite(song: Song) {
        viewModelScope.launch {
            val fav = runCatching { repository.isFavoriteSync(song.id) }.getOrDefault(false)
            runCatching { if (fav) repository.removeFavorite(song.id) else repository.addFavorite(song) }
            refresh()
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            runCatching { repository.clearHistory() }
            refresh()
        }
    }
}

/** [FavoriteEntity] → 可播放 [Song]（字段同构；收藏表无时长，时长列由调用方降级）。 */
private fun FavoriteEntity.toSong(): Song = Song(
    id = id, name = name, artist = artist, album = album,
    pic = pic, url = url, source = source, vid = vid, mid = mid
)

/** [HistoryEntity] → 可播放 [Song]（字段同构；历史表无时长，时长列由调用方降级）。 */
private fun HistoryEntity.toSong(): Song = Song(
    id = id, name = name, artist = artist, album = album,
    pic = pic, url = url, source = source, vid = vid, mid = mid
)
