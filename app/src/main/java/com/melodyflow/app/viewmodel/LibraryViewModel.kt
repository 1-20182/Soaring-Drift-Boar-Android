package com.melodyflow.app.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class LibraryState(
    val favorites: List<Song> = emptyList(),
    val recentHistory: List<Song> = emptyList(),
    val localSongs: List<Song> = emptyList(),
    val isScanning: Boolean = false,
    val neteasePlaylists: List<Chart> = emptyList(),
    val qqPlaylists: List<Chart> = emptyList(),
    val isLoggedIn: Boolean = false,
    val isQqLoggedIn: Boolean = false,
    val localSongCount: Int = 0,
    val cacheCount: Int = 0
)

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as MelodyFlowApp).repository
    private val db = com.melodyflow.app.db.MusicDatabase.getInstance(application)

    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    private val neteaseAuthListener: (Boolean) -> Unit = { _ -> refreshNeteaseState() }
    private val qqAuthListener: (Boolean) -> Unit = { _ -> refreshQqState() }

    init {
        loadFavorites()
        loadHistory()
        loadLocalSongCount()
        loadCacheCount()
        refreshNeteaseState()
        refreshQqState()
        NeteaseAuthManager.addListener(neteaseAuthListener)
        QqAuthManager.addListener(qqAuthListener)
    }

    override fun onCleared() {
        super.onCleared()
        NeteaseAuthManager.removeListener(neteaseAuthListener)
        QqAuthManager.removeListener(qqAuthListener)
    }

    private fun loadFavorites() {
        viewModelScope.launch {
            repository.getFavorites().collect { list ->
                _state.update {
                    it.copy(favorites = list.map { entity ->
                        Song(id = entity.id, name = entity.name, artist = entity.artist,
                            album = entity.album, pic = entity.pic, url = entity.url)
                    })
                }
            }
        }
    }

    private fun loadHistory() {
        viewModelScope.launch {
            repository.getHistory().collect { list ->
                _state.update {
                    it.copy(recentHistory = list.map { entity ->
                        Song(id = entity.id, name = entity.name, artist = entity.artist,
                            album = entity.album, pic = entity.pic, url = entity.url)
                    })
                }
            }
        }
    }

    private fun loadLocalSongCount() {
        viewModelScope.launch {
            db.localSongDao().getAll().collect { list ->
                _state.update { it.copy(localSongCount = list.size, localSongs = list.map { entity ->
                    Song(id = entity.filePath, name = entity.title, artist = entity.artist,
                        album = entity.album, pic = "", duration = entity.duration, source = "local")
                }) }
            }
        }
    }

    private fun loadCacheCount() {
        viewModelScope.launch {
            val count = db.cacheDao().getCount()
            _state.update { it.copy(cacheCount = count) }
        }
    }

    fun refreshNeteaseState() {
        val loggedIn = NeteaseAuthManager.isLoggedIn()
        _state.update { it.copy(isLoggedIn = loggedIn) }
        if (loggedIn) loadNeteasePlaylists() else _state.update { it.copy(neteasePlaylists = emptyList()) }
    }

    fun refreshQqState() {
        val loggedIn = QqAuthManager.isLoggedIn()
        _state.update { it.copy(isQqLoggedIn = loggedIn) }
        if (loggedIn) loadQqPlaylists() else _state.update { it.copy(qqPlaylists = emptyList()) }
    }

    private fun loadNeteasePlaylists() {
        val uid = NeteaseAuthManager.getUid()
        val cookie = NeteaseAuthManager.getCookie()
        android.util.Log.i(TAG, "loadNeteasePlaylists: uid=$uid cookieLen=${cookie.length} cookiePreview=${cookie.take(60)}")
        if (uid == 0L) {
            android.util.Log.w(TAG, "loadNeteasePlaylists: uid=0, cannot fetch playlists")
            return
        }
        viewModelScope.launch {
            try {
                val result = repository.getUserPlaylists(uid)
                val playlists = when (result) {
                    is com.melodyflow.app.data.ApiResult.Success -> {
                        android.util.Log.i(TAG, "loadNeteasePlaylists: got ${result.data.size} playlists")
                        result.data
                    }
                    is com.melodyflow.app.data.ApiResult.Error -> {
                        android.util.Log.e(TAG, "loadNeteasePlaylists: API error", result.exception)
                        emptyList()
                    }
                    else -> emptyList()
                }
                _state.update { it.copy(neteasePlaylists = playlists) }
            } catch (e: Exception) {
                Log.e(TAG, "loadNeteasePlaylists failed", e)
            }
        }
    }

    private fun loadQqPlaylists() {
        viewModelScope.launch {
            try {
                android.util.Log.i(TAG, "loadQqPlaylists: start, isLoggedIn=${QqAuthManager.isLoggedIn()}")
                val result = repository.getQqUserPlaylists()
                val playlists = when (result) {
                    is com.melodyflow.app.data.ApiResult.Success -> {
                        android.util.Log.i(TAG, "loadQqPlaylists: got ${result.data.size} playlists")
                        result.data
                    }
                    is com.melodyflow.app.data.ApiResult.Error -> {
                        android.util.Log.e(TAG, "loadQqPlaylists: API error", result.exception)
                        emptyList()
                    }
                    else -> emptyList()
                }
                _state.update { it.copy(qqPlaylists = playlists) }
            } catch (e: Exception) {
                Log.e(TAG, "loadQqPlaylists failed", e)
            }
        }
    }

    fun syncNetease() {
        viewModelScope.launch {
            try {
                // ponytail: 不再同步网易云喜欢到 FavoriteEntity，只同步历史记录
                val histCount = repository.syncNeteaseHistory()
                loadCacheCount()
                _syncResult.emit(Pair(0, histCount))
            } catch (e: Exception) {
                Log.e(TAG, "syncNetease failed", e)
                _syncResult.emit(Pair(0, 0))
            }
        }
    }

    private val _syncResult = MutableSharedFlow<Pair<Int, Int>>()
    val syncResult: SharedFlow<Pair<Int, Int>> = _syncResult.asSharedFlow()

    fun updateLocalSongs(songs: List<Song>) {
        _state.update { it.copy(localSongs = songs, localSongCount = songs.size) }
    }

    fun setScanning(scanning: Boolean) {
        _state.update { it.copy(isScanning = scanning) }
    }

    companion object {
        private const val TAG = "LibraryViewModel"
    }
}
