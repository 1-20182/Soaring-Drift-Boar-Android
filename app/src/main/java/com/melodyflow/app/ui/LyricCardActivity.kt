package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.SimpleTarget
import com.bumptech.glide.request.transition.Transition
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ActivityLyricCardBinding
import com.melodyflow.app.model.LyricLine
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.CoverPaletteExtractor
import com.melodyflow.app.util.LyricsCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.core.content.ContextCompat

/**
 * ponytail: 歌词卡分享页。绑定 MusicService 取当前歌，LyricsCache 取歌词列表供点选，
 * LyricCardView 渲染预览，导出 Bitmap → MediaStore 保存相册 / Intent 分享。
 *
 * 天花板：仅纯音乐/无歌词时退化为歌曲名占位；歌词缓存未命中时实时拉取（复用 PlayerActivity 同一缓存）。
 */
class LyricCardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLyricCardBinding
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var currentSong: Song? = null
    private var coverBitmap: Bitmap? = null
    private var palettePrimary: Int = ContextCompat.getColor(this, R.color.mf_primary)
    private var paletteSecondary: Int = ContextCompat.getColor(this, R.color.mf_accent)
    private var lyricLines: List<LyricLine> = emptyList()
    private var selectedIndex: Int = -1
    private lateinit var adapter: LyricAdapter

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
        binding = ActivityLyricCardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = Color.TRANSPARENT

        adapter = LyricAdapter { idx -> selectLyric(idx) }
        binding.rvLyrics.layoutManager = LinearLayoutManager(this)
        binding.rvLyrics.adapter = adapter

        binding.btnBack.setOnClickListener { finish() }
        binding.btnShare.setOnClickListener { shareOrSave(share = true) }
        binding.btnSave.setOnClickListener { shareOrSave(share = false) }

        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun onServiceReady() {
        if (isFinishing || isDestroyed) return
        val song = musicService?.getCurrentSong() ?: run {
            Toast.makeText(this, "无正在播放的歌曲", Toast.LENGTH_SHORT).show()
            return
        }
        currentSong = song
        loadLyrics(song)
        loadCoverAndPalette(song)
    }

    private fun loadLyrics(song: Song) {
        // ponytail: 优先用缓存（PlayerActivity 已加载），未命中实时拉取
        val cached = LyricsCache.get(song.id)
        if (cached != null) {
            showLyrics(cached)
            return
        }
        lifecycleScope.launch {
            try {
                val repo = (application as MelodyFlowApp).repository
                val source = com.melodyflow.app.model.MusicSource.entries.firstOrNull {
                    it.server.equals(song.source, ignoreCase = true)
                }
                val lrcText = withContext(Dispatchers.IO) {
                    // ponytail: C2 — 传入标题/歌手供 LRCLIB 兜底
                    repo.getLyrics(song.id, source, existingLrc = null, mid = song.mid, title = song.name, artist = song.artist)
                }
                val parsed = if (lrcText.isNullOrBlank()) emptyList()
                    else com.melodyflow.app.util.LyricParser.parse(lrcText)
                if (parsed.isNotEmpty()) LyricsCache.put(song.id, parsed)
                showLyrics(parsed)
            } catch (e: Exception) {
                android.util.Log.w("LyricCard", "loadLyrics failed: ${e.message}")
                showLyrics(emptyList())
            }
        }
    }

    private fun showLyrics(lines: List<LyricLine>) {
        // ponytail: 过滤空行与纯间奏标记
        lyricLines = lines.filter { it.text.isNotBlank() }
        adapter.submit(lyricLines)
        if (lyricLines.isNotEmpty()) {
            selectLyric(0)
        } else {
            // ponytail: 纯音乐/无歌词——用歌曲名占位，仍可生成卡片
            selectLyric(-1)
        }
    }

    private fun selectLyric(idx: Int) {
        selectedIndex = idx
        adapter.setSelected(idx)
        val text = if (idx in lyricLines.indices) lyricLines[idx].text else (currentSong?.name ?: "")
        val song = currentSong ?: return
        binding.lyricCardView.setData(
            lyric = text,
            name = song.name,
            artist = song.artist,
            primary = palettePrimary,
            secondary = paletteSecondary,
            cover = coverBitmap
        )
    }

    private fun loadCoverAndPalette(song: Song) {
        if (isFinishing || isDestroyed) return
        val url = song.getCoverUrl()
        if (url.isBlank()) {
            renderCard()
            return
        }
        Glide.with(applicationContext).asBitmap().load(url).into(object : SimpleTarget<Bitmap>() {
            override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                if (isFinishing || isDestroyed) return
                coverBitmap = resource
                lifecycleScope.launch {
                    val (primary, secondary) = withContext(Dispatchers.IO) {
                        CoverPaletteExtractor.extract(resource)
                    }
                    palettePrimary = primary
                    paletteSecondary = secondary
                    renderCard()
                }
            }
            override fun onLoadFailed(errorDrawable: android.graphics.drawable.Drawable?) {
                renderCard()
            }
        })
    }

    private fun renderCard() {
        val song = currentSong ?: return
        val text = if (selectedIndex in lyricLines.indices) lyricLines[selectedIndex].text else song.name
        binding.lyricCardView.setData(
            lyric = text,
            name = song.name,
            artist = song.artist,
            primary = palettePrimary,
            secondary = paletteSecondary,
            cover = coverBitmap
        )
    }

    private fun shareOrSave(share: Boolean) {
        val song = currentSong ?: run {
            Toast.makeText(this, "无歌曲信息", Toast.LENGTH_SHORT).show()
            return
        }
        // ponytail: 导出 1080x1080，足够社交平台分享清晰度
        val bitmap = binding.lyricCardView.exportBitmap(1080)
        val uri = saveToGallery(bitmap, song.name)
        if (uri == null) {
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show()
            return
        }
        if (share) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(Intent.createChooser(intent, "分享歌词卡"))
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(this, "未找到可分享的应用", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "已保存到相册 Pictures/悠音流", Toast.LENGTH_SHORT).show()
        }
    }

    /** 保存到相册 Pictures/悠音流，返回 content Uri */
    private fun saveToGallery(bitmap: Bitmap, songName: String): android.net.Uri? {
        val resolver = contentResolver
        val safeName = songName.replace(Regex("[^\\w\\u4e00-\\u9fa5]"), "").take(40).ifEmpty { "unknown" }
        val fileName = "悠音流_LyricCard_${safeName}_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/悠音流")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "悠音流"
                ).apply { mkdirs() }
                put(MediaStore.Images.Media.DATA, File(dir, fileName).absolutePath)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return uri
        } catch (e: Exception) {
            android.util.Log.w("LyricCard", "saveToGallery failed: ${e.message}")
            return null
        }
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

    /** ponytail: 极简歌词列表适配器——单一 TextView，点击高亮 */
    private inner class LyricAdapter(private val onClick: (Int) -> Unit) : RecyclerView.Adapter<LyricAdapter.VH>() {
        private val items = mutableListOf<LyricLine>()
        private var selected = -1

        fun submit(list: List<LyricLine>) {
            items.clear()
            items.addAll(list)
            selected = -1
            notifyDataSetChanged()
        }

        fun setSelected(idx: Int) {
            val old = selected
            selected = idx
            if (old >= 0) notifyItemChanged(old)
            if (idx >= 0) notifyItemChanged(idx)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val tv = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_lyric_card_line, parent, false) as TextView
            return VH(tv)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val line = items[position]
            (holder.itemView as TextView).apply {
                text = line.text
                if (position == selected) {
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setPadding(paddingLeft, paddingTop, paddingRight, paddingBottom)
                    setBackgroundResource(R.drawable.mf_pill_bg)
                    backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(this@LyricCardActivity, R.color.overlay_surface_soft))
                } else {
                    setTextColor(ContextCompat.getColor(this@LyricCardActivity, R.color.overlay_text_secondary))
                    textSize = 13f
                    background = null
                }
            }
        }

        override fun getItemCount(): Int = items.size

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            init { view.setOnClickListener { onClick(bindingAdapterPosition) } }
        }
    }
}
