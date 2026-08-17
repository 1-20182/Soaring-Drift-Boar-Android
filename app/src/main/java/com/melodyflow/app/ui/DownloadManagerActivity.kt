package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.SongAdapter
import com.melodyflow.app.data.ActiveDownload
import com.melodyflow.app.data.CacheManager
import com.melodyflow.app.data.DownloadProgressBus
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.ui.anim.LgaTransitionController
import com.melodyflow.app.util.MiniPlayerHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 下载管理（设计稿屏③「资料库 · 下载管理」）。
 * - 进行中：订阅 DownloadProgressBus 实时渲染进度环
 * - 已下载：复用 SongAdapter 列表，支持播放 / 滑动删除
 * - FAB：缓存当前播放歌曲（真实写入 CacheManager）
 */
class DownloadManagerActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private val cacheManager by lazy { (application as MelodyFlowApp).cacheManager }
    private val repository by lazy { (application as MelodyFlowApp).repository }

    private lateinit var rvActive: RecyclerView
    private lateinit var tvActiveEmpty: TextView
    private lateinit var rvDownloaded: RecyclerView
    private lateinit var tvDownloadedEmpty: TextView
    private lateinit var btnCacheCurrent: Button

    private val activeAdapter = ActiveDownloadAdapter()
    private lateinit var songAdapter: SongAdapter
    private val currentSongs = mutableListOf<Song>()

    private var musicService: MusicService? = null
    private var currentSong: Song? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            observeCurrentSong()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_download_manager)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        rvActive = findViewById(R.id.rvActive)
        tvActiveEmpty = findViewById(R.id.tvActiveEmpty)
        rvDownloaded = findViewById(R.id.rvDownloaded)
        tvDownloadedEmpty = findViewById(R.id.tvDownloadedEmpty)
        btnCacheCurrent = findViewById(R.id.btnCacheCurrent)

        rvActive.layoutManager = LinearLayoutManager(this)
        rvActive.adapter = activeAdapter

        rvDownloaded.layoutManager = LinearLayoutManager(this)
        songAdapter = SongAdapter(
            onItemClick = { _, _ -> /* 统一由 onItemViewClick 带封面触发转场 */ },
            onItemViewClick = { song, pos, cover -> playSong(song, pos, cover) },
            onFavoriteClick = { song, isFav -> toggleFavorite(song, isFav) },
            showCacheIndicator = true
        )
        rvDownloaded.adapter = songAdapter
        rvDownloaded.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()
        setupSwipeToDelete()

        btnCacheCurrent.setOnClickListener { cacheCurrentSong() }

        observeActiveDownloads()
        observeCachedSongs()

        MiniPlayerHelper.attach(this)
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, MusicService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        super.onStop()
        try {
            unbindService(serviceConnection)
        } catch (_: Exception) {
        }
        musicService = null
    }

    override fun onResume() {
        super.onResume()
        clearCoverTransitionNames()
    }

    /** 返回后清空列表封面 transitionName，避免共享元素残留导致二次跳转异常。 */
    private fun clearCoverTransitionNames() {
        for (i in 0 until rvDownloaded.childCount) {
            rvDownloaded.getChildAt(i)?.findViewById<View>(R.id.ivCover)?.transitionName = null
        }
    }

    private fun observeCurrentSong() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                musicService?.currentSongFlow?.collect { song -> currentSong = song }
            }
        }
    }

    private fun observeActiveDownloads() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                DownloadProgressBus.active.collect { map ->
                    val list = map.values.toList()
                    activeAdapter.submitList(list)
                    tvActiveEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }

    private fun observeCachedSongs() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                cacheManager.getCachedSongs().collect { entities ->
                    val songs = entities.map { c ->
                        Song(
                            id = c.songId,
                            name = c.songName,
                            artist = c.artist,
                            album = c.album,
                            pic = c.pic.ifEmpty { "" },
                            lrc = c.lrc.ifEmpty { "" },
                            url = c.filePath,
                            isCached = true
                        )
                    }
                    currentSongs.clear()
                    currentSongs.addAll(songs)
                    songAdapter.submitList(songs)
                    songAdapter.setCached(entities.map { it.songId }.toSet())
                    tvDownloadedEmpty.visibility = if (songs.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }

    private fun setupSwipeToDelete() {
        val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onMove(
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                if (pos in currentSongs.indices) {
                    val song = currentSongs[pos]
                    AlertDialog.Builder(this@DownloadManagerActivity)
                        .setTitle("删除缓存")
                        .setMessage("确定要删除「${song.name}」的缓存吗？")
                        .setPositiveButton("确定") { _, _ ->
                            scope.launch {
                                withContext(Dispatchers.IO) { cacheManager.removeCache(song.id) }
                            }
                        }
                        .setNegativeButton("取消") { _, _ -> songAdapter.notifyItemChanged(pos) }
                        .setOnCancelListener { songAdapter.notifyItemChanged(pos) }
                        .show()
                }
            }
        })
        helper.attachToRecyclerView(rvDownloaded)
    }

    private fun cacheCurrentSong() {
        val song = currentSong
        if (song == null) {
            Toast.makeText(this, "暂无可缓存的歌曲，请先播放", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            DownloadProgressBus.start(song.id, song.name, song.artist)
            val ok = withContext(Dispatchers.IO) {
                cacheManager.cacheSong(song) { pct -> DownloadProgressBus.update(song.id, pct) }
            }
            DownloadProgressBus.finish(song.id)
            Toast.makeText(
                this@DownloadManagerActivity,
                if (ok) "已加入缓存：${song.name}" else "缓存失败，请稍后重试",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun playSong(song: Song, position: Int, coverView: View? = null) {
        repository.setPendingPlaylist(currentSongs.toList())
        val playerIntent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", position)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (coverView != null && LgaTransitionController.transitionAnimEnabled(this)) {
            coverView.transitionName = "coverTransition"
            LgaTransitionController.launch(this, coverView, playerIntent)
        } else {
            startActivity(playerIntent)
        }
    }

    private fun toggleFavorite(song: Song, isFavorite: Boolean) {
        scope.launch {
            if (isFavorite) repository.removeFavorite(song.id)
            else repository.addFavorite(song)
        }
    }

    private class ActiveDownloadAdapter :
        ListAdapter<ActiveDownload, ActiveDownloadAdapter.VH>(DIFF) {

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<ActiveDownload>() {
                override fun areItemsTheSame(a: ActiveDownload, b: ActiveDownload) = a.songId == b.songId
                override fun areContentsTheSame(a: ActiveDownload, b: ActiveDownload) = a == b
            }
        }

        class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val tvTitle: TextView = itemView.findViewById(R.id.tvTitle)
            val tvArtist: TextView = itemView.findViewById(R.id.tvArtist)
            val progress: CircularProgressIndicator = itemView.findViewById(R.id.progress)
            val tvPct: TextView = itemView.findViewById(R.id.tvPct)
        }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VH {
            val v = android.view.LayoutInflater.from(parent.context)
                .inflate(R.layout.item_active_download, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val d = getItem(position)
            holder.tvTitle.text = d.title
            holder.tvArtist.text = d.artist
            holder.progress.progress = d.progress
            holder.tvPct.text = "${d.progress}%"
        }
    }
}
