package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.PlaylistCardAdapter
import com.melodyflow.app.db.PlaylistEntity
import com.melodyflow.app.util.MiniPlayerHelper
import kotlinx.coroutines.launch

class MyPlaylistsActivity : AppCompatActivity() {

    private val repository by lazy { (application as MelodyFlowApp).repository }
    private val playlistRepository by lazy { (application as MelodyFlowApp).customPlaylistRepository }
    private lateinit var adapter: PlaylistCardAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_my_playlists)
        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        val rv = findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvPlaylists)
        rv.layoutManager = GridLayoutManager(this, 2)
        rv.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()
        adapter = PlaylistCardAdapter(
            onItemClick = { openPlaylist(it) },
            onMoreClick = { showPlaylistMenu(it) }
        )
        rv.adapter = adapter

        findViewById<com.google.android.material.floatingactionbutton.FloatingActionButton>(R.id.fabAdd)
            .setOnClickListener { showCreateDialog() }

        observePlaylists()
        MiniPlayerHelper.attach(this)
    }

    private fun observePlaylists() {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                playlistRepository.getPlaylists().collect { list ->
                    adapter.submitList(list)
                    findViewById<View>(R.id.tvEmpty).visibility =
                        if (list.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }

    private fun openPlaylist(playlist: PlaylistEntity) {
        startActivity(
            Intent(this, CustomPlaylistDetailActivity::class.java)
                .putExtra("playlist_id", playlist.id)
                .putExtra("playlist_name", playlist.name)
        )
    }

    private fun showCreateDialog() {
        val input = com.google.android.material.textfield.TextInputEditText(this)
        input.hint = "歌单名称"
        MaterialAlertDialogBuilder(this)
            .setTitle("新建歌单")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isBlank()) {
                    Toast.makeText(this, "名字不能为空哦~", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    // 重名校验：同名歌单会破坏首页主题歌单按名复用的假设，创建前拦截
                    if (playlistRepository.isNameTaken(name)) {
                        Toast.makeText(this@MyPlaylistsActivity, "此名字已经重复，换一个吧~", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val id = playlistRepository.createPlaylist(name)
                    openPlaylist(PlaylistEntity(id = id, name = name))
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showPlaylistMenu(playlist: PlaylistEntity) {
        val items = arrayOf("重命名", "删除歌单")
        MaterialAlertDialogBuilder(this)
            .setTitle(playlist.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showRenameDialog(playlist)
                    1 -> confirmDelete(playlist)
                }
            }
            .show()
    }

    private fun showRenameDialog(playlist: PlaylistEntity) {
        val input = com.google.android.material.textfield.TextInputEditText(this)
        input.hint = "歌单名称"
        input.setText(playlist.name)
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
                    if (playlistRepository.isNameTaken(name, excludeId = playlist.id)) {
                        Toast.makeText(this@MyPlaylistsActivity, "此名字已经重复，换一个吧~", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    playlistRepository.renamePlaylist(playlist.id, name)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDelete(playlist: PlaylistEntity) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除歌单")
            .setMessage("确定要删除「${playlist.name}」吗？歌单里的歌曲不会被删除。")
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    playlistRepository.deletePlaylist(playlist.id)
                    Toast.makeText(this@MyPlaylistsActivity, "歌单已删除", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}