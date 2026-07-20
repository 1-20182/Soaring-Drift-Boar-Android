package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.textview.MaterialTextView
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.adapter.ChartAdapter
import com.melodyflow.app.databinding.FragmentRadioBinding
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import kotlinx.coroutines.launch

class RadioFragment : Fragment() {

    private var _binding: FragmentRadioBinding? = null
    private val binding get() = _binding!!
    private val repository by lazy { (requireActivity().application as MelodyFlowApp).repository }
    private lateinit var neteaseAdapter: RadioSongAdapter
    private lateinit var qqAdapter: RadioSongAdapter
    // ponytail: 保留原始 Song 对象，tencent 源的 mid 在 Song.mid 里，Meting 取不到
    private var neteaseRadioSongs: List<Song> = emptyList()
    private var qqRadioSongs: List<Song> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentRadioBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        neteaseAdapter = RadioSongAdapter { chart -> playSongById(chart) }
        qqAdapter = RadioSongAdapter { chart -> playSongById(chart) }

        binding.rvNeteaseRadio.apply {
            layoutManager = GridLayoutManager(requireContext(), 2)
            adapter = neteaseAdapter
        }
        binding.rvQqRadio.apply {
            layoutManager = GridLayoutManager(requireContext(), 2)
            adapter = qqAdapter
        }

        binding.swipeRefresh.setOnRefreshListener { loadAllRadios() }
        binding.btnRefreshNetease.setOnClickListener { loadNeteaseRadio() }
        binding.btnRefreshQq.setOnClickListener { loadQqRadio() }
        binding.btnLoginNetease.setOnClickListener {
            startActivity(Intent(requireContext(), NeteaseLoginActivity::class.java))
        }
        binding.btnLoginQq.setOnClickListener {
            startActivity(Intent(requireContext(), QqLoginActivity::class.java))
        }

        NeteaseAuthManager.addListener(authListener)
        QqAuthManager.addListener(authListener)
        updateLoginState()
    }

    override fun onDestroyView() {
        NeteaseAuthManager.removeListener(authListener)
        QqAuthManager.removeListener(authListener)
        _binding = null
        super.onDestroyView()
    }

    private val authListener: (Boolean) -> Unit = { _ -> updateLoginState() }

    private fun updateLoginState() {
        val neteaseLoggedIn = NeteaseAuthManager.isLoggedIn()
        val qqLoggedIn = QqAuthManager.isLoggedIn()

        if (neteaseLoggedIn || qqLoggedIn) {
            binding.cardLoginPrompt.visibility = View.GONE
            binding.layoutNeteaseRadio.visibility = if (neteaseLoggedIn) View.VISIBLE else View.GONE
            binding.layoutQqRadio.visibility = if (qqLoggedIn) View.VISIBLE else View.GONE
            loadAllRadios()
        } else {
            binding.cardLoginPrompt.visibility = View.VISIBLE
            binding.layoutNeteaseRadio.visibility = View.GONE
            binding.layoutQqRadio.visibility = View.GONE
        }
    }

    private fun loadAllRadios() {
        if (NeteaseAuthManager.isLoggedIn()) loadNeteaseRadio()
        if (QqAuthManager.isLoggedIn()) loadQqRadio()
    }

    private fun loadNeteaseRadio() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = repository.getPersonalFmWeapi()
                when (result) {
                    is ApiResult.Success -> {
                        binding.swipeRefresh.isRefreshing = false
                        if (result.data.isEmpty()) {
                            neteaseRadioSongs = emptyList()
                            neteaseAdapter.submitList(emptyList())
                        } else {
                            neteaseRadioSongs = result.data
                            val charts = neteaseRadioSongs.map { song ->
                                Chart(song.id, "${song.name} - ${song.artist}", "netease").also { it.picUrl = song.pic }
                            }
                            neteaseAdapter.submitList(charts)
                        }
                    }
                    is ApiResult.Error -> {
                        binding.swipeRefresh.isRefreshing = false
                        neteaseRadioSongs = emptyList()
                        neteaseAdapter.submitList(emptyList())
                    }
                    else -> {}
                }
            } catch (_: Exception) {
                binding.swipeRefresh.isRefreshing = false
            }
        }
    }

    private fun loadQqRadio() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = repository.getQqRadio()
                when (result) {
                    is ApiResult.Success -> {
                        binding.swipeRefresh.isRefreshing = false
                        if (result.data.isEmpty()) {
                            qqRadioSongs = emptyList()
                            qqAdapter.submitList(emptyList())
                        } else {
                            qqRadioSongs = result.data
                            val charts = qqRadioSongs.map { song ->
                                Chart(song.id, "${song.name} - ${song.artist}", "tencent").also { it.picUrl = song.pic }
                            }
                            qqAdapter.submitList(charts)
                        }
                    }
                    is ApiResult.Error -> {
                        binding.swipeRefresh.isRefreshing = false
                        qqRadioSongs = emptyList()
                        qqAdapter.submitList(emptyList())
                    }
                    else -> {}
                }
            } catch (_: Exception) {
                binding.swipeRefresh.isRefreshing = false
            }
        }
    }

    private fun playSongById(chart: Chart) {
        viewLifecycleOwner.lifecycleScope.launch {
            // ponytail: tencent 源用本地 Song 对象（带 mid），不走 Meting（Meting server=tencent 返回空）
            val song = when (chart.server) {
                "tencent" -> qqRadioSongs.find { it.id == chart.id }
                "netease" -> neteaseRadioSongs.find { it.id == chart.id }
                else -> null
            } ?: repository.getSongDetailById(chart.id)
            if (song != null) {
                // ponytail: 传全量电台歌曲列表 + radioSource，让 maybeFetchMoreRadio 持续追加
                val radioSongs = when (chart.server) {
                    "tencent" -> qqRadioSongs
                    "netease" -> neteaseRadioSongs
                    else -> listOf(song)
                }
                val clickIndex = radioSongs.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                repository.setPendingPlaylist(radioSongs)
                startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
                    putExtra("song", song)
                    putExtra("clickIndex", clickIndex)
                    putExtra("radioSource", chart.server) // "netease" or "tencent"
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            } else {
                android.widget.Toast.makeText(requireContext(), "无法播放：${chart.name}", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private inner class RadioSongAdapter(
        private val onItemClick: (Chart) -> Unit
    ) : ListAdapter<Chart, RadioSongAdapter.ViewHolder>(ChartAdapter.ChartDiffCallback()) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_home_card, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val ivCover: ImageView = itemView.findViewById(R.id.ivCardArt)
            private val tvName: MaterialTextView = itemView.findViewById(R.id.tvCardName)

            fun bind(chart: Chart) {
                tvName.text = chart.name
                val coverUrl = chart.getCoverUrl()
                if (coverUrl.isNotBlank()) {
                    Glide.with(itemView.context)
                        .load(coverUrl)
                        .placeholder(R.drawable.ic_music_note)
                        .error(R.drawable.ic_music_note)
                        .centerCrop()
                        .into(ivCover)
                } else {
                    ivCover.setImageResource(R.drawable.ic_music_note)
                }
                itemView.setOnClickListener { onItemClick(chart) }
            }
        }
    }
}
