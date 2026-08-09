package com.melodyflow.app.ui

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.SongAdapter
import com.melodyflow.app.data.CacheManager
import com.melodyflow.app.data.SilentCacheManager
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.launch

class SongListActivity : AppCompatActivity() {

    private lateinit var rvSongs: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var songAdapter: SongAdapter
    private val currentSongs = mutableListOf<Song>()

    private val downloadingSongIds = mutableSetOf<String>()

    private val repository by lazy {
        (application as MelodyFlowApp).repository
    }

    private val cacheManager by lazy {
        CacheManager.getInstance(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Use proper activity_song_list layout instead of reusing fragment_search
        setContentView(R.layout.activity_song_list)

        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)

        val chartName = intent.getStringExtra("chart_name") ?: ""
        val chartId = intent.getStringExtra("chart_id") ?: ""
        val chartServer = intent.getStringExtra("chart_server") ?: ""
        val isPlaylist = intent.getBooleanExtra("is_playlist", false)
        // V22: 歌手/专辑模式
        val artistQuery = intent.getStringExtra("artist_query") ?: ""
        val albumQuery = intent.getStringExtra("album_query") ?: ""
        val loadMode = intent.getStringExtra("load_mode") ?: "chart" // "chart" | "artist" | "album"

        // Set toolbar title
        try {
            val toolbar: com.google.android.material.appbar.MaterialToolbar = findViewById(R.id.toolbar)
            toolbar.title = when (loadMode) {
                "artist" -> artistQuery.ifEmpty { "歌手歌曲" }
                "album" -> albumQuery.ifEmpty { "专辑歌曲" }
                else -> chartName.ifEmpty { "歌曲列表" }
            }
            toolbar.setNavigationOnClickListener { finish() }
        } catch (e: Exception) {
            // Toolbar may not exist in layout
        }

        rvSongs = findViewById(R.id.rvSongs)
        progressBar = findViewById(R.id.progressBar)
        tvEmpty = findViewById(R.id.tvEmpty)

        // Use two-column layout in landscape
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        rvSongs.layoutManager = if (isLandscape) {
            GridLayoutManager(this, 2)
        } else {
            LinearLayoutManager(this)
        }
        rvSongs.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()

        songAdapter = SongAdapter(
            onItemClick = { song, position -> playSong(song, position) },
            onFavoriteClick = { song, isFavorite ->
                toggleFavorite(song, isFavorite)
            },
            onCacheClick = { song ->
                cacheSong(song)
            }
        )
        rvSongs.adapter = songAdapter

        // V22: 根据模式加载不同数据源
        when (loadMode) {
            "artist" -> loadArtistSongs(artistQuery)
            "album" -> loadAlbumSongs(albumQuery)
            else -> if (isPlaylist) loadPlaylistSongs(chartServer, chartId) else loadChartSongs(chartServer, chartId)
        }

        // ponytail: mini 播放器——Helper 内部自管生命周期（onResume 更新 / onDestroy 释放）
        com.melodyflow.app.util.MiniPlayerHelper.attach(this)
    }

    override fun onResume() {
        super.onResume()
        com.melodyflow.app.util.BackgroundManager.applyIfPending(this)
        refreshCacheState()
    }

