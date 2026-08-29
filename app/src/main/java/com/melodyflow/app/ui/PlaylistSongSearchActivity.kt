package com.melodyflow.app.ui

import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.appbar.MaterialToolbar
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.PlaylistSongSearchAdapter
import com.melodyflow.app.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class PlaylistSongSearchActivity : AppCompatActivity() {

    private val repository by lazy { (application as MelodyFlowApp).repository }
    private val playlistRepository by lazy { (application as MelodyFlowApp).customPlaylistRepository }
    private var playlistId: Long = -1
    private var searchJob: Job? = null
    private lateinit var adapter: PlaylistSongSearchAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlist_song_search)
        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)

        playlistId = intent.getLongExtra("playlist_id", -1)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        val rv = findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvResults)
        rv.layoutManager = LinearLayoutManager(this)
        adapter = PlaylistSongSearchAdapter { song -> addToPlaylist(song) }
        rv.adapter = adapter

        val etSearch = findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etSearch)
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch(etSearch.text?.toString()?.trim().orEmpty())
                true
            } else false
        }
    }

    private fun doSearch(keyword: String) {
        if (keyword.isBlank()) return
        findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvResults).visibility =
            android.view.View.VISIBLE
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            val result = repository.search(keyword)
            val songs = when (result) {
                is com.melodyflow.app.data.ApiResult.Success -> result.data
                else -> emptyList()
            }
            adapter.submitList(songs)
            findViewById<android.widget.TextView>(R.id.tvEmpty).visibility =
                if (songs.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        }
    }

    private fun addToPlaylist(song: Song) {
        lifecycleScope.launch {
            val added = playlistRepository.addSong(playlistId, song)
            Toast.makeText(
                this@PlaylistSongSearchActivity,
                if (added) "已加入歌单" else "已在歌单中",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}