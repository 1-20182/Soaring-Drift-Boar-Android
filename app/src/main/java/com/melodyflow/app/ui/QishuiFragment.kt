package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.databinding.FragmentQishuiBinding
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.adapter.ChartAdapter
import kotlinx.coroutines.launch

class QishuiFragment : Fragment() {

    private var _binding: FragmentQishuiBinding? = null
    private val binding get() = _binding!!
    private val repository by lazy { (requireActivity().application as MelodyFlowApp).repository }

    private val categories = linkedMapOf(
        0 to "每日推荐", 8 to "华语", 9 to "欧美", 14 to "流行",
        15 to "摇滚", 16 to "电子", 18 to "民谣", 20 to "国风",
        38 to "说唱", 45 to "睡前", 69 to "治愈"
    )

    private lateinit var playlistAdapter: PlaylistGridAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentQishuiBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupChips()
        setupRecyclerView()
        loadPlaylists(0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun setupChips() {
        categories.forEach { (categoryId, name) ->
            val chip = Chip(requireContext()).apply {
                text = name
                isCheckable = true
                tag = categoryId
                setOnClickListener {
                    loadPlaylists(categoryId)
                }
            }
            binding.chipGroupCategory.addView(chip)
        }
        // 默认选中第一个
        (binding.chipGroupCategory.getChildAt(0) as? Chip)?.isChecked = true
    }

    private fun setupRecyclerView() {
        playlistAdapter = PlaylistGridAdapter { chart ->
            openPlaylistDetail(chart)
        }
        binding.rvPlaylists.apply {
            layoutManager = GridLayoutManager(requireContext(), 2)
            adapter = playlistAdapter
        }
    }

    private fun loadPlaylists(categoryId: Int) {
        binding.progressBar.visibility = View.VISIBLE
        binding.tvEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val result = repository.getQishuiPlaylists(categoryId)
            binding.progressBar.visibility = View.GONE
            when (result) {
                is ApiResult.Success -> {
                    if (result.data.isEmpty()) {
                        binding.tvEmpty.visibility = View.VISIBLE
                    }
                    playlistAdapter.submitList(result.data)
                }
                is ApiResult.Error -> {
                    android.util.Log.e("QishuiFragment", "Load failed", result.exception)
                    binding.tvEmpty.visibility = View.VISIBLE
                    binding.tvEmpty.text = "加载失败：${result.exception.message}"
                }
                else -> {}
            }
        }
    }

    private fun openPlaylistDetail(chart: Chart) {
        val intent = Intent(requireContext(), SongListActivity::class.java).apply {
            putExtra("chart_id", chart.id)
            putExtra("chart_name", chart.name)
            putExtra("chart_server", "qishui")
        }
        startActivity(intent)
    }

    // ponytail: 简单网格 Adapter——封面+歌单名，复用 ChartAdapter 的 DiffCallback
    private inner class PlaylistGridAdapter(
        private val onItemClick: (Chart) -> Unit
    ) : ListAdapter<Chart, PlaylistGridAdapter.ViewHolder>(ChartAdapter.ChartDiffCallback()) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_home_card, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            fun bind(chart: Chart) {
                val tvName = itemView.findViewById<TextView>(R.id.tvCardName)
                val ivCover = itemView.findViewById<android.widget.ImageView>(R.id.ivCardCover)
                tvName?.text = chart.name
                val coverUrl = chart.getCoverUrl()
                if (coverUrl.isNotBlank()) {
                    Glide.with(itemView.context)
                        .load(coverUrl)
                        .placeholder(R.drawable.ic_music_note)
                        .centerCrop()
                        .into(ivCover!!)
                } else {
                    ivCover?.setImageResource(R.drawable.ic_music_note)
                }
                itemView.setOnClickListener { onItemClick(chart) }
            }
        }
    }
}