    // V22: 歌手歌曲 — 通过 searchArtist 加载
    private fun loadArtistSongs(query: String) {
        if (query.isBlank()) { showEmptyState("无歌手信息"); return }
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        rvSongs.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val result = repository.searchArtist(query)
                val songs = if (result is com.melodyflow.app.data.ApiResult.Success) result.data else emptyList()
                progressBar.visibility = View.GONE
                if (songs.isEmpty()) {
                    showEmptyState("未找到该歌手的歌曲")
                } else {
                    currentSongs.clear()
                    currentSongs.addAll(songs)
                    songAdapter.submitList(songs)
                    rvSongs.visibility = View.VISIBLE
                    tvEmpty.visibility = View.GONE
                }
            } catch (e: Exception) {
                progressBar.visibility = View.GONE
                showEmptyState(getString(R.string.error_network))
            }
        }
    }

    // V22: 专辑歌曲 — 通过 searchAlbum 加载
    private fun loadAlbumSongs(query: String) {
        if (query.isBlank()) { showEmptyState("无专辑信息"); return }
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        rvSongs.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val result = repository.searchAlbum(query)
                val songs = if (result is com.melodyflow.app.data.ApiResult.Success) result.data else emptyList()
                progressBar.visibility = View.GONE
                if (songs.isEmpty()) {
                    showEmptyState("未找到该专辑的歌曲")
                } else {
                    currentSongs.clear()
                    currentSongs.addAll(songs)
                    songAdapter.submitList(songs)
                    rvSongs.visibility = View.VISIBLE
                    tvEmpty.visibility = View.GONE
                }
            } catch (e: Exception) {
                progressBar.visibility = View.GONE
                showEmptyState(getString(R.string.error_network))
            }
        }
    }

    private fun loadChartSongs(server: String, id: String) {
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        rvSongs.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val songs = repository.getChart(server, id)
                progressBar.visibility = View.GONE

                if (songs.isEmpty()) {
                    showEmptyState("暂无歌曲数据")
                } else {
                    currentSongs.clear()
                    currentSongs.addAll(songs)
                    songAdapter.submitList(songs)
                    rvSongs.visibility = View.VISIBLE
                    tvEmpty.visibility = View.GONE
                }
            } catch (e: Exception) {
                progressBar.visibility = View.GONE
                showEmptyState(getString(R.string.error_network))
            }
        }
    }

    // ponytail: 用户歌单需要带 Cookie 调用 163api，而非无 Cookie 的 Meting API
    private fun loadPlaylistSongs(server: String, id: String) {
        android.util.Log.i("SongListActivity", "loadPlaylistSongs: server=$server id=$id")
        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        rvSongs.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val result = repository.getPlaylistTracksWithAuth(server, id)
                val songs = when (result) {
                    is com.melodyflow.app.data.ApiResult.Success -> {
                        android.util.Log.i("SongListActivity", "loadPlaylistSongs: got ${result.data.size} songs")
                        result.data
                    }
                    is com.melodyflow.app.data.ApiResult.Error -> {
                        android.util.Log.e("SongListActivity", "loadPlaylistSongs: API error", result.exception)
                        emptyList()
                    }
                    else -> {
                        android.util.Log.w("SongListActivity", "loadPlaylistSongs: unknown result type")
                        emptyList()
                    }
                }
                progressBar.visibility = View.GONE

                if (songs.isEmpty()) {
                    showEmptyState("暂无歌曲数据")
                } else {
                    currentSongs.clear()
                    currentSongs.addAll(songs)
                    songAdapter.submitList(songs)
                    rvSongs.visibility = View.VISIBLE
                    tvEmpty.visibility = View.GONE
                }
            } catch (e: Exception) {
                android.util.Log.e("SongListActivity", "loadPlaylistSongs: exception", e)
                progressBar.visibility = View.GONE
                showEmptyState(getString(R.string.error_network))
            }
        }
    }

    private fun showEmptyState(message: String) {
        tvEmpty.text = message
        tvEmpty.visibility = View.VISIBLE
        rvSongs.visibility = View.GONE
    }

    private fun playSong(song: Song, position: Int) {
        (application as MelodyFlowApp).repository.setPendingPlaylist(currentSongs.toList())
        val playerIntent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", position)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(playerIntent)
    }

    private fun toggleFavorite(song: Song, isFavorite: Boolean) {
        lifecycleScope.launch {
            if (isFavorite) {
                repository.addFavorite(song)
            } else {
                repository.removeFavorite(song.id)
            }
        }
    }

    private fun cacheSong(song: Song) {
        downloadingSongIds.add(song.id)
        songAdapter.setDownloading(downloadingSongIds.toSet())

        lifecycleScope.launch {
            try {
                // 使用静默缓存，不弹弹窗
                val rootView = findViewById<View>(android.R.id.content)
                SilentCacheManager.cacheSong(
                    context = this@SongListActivity,
                    song = song,
                    rootView = rootView
                )
            } catch (e: Exception) {
                android.util.Log.e("SongListActivity", "cache song failed", e)
            } finally {
                downloadingSongIds.remove(song.id)
                refreshCacheState()
            }
        }
    }

    private var cachedSongsJob: kotlinx.coroutines.Job? = null

    private fun refreshCacheState() {
        cachedSongsJob?.cancel()
        cachedSongsJob = lifecycleScope.launch {
            val cachedSongsFlow = cacheManager.getCachedSongs()
            cachedSongsFlow.collect { list ->
                val ids = list.map { it.songId }.toSet()
                songAdapter.setCached(ids)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cachedSongsJob?.cancel()
    }
}
