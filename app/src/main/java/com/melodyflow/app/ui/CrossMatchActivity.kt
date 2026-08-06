package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.CrossMatchAdapter
import com.melodyflow.app.adapter.MatchItem
import com.melodyflow.app.adapter.TAB_KUGOU
import com.melodyflow.app.adapter.TAB_NETEASE
import com.melodyflow.app.adapter.TAB_QQ
import com.melodyflow.app.adapter.platformOf
import com.melodyflow.app.databinding.ActivityCrossMatchBinding
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.CrossSourceMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ponytail: 跨源匹配全屏页。绑定 MusicService 取当前歌，IO 线程跑 CrossSourceMatcher，
 * 展示匹配度/平台图标/版本标签/切换源。当前播放卡固定为进入时的参考曲（匹配基准）。
 */
class CrossMatchActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCrossMatchBinding
    private lateinit var adapter: CrossMatchAdapter

    private var musicService: MusicService? = null
    private var serviceBound = false
    private var stateFlowJob: Job? = null

    private var referenceSong: Song? = null
    private var playingSongId: String? = null
    private var selectedTab: String = TAB_NETEASE
    private var isLoading = false
    private val allResults = mutableListOf<MatchItem>()
    private var filtered = listOf<MatchItem>()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            onServiceReady()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCrossMatchBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = CrossMatchAdapter(
            onPlay = { song -> musicService?.playSong(song) },
            onTogglePlayPause = {
                startService(Intent(this, MusicService::class.java).apply {
                    action = MusicService.ACTION_PLAY_PAUSE
                })
            }
        )
        binding.rvResults.layoutManager = LinearLayoutManager(this)
        binding.rvResults.adapter = adapter
        binding.rvResults.isNestedScrollingEnabled = false

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRefresh.setOnClickListener { startMatching() }
        binding.btnSearchAll.setOnClickListener { startMatching() }
        binding.tabNetease.setOnClickListener {
            if (selectedTab != TAB_NETEASE) {
                selectedTab = TAB_NETEASE; applyTabUi(); refreshList()
            }
        }
        binding.tabQq.setOnClickListener {
            if (selectedTab != TAB_QQ) {
                selectedTab = TAB_QQ; applyTabUi(); refreshList()
            }
        }
        binding.tabKugou?.setOnClickListener {
            if (selectedTab != TAB_KUGOU) {
                selectedTab = TAB_KUGOU; applyTabUi(); refreshList()
            }
        }
        applyTabUi()

        showLoading(false)
        bindService(
            Intent(this, MusicService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
    }

    private fun onServiceReady() {
        // ponytail: onServiceConnected 异步回调时 Activity 可能已销毁
        if (isFinishing || isDestroyed) return
        val svc = musicService ?: return
        val current = svc.getCurrentSong()
        referenceSong = current
        playingSongId = current?.id
        if (current != null) {
            bindCurrentCard(current)
            startMatching()
        } else {
            showEmpty()
        }
        // ponytail: 观察切歌流——切换源后更新「播放中」卡片
        stateFlowJob?.cancel()
        stateFlowJob = lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                svc.currentSongFlow.collect { s ->
                    val newId = s?.id
                    if (newId != playingSongId) {
                        playingSongId = newId
                        refreshList()
                    }
                }
            }
        }
    }

    private fun startMatching() {
        val song = referenceSong ?: return
        showLoading(true)
        lifecycleScope.launch {
            try {
                val repo = (application as MelodyFlowApp).repository
                val match = withContext(Dispatchers.IO) {
                    CrossSourceMatcher.findMatches(song, repo)
                }
                buildResults(match.original, match.matches)
                showLoading(false)
                refreshList()
            } catch (e: Exception) {
                showLoading(false)
                Toast.makeText(this@CrossMatchActivity, "搜索失败: ${e.message}", Toast.LENGTH_SHORT).show()
                showEmpty()
            }
        }
    }

    private fun buildResults(original: Song, matches: List<Song>) {
        allResults.clear()
        allResults.add(MatchItem(original, score = 100, isReference = true))
        matches.forEach { m ->
            val score = CrossSourceMatcher.matchScore(original.name, original.artist, m.name, m.artist)
            allResults.add(MatchItem(m, score, isReference = false))
        }
        selectedTab = platformOf(original).ifEmpty { TAB_NETEASE }
        applyTabUi()
        // ponytail: N=有结果的平台数（含当前曲），minSdk21 coerceAtLeast 1
        val n = allResults.map { platformOf(it.song) }
            .filter { it.isNotEmpty() }.distinct().size.coerceAtLeast(1)
        binding.textMatchCount.text = "匹配 $n 个平台"
    }

    private fun refreshList() {
        val pid = playingSongId
        filtered = allResults
            .filter { platformOf(it.song).ifEmpty { selectedTab } == selectedTab }
            .sortedWith(compareByDescending<MatchItem> { it.song.id == pid }.thenByDescending { it.score })
        filtered.forEach { it.isPlaying = (it.song.id == pid) }
        adapter.setItems(filtered)
        binding.rvResults.visibility =
            if (isLoading || filtered.isEmpty()) View.GONE else View.VISIBLE
        binding.emptyView.visibility =
            if (isLoading || filtered.isNotEmpty()) View.GONE else View.VISIBLE
    }

    private fun applyTabUi() {
        // ponytail: 三个 tab 共用样式，内联避免多一个函数（TooManyFunctions 阈值 11）
        listOf(binding.tabNetease to (selectedTab == TAB_NETEASE),
               binding.tabQq to (selectedTab == TAB_QQ),
               binding.tabKugou to (selectedTab == TAB_KUGOU)).forEach { (v, sel) ->
            v?.setBackgroundResource(R.drawable.mf_pill_bg)
            v?.backgroundTintList = ColorStateList.valueOf(
                if (sel) ContextCompat.getColor(this, R.color.mf_visual_blue) else Color.TRANSPARENT
            )
            v?.setTextColor(
                if (sel) Color.WHITE
                else ContextCompat.getColor(this, R.color.mf_text_secondary)
            )
            v?.elevation = if (sel) 8f else 0f
        }
    }

    private fun bindCurrentCard(song: Song) {
        // ponytail: 防止 Activity 销毁后 Glide.with(this) 抛 IllegalArgumentException
        if (isFinishing || isDestroyed) return
        binding.textCurrentTitle.text = song.name
        binding.textCurrentArtist.text = song.artist
        val url = song.getCoverUrl()
        if (url.isNotBlank()) {
            Glide.with(applicationContext).load(url).circleCrop()
                .placeholder(R.drawable.ic_music_note).into(binding.imgCurrentCover)
        } else {
            binding.imgCurrentCover.setImageResource(R.drawable.ic_music_note)
        }
    }

    private fun showLoading(loading: Boolean) {
        isLoading = loading
        binding.skeletonView.visibility = if (loading) View.VISIBLE else View.GONE
        binding.emptyView.visibility = View.GONE
        binding.rvResults.visibility = if (loading) View.GONE else View.VISIBLE
        // ponytail: 骨架屏整容器统一脉动（避免逐 include 取字段类型的不确定性）
        if (loading) {
            binding.skeletonView.startAnimation(AnimationUtils.loadAnimation(this, R.anim.mf_skeleton_pulse))
        } else {
            binding.skeletonView.clearAnimation()
        }
    }

    private fun showEmpty() {
        binding.skeletonView.visibility = View.GONE
        binding.rvResults.visibility = View.GONE
        binding.emptyView.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityResumed(this)
        com.melodyflow.app.util.BackgroundManager.applyIfPending(this)
    }

    override fun onPause() {
        super.onPause()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityPaused(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        stateFlowJob?.cancel()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }
}
