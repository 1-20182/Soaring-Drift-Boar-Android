package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.adapter.PlaylistAdapter
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService

class PlaylistActivity : AppCompatActivity() {

    private lateinit var rvPlaylist: RecyclerView
    private lateinit var emptyLayout: View
    private lateinit var adapter: PlaylistAdapter

    private var musicService: MusicService? = null
    private var serviceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MusicService.LocalBinder
            musicService = binder.getService()
            serviceBound = true
            updatePlaylist()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlist)

        setupToolbar()
        setupRecyclerView()
        bindMusicService()
        // ponytail: mini 播放器——Helper 内部自管生命周期（onResume 更新 / onDestroy 释放）
        com.melodyflow.app.util.MiniPlayerHelper.attach(this)
    }

    private fun setupToolbar() {
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }
    }

    private fun setupRecyclerView() {
        rvPlaylist = findViewById(R.id.rvPlaylist)
        emptyLayout = findViewById(R.id.emptyLayout)

        adapter = PlaylistAdapter(null) { song ->
            musicService?.playSong(song)
        }

        rvPlaylist.layoutManager = LinearLayoutManager(this)
        rvPlaylist.adapter = adapter
        rvPlaylist.itemAnimator = androidx.recyclerview.widget.DefaultItemAnimator()

        // ponytail: 滚动监听只挂一次（此前 updatePlaylist 每次都 add 一个新的，
        // 多轮 onResume 后叠加多个监听；且在 Activity 销毁后若残留监听触发会拿到 null layoutManager → 崩溃）
        rvPlaylist.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) return
                val currentId = musicService?.getCurrentSong()?.id ?: return
                val pos = adapter.currentList.indexOfFirst { it.id == currentId }
                if (pos == -1) return
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val firstVisible = lm.findFirstVisibleItemPosition()
                val lastVisible = lm.findLastVisibleItemPosition()
                if (pos < firstVisible || pos > lastVisible) {
                    smoothScrollToCenter(pos)
                }
            }
        })
    }

    private fun bindMusicService() {
        val intent = Intent(this, MusicService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun updatePlaylist() {
        val playlist = musicService?.getPlaylist() ?: emptyList()
        val currentSongId = musicService?.getCurrentSong()?.id

        if (playlist.isEmpty()) {
            rvPlaylist.visibility = View.GONE
            emptyLayout.visibility = View.VISIBLE
            title = "播放列表"
        } else {
            rvPlaylist.visibility = View.VISIBLE
            emptyLayout.visibility = View.GONE
            title = "播放列表 (${playlist.size})"

            adapter = PlaylistAdapter(currentSongId) { song ->
                musicService?.playSong(song)
                adapter.updateCurrentSongId(song.id)
                scrollToCurrentSong(playlist, song.id)
            }
            rvPlaylist.adapter = adapter
            adapter.submitList(playlist)

            // 滚动到当前播放歌曲并居中
            scrollToCurrentSong(playlist, currentSongId)
        }
    }

    private fun scrollToCurrentSong(playlist: List<Song>, currentSongId: String?) {
        val position = playlist.indexOfFirst { it.id == currentSongId }
        if (position != -1) {
            // ponytail: 必须等 Activity 仍存活再 post——此前 runnable 在 onDestroy 后才执行，
            // 此时 layoutManager 已被置空，as LinearLayoutManager 抛 TypeCastException → 主线程未捕获 → 崩溃重启
            if (isFinishing || isDestroyed) return
            rvPlaylist.post {
                if (isFinishing || isDestroyed) return@post
                val layoutManager = rvPlaylist.layoutManager as? LinearLayoutManager ?: return@post
                // 使用 smoothScrollToPosition 让歌曲位于中间
                smoothScrollToCenter(position)
            }
        }
    }

    private fun smoothScrollToCenter(position: Int) {
        val layoutManager = rvPlaylist.layoutManager as? LinearLayoutManager ?: return
        val smoothScroller = CenterSmoothScroller(this)
        smoothScroller.targetPosition = position
        layoutManager.startSmoothScroll(smoothScroller)
    }

    override fun onResume() {
        super.onResume()
        com.melodyflow.app.util.BackgroundManager.applyIfPending(this)
        if (serviceBound) {
            updatePlaylist()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, PlaylistActivity::class.java))
        }
    }
}

/**
 * 将目标Item滚动到RecyclerView中间的SmoothScroller
 */
class CenterSmoothScroller(context: Context) : androidx.recyclerview.widget.LinearSmoothScroller(context) {

    override fun calculateDtToFit(
        viewStart: Int,
        viewEnd: Int,
        boxStart: Int,
        boxEnd: Int,
        snapPreference: Int
    ): Int {
        // 让目标Item居中显示
        return (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
    }
}
