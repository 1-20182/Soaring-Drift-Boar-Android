package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.SongAdapter
import com.melodyflow.app.data.SilentCacheManager
import com.melodyflow.app.db.PlaylistSongEntity
import com.melodyflow.app.model.Song
import com.melodyflow.app.anim.MfPageTransitions
import com.melodyflow.app.ui.anim.LgaTransitionController
import com.melodyflow.app.util.MiniPlayerHelper
import kotlinx.coroutines.launch

class CustomPlaylistDetailActivity : AppCompatActivity() {

    private val repository by lazy { (application as MelodyFlowApp).repository }
    private val customPlaylistRepository by lazy { (application as MelodyFlowApp).customPlaylistRepository }
    private lateinit var rvSongs: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var songAdapter: SongAdapter
    private val currentSongs = mutableListOf<Song>()
    private val entities = mutableListOf<PlaylistSongEntity>()
    private var playlistId: Long = -1
    private var playlistName: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_song_list)
        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)

        playlistId = intent.getLongExtra("playlist_id", -1)
        playlistName = intent.getStringExtra("playlist_name") ?: "歌单"

        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = playlistName
            setNavigationOnClickListener { finish() }
            inflateMenu(R.menu.menu_playlist_detail)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_add_song -> { showAddSongPicker(); true }
                    R.id.action_rename -> { showRenameDialog(); true }
                    R.id.action_delete -> { confirmDelete(); true }
                    else -> false
                }
            }
        }

        rvSongs = findViewById(R.id.rvSongs)
        rvSongs.layoutManager = LinearLayoutManager(this)
        rvSongs.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()
        tvEmpty = findViewById(R.id.tvEmpty)

        songAdapter = SongAdapter(
            onItemClick = { song, position -> playSong(song, position, null) },
            onItemViewClick = { song, position, cover ->
                playSong(song, position, cover)
            },
            onCacheClick = { song ->
                lifecycleScope.launch { SilentCacheManager.cacheSong(this@CustomPlaylistDetailActivity, song, findViewById(android.R.id.content)) }
            },
            showCacheIndicator = false
        )
        rvSongs.adapter = songAdapter

        setupDragAndSwipe()
        observeSongs()
        MiniPlayerHelper.attach(this)
    }

    override fun onResume() {
        super.onResume()
        com.melodyflow.app.util.BackgroundManager.applyIfPending(this)
        clearCoverTransitionNames()
    }

    private fun observeSongs() {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                customPlaylistRepository.getPlaylistSongsFlow(playlistId).collect { list ->
                    entities.clear()
                    entities.addAll(list)
                    currentSongs.clear()
                    currentSongs.addAll(list.map { it.toSong() })
                    if (currentSongs.isEmpty()) {
                        tvEmpty.text = "歌单还是空的~\n点右上角 + 添加歌曲吧"
                        tvEmpty.visibility = View.VISIBLE
                        rvSongs.visibility = View.GONE
                    } else {
                        tvEmpty.visibility = View.GONE
                        rvSongs.visibility = View.VISIBLE
                        songAdapter.submitList(currentSongs)
                    }
                }
            }
        }
    }

    private fun playSong(song: Song, position: Int, coverView: View?) {
        if (currentSongs.isEmpty()) return
        repository.setPendingPlaylist(currentSongs.toList())
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", position)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (coverView != null && LgaTransitionController.transitionAnimEnabled(this)) {
            // MD §SHARED ELEMENT：详情里的封面作共享元素，morph 进播放页全屏封面，
            // 绝不在两屏之间"消失再出现"。名字统一用 TRANSITION_NAME_COVER，
            // 与 GlassHomeActivity 锚点、PlayerActivity.coverRingView 完全一致。
            coverView.transitionName = MfPageTransitions.TRANSITION_NAME_COVER
            intent.putExtra(MfPageTransitions.EXTRA_SHARED_ENTER, true)
            try {
                val options = MfPageTransitions.sceneOptions(this, coverView, MfPageTransitions.TRANSITION_NAME_COVER)
                startActivity(intent, options.toBundle())
                return
            } catch (_: Exception) { /* 低版本/异常退化为普通启动 */ }
        }
        startActivity(intent)
    }

    private fun setupDragAndSwipe() {
        val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onMove(
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == to || from < 0 || to < 0 || from >= entities.size || to >= entities.size) return true
                // 同步移动内存列表 + 适配器，拖拽结束再落库
                val entity = entities.removeAt(from)
                entities.add(to, entity)
                val song = currentSongs.removeAt(from)
                currentSongs.add(to, song)
                songAdapter.moveItem(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.bindingAdapterPosition
                if (position < 0 || position >= entities.size) return
                val entity = entities[position]
                lifecycleScope.launch {
                    customPlaylistRepository.removeSong(playlistId, entity)
                    Toast.makeText(this@CustomPlaylistDetailActivity, "已移出歌单", Toast.LENGTH_SHORT).show()
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                songAdapter.commitMove()
                if (entities.size > 1) {
                    lifecycleScope.launch {
                        customPlaylistRepository.reorderSongs(playlistId, entities.toList())
                    }
                }
            }
        })
        helper.attachToRecyclerView(rvSongs)
    }

    private fun showAddSongPicker() {
        val items = arrayOf("从收藏添加", "从播放历史添加", "搜索添加")
        MaterialAlertDialogBuilder(this)
            .setTitle("添加歌曲")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickFromFavorites()
                    1 -> pickFromHistory()
                    2 -> startActivity(
                        Intent(this, PlaylistSongSearchActivity::class.java)
                            .putExtra("playlist_id", playlistId)
                    )
                }
            }
            .show()
    }

    private fun pickFromFavorites() {
        lifecycleScope.launch {
            val favorites = repository.getAllFavoritesDirect()
            if (favorites.isEmpty()) {
                Toast.makeText(this@CustomPlaylistDetailActivity, "还没有收藏歌曲哦~", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val names = favorites.map { it.name }
            val checked = BooleanArray(favorites.size) { false }
            MaterialAlertDialogBuilder(this@CustomPlaylistDetailActivity)
                .setTitle("从收藏添加")
                .setMultiChoiceItems(names.toTypedArray(), checked) { _, _, _ -> }
                .setPositiveButton("添加") { _, _ ->
                    lifecycleScope.launch {
                        var added = 0
                        favorites.forEachIndexed { index, fav ->
                            if (checked[index]) {
                                if (customPlaylistRepository.addSong(playlistId, fav.toSong())) added++
                            }
                        }
                        Toast.makeText(
                            this@CustomPlaylistDetailActivity,
                            if (added > 0) "已添加 $added 首" else "没有新增歌曲",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun pickFromHistory() {
        lifecycleScope.launch {
            val history = repository.getHistoryOnce()
            if (history.isEmpty()) {
                Toast.makeText(this@CustomPlaylistDetailActivity, "还没有播放历史哦~", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val names = history.map { it.name }
            val checked = BooleanArray(history.size) { false }
            MaterialAlertDialogBuilder(this@CustomPlaylistDetailActivity)
                .setTitle("从播放历史添加")
                .setMultiChoiceItems(names.toTypedArray(), checked) { _, _, _ -> }
                .setPositiveButton("添加") { _, _ ->
                    lifecycleScope.launch {
                        var added = 0
                        history.forEachIndexed { index, h ->
                            if (checked[index]) {
                                if (customPlaylistRepository.addSong(playlistId, h.toSong())) added++
                            }
                        }
                        Toast.makeText(
                            this@CustomPlaylistDetailActivity,
                            if (added > 0) "已添加 $added 首" else "没有新增歌曲",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun showRenameDialog() {
        val input = com.google.android.material.textfield.TextInputEditText(this)
        input.hint = "歌单名称"
        input.setText(playlistName)
        MaterialAlertDialogBuilder(this)
            .setTitle("重命名歌单")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isBlank()) {
                    Toast.makeText(this, "名字不能为空哦~", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    if (customPlaylistRepository.isNameTaken(name, excludeId = playlistId)) {
                        Toast.makeText(this@CustomPlaylistDetailActivity, "此名字已经重复，换一个吧~", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    customPlaylistRepository.renamePlaylist(playlistId, name)
                    findViewById<MaterialToolbar>(R.id.toolbar).title = name
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDelete() {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除歌单")
            .setMessage("确定要删除「$playlistName」吗？歌单里的歌曲不会被删除。")
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    customPlaylistRepository.deletePlaylist(playlistId)
                    finish()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun clearCoverTransitionNames() {
        for (i in 0 until rvSongs.childCount) {
            rvSongs.getChildAt(i)?.findViewById<View>(R.id.ivCover)?.transitionName = null
        }
    }
}

private fun com.melodyflow.app.db.PlaylistSongEntity.toSong(): Song = Song(
    id = songId,
    name = songName,
    artist = artist,
    album = album,
    pic = coverUrl,
    source = source,
    mid = mid
)

private fun com.melodyflow.app.db.FavoriteEntity.toSong(): Song = Song(
    id = id,
    name = name,
    artist = artist,
    album = album,
    pic = pic,
    url = url,
    source = source,
    vid = vid,
    mid = mid
)

private fun com.melodyflow.app.db.HistoryEntity.toSong(): Song = Song(
    id = id,
    name = name,
    artist = artist,
    album = album,
    pic = pic,
    url = url,
    source = source,
    vid = vid,
    mid = mid
)