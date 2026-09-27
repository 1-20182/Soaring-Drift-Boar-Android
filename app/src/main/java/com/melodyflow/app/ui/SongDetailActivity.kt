package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.BackgroundManager
import com.melodyflow.app.util.Logger
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * 歌曲详情页：展示完整元数据、跨源音质对比、操作入口（分享/跨源/歌词卡/加入歌单/播放/下一首播放）。
 *
 * ponytail: 复用 PlayerActivity 已有 shareCurrentSong/shareListenTogetherLink 逻辑，
 * 数据从 Intent extra 传入，不依赖 MusicService 绑定。
 */
class SongDetailActivity : AppCompatActivity() {

    private val repository by lazy { (application as MelodyFlowApp).repository }
    private val playlistRepository by lazy { (application as MelodyFlowApp).customPlaylistRepository }
    private var song: Song? = null
    private var musicService: MusicService? = null
    private var serviceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MusicService.LocalBinder
            musicService = binder.getService()
            serviceBound = true
            updateServiceButtons()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_song_detail)
        BackgroundManager.applyToActivity(this)

        song = if (intent.hasExtra("song")) {
            intent.getParcelableExtra("song")
        } else {
            Toast.makeText(this, "未获取到歌曲信息", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
            .setNavigationOnClickListener { finish() }

        bindService(
            Intent(this, MusicService::class.java),
            serviceConnection,
            BIND_AUTO_CREATE
        )

        bindSongInfo()
        bindActions()
        loadQualityCompare()
    }

    override fun onDestroy() {
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        super.onDestroy()
    }

    private fun updateServiceButtons() {
        // 服务绑定后按钮状态可用
    }

    private fun bindSongInfo() {
        val s = song ?: return
        findViewById<androidx.appcompat.widget.AppCompatImageView>(R.id.ivCover).let { iv ->
            val url = s.getCoverUrl()
            if (url.isNotBlank()) {
                Glide.with(this).load(url).centerCrop().into(iv)
            } else {
                iv.setImageResource(R.drawable.ic_music_note)
            }
        }
        findViewById<android.widget.TextView>(R.id.tvSongName).text = s.name
        findViewById<android.widget.TextView>(R.id.tvArtist).text = s.artist
        findViewById<android.widget.TextView>(R.id.tvAlbum).text = s.album

        val sourceLabel = MusicSource.entries.find { it.server == s.source }?.displayName ?: s.source
        findViewById<android.widget.TextView>(R.id.tvSource).text = sourceLabel

        findViewById<android.widget.TextView>(R.id.tvDuration).text = formatDuration(s.duration)
        findViewById<android.widget.TextView>(R.id.tvSongId).text = s.id
    }

    private fun bindActions() {
        val s = song ?: return

        // 分享
        findViewById<View>(R.id.btnShare).setOnClickListener {
            shareCurrentSong(s)
        }

        // 跨源匹配
        findViewById<View>(R.id.btnCrossSource).setOnClickListener {
            startActivity(Intent(this, CrossMatchActivity::class.java))
        }

        // 歌词卡
        findViewById<View>(R.id.btnLyricCard).setOnClickListener {
            startActivity(Intent(this, LyricCardActivity::class.java))
        }

        // 加入歌单
        findViewById<View>(R.id.btnAddToPlaylist).setOnClickListener {
            showAddToPlaylistDialog(s)
        }

        // 立即播放
        findViewById<View>(R.id.btnPlay).setOnClickListener {
            playSong(s)
        }

        // 下一首播放
        findViewById<View>(R.id.btnPlayNext).setOnClickListener {
            playNextInQueue(s)
        }
    }

    private fun shareCurrentSong(song: Song) {
        val platformLink = when (song.source) {
            "netease" -> "https://music.163.com/#/song?id=${song.id}"
            "qq" -> if (!song.mid.isNullOrBlank()) "https://y.qq.com/n/ryqq/songDetail/${song.mid}" else null
            else -> null
        }
        val shareText = buildString {
            append("🎵 ${song.name} - ${song.artist} #悠音流")
            if (!platformLink.isNullOrBlank()) {
                append("\n🎧 $platformLink")
            }
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        try {
            startActivity(Intent.createChooser(shareIntent, "分享到"))
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开分享", Toast.LENGTH_SHORT).show()
        }
    }

    private fun playSong(song: Song) {
        repository.setPendingPlaylist(listOf(song))
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", 0)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
    }

    private fun playNextInQueue(song: Song) {
        if (serviceBound && musicService != null) {
            musicService!!.playNextInQueue(song)
            Toast.makeText(this, "已添加到下一首播放", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "播放服务未就绪", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAddToPlaylistDialog(song: Song) {
        lifecycleScope.launch {
            val playlists = playlistRepository.getPlaylistsOnce()
            if (playlists.isEmpty()) {
                MaterialAlertDialogBuilder(this@SongDetailActivity)
                    .setTitle("还没有歌单")
                    .setMessage("去创建一个歌单吧~")
                    .setPositiveButton("去创建") { _, _ ->
                        startActivity(Intent(this@SongDetailActivity, MyPlaylistsActivity::class.java))
                    }
                    .setNegativeButton("取消", null)
                    .show()
                return@launch
            }
            val names = playlists.map { it.name }.toTypedArray()
            MaterialAlertDialogBuilder(this@SongDetailActivity)
                .setTitle("加入歌单")
                .setItems(names) { _, which ->
                    lifecycleScope.launch {
                        val ok = playlistRepository.addSong(playlists[which].id, song)
                        if (ok) {
                            Toast.makeText(this@SongDetailActivity, "已加入「${playlists[which].name}」", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@SongDetailActivity, "这首歌已经在歌单里了哦~", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun loadQualityCompare() {
        val s = song ?: return
        val layout = findViewById<android.widget.LinearLayout>(R.id.layoutQuality)
        val loading = findViewById<android.widget.TextView>(R.id.tvLoading)
        loading?.visibility = View.VISIBLE

        lifecycleScope.launch {
            try {
                val results = repository.compareCrossSourceQuality(s)
                layout.removeAllViews()
                results.forEach { info ->
                    val row = layoutInflater.inflate(R.layout.item_quality_row, layout, false)
                    row.findViewById<android.widget.TextView>(R.id.tvSourceName).text = info.source.displayName
                    row.findViewById<android.widget.TextView>(R.id.tvQualityLabel).text = info.qualityLabel
                    row.findViewById<View>(R.id.ivQualityDot).setBackgroundResource(
                        if (info.available) R.drawable.lga_burst_dot else R.drawable.lga_burst_dot
                    )
                    row.findViewById<View>(R.id.ivQualityDot).alpha = if (info.available) 1f else 0.3f
                    layout.addView(row)
                }
                loading?.visibility = View.GONE
            } catch (e: Exception) {
                Logger.w("SongDetail", "quality compare failed: ${e.message}")
                loading?.text = "音质对比加载失败"
            }
        }
    }

    private fun formatDuration(ms: Long): String {
        if (ms <= 0) return "--:--"
        val totalSec = ms / 1000
        val min = totalSec / 60
        val sec = totalSec % 60
        return "%d:%02d".format(min, sec)
    }
}