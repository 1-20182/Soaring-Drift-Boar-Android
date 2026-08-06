package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.databinding.ActivityTimeMachineBinding
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ponytail: 音乐时光机。选年代 → 用预设关键词搜当前音源 → 合并去重展示 → 点击播放。
 *
 * 天花板：依赖搜索结果质量，关键词固定预设（符合用户"不喜欢手动填"偏好）；
 * 升级路径：接入各平台年度榜单 API（如网易云年度榜）获取更精准的年代代表曲。
 */
class TimeMachineActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTimeMachineBinding
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var selectedEra = ""
    private lateinit var adapter: EraSongAdapter
    private val results = mutableListOf<Song>()

    // ponytail: 每个年代预设 2 个搜索关键词——固定预设，不让用户手动输入
    private val eraKeywords = mapOf(
        "80s" to listOf("80后经典老歌", "80年代流行金曲"),
        "90s" to listOf("90后经典回忆", "90年代金曲"),
        "00s" to listOf("2000年流行歌曲", "千禧年金曲"),
        "10s" to listOf("2010年代热门歌曲", "十年流行金曲"),
        "20s" to listOf("2020热门歌曲", "近年流行金曲")
    )
    private val eraTitles = mapOf(
        "80s" to "1980 - 1989 · 怀旧金曲时代",
        "90s" to "1990 - 1999 · 华语黄金年代",
        "00s" to "2000 - 2009 · 千禧新声",
        "10s" to "2010 - 2019 · 流行多元",
        "20s" to "2020 至今 · 当代之声"
    )

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTimeMachineBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = Color.TRANSPARENT

        adapter = EraSongAdapter { song -> playSong(song) }
        binding.rvResults.layoutManager = LinearLayoutManager(this)
        binding.rvResults.adapter = adapter

        binding.btnBack.setOnClickListener { finish() }
        val eraButtons = listOf(binding.btnEra80, binding.btnEra90, binding.btnEra00, binding.btnEra10, binding.btnEra20)
        val eraIds = listOf("80s", "90s", "00s", "10s", "20s")
        eraButtons.forEachIndexed { i, btn ->
            btn.setOnClickListener {
                if (selectedEra != eraIds[i]) {
                    selectedEra = eraIds[i]
                    applyEraUi()
                    searchEra(eraIds[i])
                }
            }
        }
        applyEraUi()
        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun applyEraUi() {
        val eraIds = listOf("80s", "90s", "00s", "10s", "20s")
        val buttons = listOf(binding.btnEra80, binding.btnEra90, binding.btnEra00, binding.btnEra10, binding.btnEra20)
        // ponytail: 浅色版——选中实色 primary + 白字；未选中透明背景 + secondary 文字
        val primaryColor = getColor(R.color.mf_primary)
        val secondaryColor = getColor(R.color.mf_text_secondary)
        buttons.forEachIndexed { i, btn ->
            val sel = selectedEra == eraIds[i]
            btn.backgroundTintList = ColorStateList.valueOf(
                if (sel) primaryColor else Color.TRANSPARENT
            )
            btn.setTextColor(if (sel) Color.WHITE else secondaryColor)
        }
        binding.textEraTitle.text = if (selectedEra.isEmpty()) "选择一个年代，穿越回那个时光"
            else eraTitles[selectedEra] ?: ""
    }

    private fun searchEra(era: String) {
        val keywords = eraKeywords[era] ?: return
        binding.loadingBar.visibility = View.VISIBLE
        binding.rvResults.visibility = View.GONE
        binding.emptyView.visibility = View.GONE
        results.clear()
        adapter.notifyDataSetChanged()

        lifecycleScope.launch {
            try {
                val repo = (application as MelodyFlowApp).repository
                // ponytail: 多关键词并行搜索，合并去重
                val all = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val deferreds = keywords.map { kw ->
                            async {
                                try {
                                    val res = repo.search(kw, null)
                                    (res as? ApiResult.Success)?.data ?: emptyList()
                                } catch (_: Exception) { emptyList() }
                            }
                        }
                        val merged = mutableListOf<Song>()
                        val seenIds = mutableSetOf<String>()
                        deferreds.forEach { d ->
                            d.await().forEach { s ->
                                val key = s.id.ifBlank { "${s.name}_${s.artist}" }
                                if (seenIds.add(key)) merged.add(s)
                            }
                        }
                        merged
                    }
                }
                results.clear()
                results.addAll(all)
                binding.loadingBar.visibility = View.GONE
                if (results.isEmpty()) {
                    binding.emptyView.visibility = View.VISIBLE
                } else {
                    binding.rvResults.visibility = View.VISIBLE
                    adapter.notifyDataSetChanged()
                }
            } catch (e: Exception) {
                binding.loadingBar.visibility = View.GONE
                binding.emptyView.visibility = View.VISIBLE
            }
        }
    }

    private fun playSong(song: Song) {
        musicService?.playSong(song)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    override fun onResume() {
        super.onResume()
        (application as? MelodyFlowApp)?.onActivityResumed(this)
    }

    override fun onPause() {
        super.onPause()
        (application as? MelodyFlowApp)?.onActivityPaused(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }

    /** ponytail: 极简歌曲列表适配器——封面 + 歌名/歌手 + 播放图标 */
    private inner class EraSongAdapter(private val onPlay: (Song) -> Unit) : RecyclerView.Adapter<EraSongAdapter.VH>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_time_machine_song, parent, false)
            return VH(view)
        }
        override fun onBindViewHolder(holder: VH, position: Int) {
            val song = results[position]
            holder.textTitle.text = song.name
            holder.textArtist.text = song.artist
            val url = song.getCoverUrl()
            if (url.isNotBlank()) {
                Glide.with(holder.itemView.context).load(url).centerCrop()
                    .placeholder(R.drawable.ic_music_note).into(holder.imgCover)
            } else {
                holder.imgCover.setImageResource(R.drawable.ic_music_note)
            }
            holder.itemView.setOnClickListener { onPlay(song) }
        }
        override fun getItemCount(): Int = results.size
        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val imgCover: ImageView = view.findViewById(R.id.imgCover)
            val textTitle: TextView = view.findViewById(R.id.textTitle)
            val textArtist: TextView = view.findViewById(R.id.textArtist)
        }
    }
}
