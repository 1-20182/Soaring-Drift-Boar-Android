package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.LocalSongAdapter
import com.melodyflow.app.data.LocalScanService
import com.melodyflow.app.db.LocalSongEntity
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LocalSongsFragment : Fragment() {

    private lateinit var rvSongs: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var adapter: LocalSongAdapter

    private val localSongDao by lazy {
        MusicDatabase.getInstance(requireContext()).localSongDao()
    }

    private val scanService by lazy {
        LocalScanService.getInstance(requireContext())
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.fragment_local_songs, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        rvSongs = view.findViewById(R.id.rvLocalSongs)
        tvEmpty = view.findViewById(R.id.tvEmptyLocal)

        adapter = LocalSongAdapter { song, position ->
            playLocalSong(song, position)
        }
        rvSongs.adapter = adapter
        rvSongs.layoutManager = LinearLayoutManager(requireContext())
        rvSongs.isNestedScrollingEnabled = false

        // ponytail: 扫描按钮 — 触发全量扫描
        view.findViewById<View>(R.id.btnScan)?.setOnClickListener { startScan() }
        // ponytail: 指纹识别按钮 — 用文件名匹配在线音源，补充无元数据文件的信息
        view.findViewById<View>(R.id.btnIdentify)?.setOnClickListener { identifyUnknownSongs() }

        loadLocalSongs()
    }

    override fun onResume() {
        super.onResume()
    }

    private fun loadLocalSongs() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                localSongDao.getAll().collect { songs ->
                    if (songs.isEmpty()) {
                        tvEmpty.visibility = View.VISIBLE
                        rvSongs.visibility = View.GONE
                    } else {
                        tvEmpty.visibility = View.GONE
                        rvSongs.visibility = View.VISIBLE
                        adapter.submitList(songs)
                    }
                }
            }
        }
    }

    private fun playLocalSong(entity: LocalSongEntity, position: Int) {
        // Convert LocalSongEntity to Song for playback
        val song = Song(
            id = "local_${entity.filePath.hashCode()}",
            name = entity.title,
            artist = entity.artist,
            album = entity.album,
            pic = "",
            url = entity.filePath  // Local file path as URL
        )

        // Build playlist from all local songs
        val currentList = adapter.currentList
        val playlist = currentList.map { localEntity ->
            Song(
                id = "local_${localEntity.filePath.hashCode()}",
                name = localEntity.title,
                artist = localEntity.artist,
                album = localEntity.album,
                pic = "",
                url = localEntity.filePath
            )
        }

        (requireActivity().application as MelodyFlowApp).repository.setPendingPlaylist(playlist)

        startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", position)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
    }

    fun startScan() {
        lifecycleScope.launch {
            try {
                Toast.makeText(requireContext(), "正在扫描本地音乐...", Toast.LENGTH_SHORT).show()
                val count = scanService.fullScan()
                if (count > 0) {
                    Toast.makeText(requireContext(), "发现 $count 首新歌曲", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(requireContext(), "未发现新的本地歌曲", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "扫描失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * ponytail: 指纹识别——对无元数据的本地文件（artist=未知艺术家 或 title=文件名），
     * 用文件名在当前音源搜索匹配，更新 title/artist/album。
     * 天花板：串行搜索，大量文件时耗时；升级路径：并行搜索 + Chromaprint 音频指纹。
     */
    private fun identifyUnknownSongs() {
        val repository = (requireActivity().application as MelodyFlowApp).repository
        viewLifecycleOwner.lifecycleScope.launch {
            val allSongs = localSongDao.getAll().first()
            // 筛选无元数据的文件：artist 未知 或 title 等于文件名（无有效标签）
            val unknown = allSongs.filter { entity ->
                entity.artist == "未知艺术家" ||
                entity.title == java.io.File(entity.filePath).nameWithoutExtension ||
                entity.title.isBlank()
            }
            if (unknown.isEmpty()) {
                Toast.makeText(requireContext(), "所有本地歌曲已有完整信息，无需识别", Toast.LENGTH_SHORT).show()
                return@launch
            }
            Toast.makeText(requireContext(), "正在识别 ${unknown.size} 首歌曲...", Toast.LENGTH_SHORT).show()
            var identified = 0
            for (entity in unknown) {
                try {
                    val match = repository.identifyLocalSong(entity)
                    if (match != null) {
                        // ponytail: 只在匹配到的信息比现有更好时更新（避免覆盖有效信息）
                        val updated = entity.copy(
                            title = match.name,
                            artist = match.artist,
                            album = match.album.ifBlank { entity.album }
                        )
                        localSongDao.update(updated)
                        identified++
                    }
                } catch (e: Exception) {
                    android.util.Log.w("LocalSongs", "identify failed for ${entity.title}: ${e.message}")
                }
            }
            Toast.makeText(
                requireContext(),
                "识别完成：成功 $identified / ${unknown.size} 首",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
