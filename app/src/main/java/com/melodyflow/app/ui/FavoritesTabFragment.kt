package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.SongAdapter
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.Logger
import com.melodyflow.app.viewmodel.FavoritesViewModel
import kotlinx.coroutines.launch

/**
 * MelodyFlow 3.0 在线收藏 Tab。
 *
 * 结构：
 * - 收藏歌曲列表（RecyclerView + SongAdapter）
 * - 顶部「批量操作」按钮，进入多选模式
 * - 多选模式：加入队列 / 批量删除 / 退出
 * - 左右滑动删除单项
 * - 加载 / 空态
 *
 * 类名保留 `FavoritesTabFragment`，由 LibraryFragment 的 ViewPager 装载。
 */
class FavoritesTabFragment : Fragment() {

    private lateinit var rvSongs: RecyclerView
    private lateinit var songAdapter: SongAdapter
    private lateinit var multiSelectBar: View
    private lateinit var tvSelectedCount: TextView
    private val currentSongs = mutableListOf<Song>()

    private val repository by lazy {
        (requireActivity().application as MelodyFlowApp).repository
    }

    private val viewModel: FavoritesViewModel by activityViewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.fragment_favorites_tab, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Logger.d(TAG, "onViewCreated")

        rvSongs = view.findViewById(R.id.rvFavorites)
        multiSelectBar = view.findViewById(R.id.multiSelectBar)
        tvSelectedCount = view.findViewById(R.id.tvSelectedCount)

        songAdapter = SongAdapter(
            onItemClick = { song, position ->
                if (viewModel.state.value.isMultiSelectMode) {
                    viewModel.toggleSelect(song.id)
                } else {
                    playSong(song, position)
                }
            },
            onFavoriteClick = { song, fav ->
                if (!viewModel.state.value.isMultiSelectMode) {
                    toggleFavorite(song, fav)
                }
            }
        )
        songAdapter.setOnLongClickListener { song ->
            viewModel.toggleSelect(song.id)
        }
        rvSongs.adapter = songAdapter
        rvSongs.layoutManager = LinearLayoutManager(requireContext())

        setupSwipeToDelete()
        setupBatchOps(view)
        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        songAdapter.refreshUnplayable()
    }

    private fun setupBatchOps(view: View) {
        view.findViewById<View>(R.id.btnBatchOps).setOnClickListener {
            // 进入多选模式：选中第一首作为起点（若无则忽略）
            if (currentSongs.isNotEmpty()) {
                viewModel.toggleSelect(currentSongs.first().id)
            }
        }

        view.findViewById<View>(R.id.btnExitMultiSelect).setOnClickListener {
            viewModel.exitMultiSelect()
        }

        view.findViewById<View>(R.id.btnDelete).setOnClickListener {
            confirmDeleteSelected()
        }

        view.findViewById<View>(R.id.btnAddToQueue).setOnClickListener {
            addSelectedToQueue()
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    val songs = state.favorites
                    currentSongs.clear()
                    currentSongs.addAll(songs)

                    if (songs.isEmpty()) {
                        showEmptyState()
                    } else {
                        hideEmptyState()
                        songAdapter.submitList(songs)
                        songAdapter.setFavorites(songs.map { it.id }.toSet())
                        songAdapter.setCached(state.cachedSongIds)
                    }

                    // 多选模式 UI
                    if (state.isMultiSelectMode) {
                        multiSelectBar.visibility = View.VISIBLE
                        songAdapter.setSelectedIds(state.selectedIds)
                        tvSelectedCount.text = "已选 ${state.selectedIds.size} 首"
                    } else {
                        multiSelectBar.visibility = View.GONE
                        songAdapter.setSelectedIds(emptySet())
                    }
                }
            }
        }
    }

    private fun setupSwipeToDelete() {
        val itemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onMove(
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                // 多选模式下禁用滑动删除
                if (viewModel.state.value.isMultiSelectMode) {
                    songAdapter.notifyItemChanged(viewHolder.bindingAdapterPosition)
                    return
                }
                val position = viewHolder.bindingAdapterPosition
                if (position >= 0 && position < currentSongs.size) {
                    val song = currentSongs[position]
                    AlertDialog.Builder(requireContext())
                        .setTitle("取消收藏")
                        .setMessage("确定要取消收藏「${song.name}」吗？")
                        .setPositiveButton("确定") { _, _ ->
                            lifecycleScope.launch {
                                repository.removeFavorite(song.id)
                            }
                        }
                        .setNegativeButton("取消") { _, _ ->
                            songAdapter.notifyItemChanged(position)
                        }
                        .setOnCancelListener {
                            songAdapter.notifyItemChanged(position)
                        }
                        .show()
                }
            }
        })
        itemTouchHelper.attachToRecyclerView(rvSongs)
    }

    private fun confirmDeleteSelected() {
        val selected = viewModel.state.value.selectedIds
        if (selected.isEmpty()) return
        AlertDialog.Builder(requireContext())
            .setTitle("批量取消收藏")
            .setMessage("确定要取消收藏选中的 ${selected.size} 首歌曲吗？")
            .setPositiveButton("确定") { _, _ ->
                lifecycleScope.launch {
                    selected.forEach { id -> repository.removeFavorite(id) }
                    Logger.d(TAG, "batch removed ${selected.size} favorites")
                    viewModel.exitMultiSelect()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addSelectedToQueue() {
        val state = viewModel.state.value
        val selectedSongs = state.favorites.filter { it.id in state.selectedIds }
        if (selectedSongs.isEmpty()) return
        lifecycleScope.launch {
            repository.setPendingPlaylist(selectedSongs)
            val intent = Intent(requireContext(), MusicService::class.java).apply {
                action = MusicService.ACTION_PLAY_SONG
                putExtra("song", selectedSongs.first())
                putExtra("position", 0)
            }
            requireContext().startService(intent)
            Logger.d(TAG, "added ${selectedSongs.size} songs to queue")
            viewModel.exitMultiSelect()
        }
    }

    private fun showEmptyState() {
        rvSongs.visibility = View.GONE
        view?.findViewById<View>(R.id.layoutEmpty)?.visibility = View.VISIBLE
    }

    private fun hideEmptyState() {
        rvSongs.visibility = View.VISIBLE
        view?.findViewById<View>(R.id.layoutEmpty)?.visibility = View.GONE
    }

    private fun playSong(song: Song, position: Int) {
        repository.setPendingPlaylist(currentSongs.toList())
        val serviceIntent = Intent(requireContext(), MusicService::class.java).apply {
            action = MusicService.ACTION_PLAY_SONG
            putExtra("song", song)
            putExtra("position", position)
        }
        requireContext().startService(serviceIntent)
        startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", position)
        })
    }

    private fun toggleFavorite(song: Song, isFavorite: Boolean) {
        lifecycleScope.launch {
            if (isFavorite) repository.addFavorite(song) else repository.removeFavorite(song.id)
        }
    }

    companion object {
        private const val TAG = "FavoritesTabFragment"
    }
}
