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
import com.melodyflow.app.databinding.ActivityMoodRadioBinding
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ponytail: 情绪电台。选情绪 → 用预设关键词搜当前音源 → 合并去重展示 → 点击播放。
 *
 * 天花板：情绪到歌单的映射靠关键词搜索，非音频特征分析（无 BPM/能量检测）；
 * 升级路径：接入 Essentia/Chromaprint 提取音频特征做真正的情绪分类。
 */
class MoodRadioActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMoodRadioBinding
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var selectedMood = ""
    private lateinit var adapter: MoodSongAdapter
    private val results = mutableListOf<Song>()

    // ponytail: 6 种情绪 × 2 关键词——固定预设，不让用户手动输入
    private val moodKeywords = mapOf(
        "relax" to listOf("放松音乐", "轻音乐舒缓"),
        "focus" to listOf("专注学习音乐", "纯音乐白噪音"),
        "excited" to listOf("动感舞曲", "兴奋电子音乐"),
        "sad" to listOf("伤感歌曲", "悲伤情歌"),
        "heal" to listOf("治愈系音乐", "温暖民谣"),
        "energy" to listOf("活力音乐", "运动健身音乐")
    )
    // ponytail: 浅色版——副标题无 emoji，纯文字（反 slop）
    private val moodTitles = mapOf(
        "relax" to "放松时刻 · 让身心慢下来",
        "focus" to "专注时刻 · 沉浸当下",
        "excited" to "兴奋时刻 · 释放能量",
        "sad" to "忧伤时刻 · 陪伴情绪",
        "heal" to "治愈时刻 · 温暖人心",
        "energy" to "活力时刻 · 元气满满"
    )

    // ponytail: 6 情绪语义色——浅色填充 + 深色文字（6 分类维度允许多色）
    // token-audit-exempt-begin 内容数据：情绪→色板映射（6 分类语义色，非设计令牌）
    private val moodColors = mapOf(
        "relax" to (0xFFE0F2F1.toInt() to 0xFF00695C.toInt()),
        "focus" to (0xFFE3F2FD.toInt() to 0xFF0D47A1.toInt()),
        "excited" to (0xFFFFF3E0.toInt() to 0xFFBF360C.toInt()),
        "sad" to (0xFFE8EAF6.toInt() to 0xFF283593.toInt()),
        "heal" to (0xFFFCE4EC.toInt() to 0xFF880E4F.toInt()),
        "energy" to (0xFFFFEBEE.toInt() to 0xFFB71C1C.toInt())
    )
    // token-audit-exempt-end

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
        binding = ActivityMoodRadioBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = Color.TRANSPARENT

        adapter = MoodSongAdapter { song -> playSong(song) }
        binding.rvResults.layoutManager = LinearLayoutManager(this)
        binding.rvResults.adapter = adapter

        binding.btnBack.setOnClickListener { finish() }
        val moodButtons = mapOf(
            binding.btnMoodRelax to "relax",
            binding.btnMoodFocus to "focus",
            binding.btnMoodExcited to "excited",
            binding.btnMoodSad to "sad",
            binding.btnMoodHeal to "heal",
            binding.btnMoodEnergy to "energy"
        )
        moodButtons.forEach { (btn, mood) ->
            btn.setOnClickListener {
                if (selectedMood != mood) {
                    selectedMood = mood
                    applyMoodUi()
                    searchMood(mood)
                }
            }
        }
        applyMoodUi()
        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun applyMoodUi() {
        val moodButtons = listOf(
            binding.btnMoodRelax to "relax",
            binding.btnMoodFocus to "focus",
            binding.btnMoodExcited to "excited",
            binding.btnMoodSad to "sad",
            binding.btnMoodHeal to "heal",
            binding.btnMoodEnergy to "energy"
        )
        val dots = mapOf(
            "relax" to binding.dotRelax,
            "focus" to binding.dotFocus,
            "excited" to binding.dotExcited,
            "sad" to binding.dotSad,
            "heal" to binding.dotHeal,
            "energy" to binding.dotEnergy
        )
        val secondaryColor = getColor(R.color.mf_text_secondary)
        moodButtons.forEach { (btn, mood) ->
            val sel = selectedMood == mood
            val (bgColor, inkColor) = moodColors[mood]!!
            // ponytail: 选中态用情绪语义色填充 + 深色文字；未选中透明 + secondary 文字
            btn.backgroundTintList = ColorStateList.valueOf(if (sel) bgColor else Color.TRANSPARENT)
            val labelView = btn.getChildAt(1) as? TextView
            labelView?.setTextColor(if (sel) inkColor else secondaryColor)
            labelView?.setTypeface(null, if (sel) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            // 圆点：选中实色，未选中半透明
            dots[mood]?.backgroundTintList = ColorStateList.valueOf(
                if (sel) inkColor else (inkColor and 0x66FFFFFF.toInt())
            )
        }
        // accentBar 颜色跟随选中情绪
        val (_, inkColor) = moodColors[selectedMood] ?: (0 to getColor(R.color.mf_accent))
        binding.accentBar.setBackgroundColor(inkColor)
        binding.textMoodTitle.text = if (selectedMood.isEmpty()) "选择此刻的心情，让音乐匹配情绪"
            else moodTitles[selectedMood] ?: ""
    }

    private fun searchMood(mood: String) {
        val keywords = moodKeywords[mood] ?: return
        binding.loadingBar.visibility = View.VISIBLE
        binding.rvResults.visibility = View.GONE
        binding.emptyView.visibility = View.GONE
        results.clear()
        adapter.notifyDataSetChanged()

        lifecycleScope.launch {
            try {
                val repo = (application as MelodyFlowApp).repository
                val all = withContext(Dispatchers.IO) {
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

    /** ponytail: 极简歌曲列表适配器——复用 item_time_machine_song 布局 */
    private inner class MoodSongAdapter(private val onPlay: (Song) -> Unit) : RecyclerView.Adapter<MoodSongAdapter.VH>() {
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
