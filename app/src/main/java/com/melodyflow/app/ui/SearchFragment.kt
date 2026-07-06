package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.google.android.material.chip.Chip
import com.google.android.material.search.SearchBar
import com.google.android.material.search.SearchView
import com.google.android.material.tabs.TabLayoutMediator
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.AlbumAdapter
import com.melodyflow.app.adapter.AlbumGroup
import com.melodyflow.app.adapter.SongAdapter
import com.melodyflow.app.data.SilentCacheManager
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.Logger
import com.melodyflow.app.viewmodel.SearchViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * MelodyFlow 3.0 搜索屏。
 *
 * 结构：
 * - MD3 SearchBar + SearchView 联动
 * - SearchView 内：搜索历史芯片横滑（可删除 / 清空）
 * - 主内容：热搜榜（无搜索词）/ 搜索结果 Tab+ViewPager2（有搜索词）
 * - 结果 Tab：歌曲 / 歌手 / 专辑 / 歌单
 *
 * 类名保留 `SearchFragment`，由 MainPagerAdapter 直接引用。
 */
class SearchFragment : Fragment() {

    private lateinit var searchBar: SearchBar
    private lateinit var searchView: SearchView
    private lateinit var historyAdapter: HistoryAdapter
    private lateinit var hotSearchAdapter: HotSearchAdapter

    private var currentSongResults = listOf<Song>()
    private val downloadingSongIds = mutableSetOf<String>()

    private val repository by lazy {
        (requireActivity().application as MelodyFlowApp).repository
    }

    private val viewModel: SearchViewModel by viewModels()

    private var searchDebounceJob: Job? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_search, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Logger.d(TAG, "onViewCreated")

        bindViews(view)
        setupSearchBar()
        setupHistory()
        setupHotSearch()
        observeViewModel()
    }

    private fun bindViews(view: View) {
        searchBar = view.findViewById(R.id.searchBar)
        searchView = view.findViewById(R.id.searchView)
    }

    private fun setupSearchBar() {
        searchView.setupWithSearchBar(searchBar)

        val searchEditText: EditText = searchView.editText
        searchEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch()
                true
            } else {
                false
            }
        }

        // ponytail: setOnKeyListener 只响应硬件键盘，软键盘不触发——改用 TextWatcher
        searchEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                searchDebounceJob?.cancel()
                val query = s?.toString()?.trim() ?: ""
                if (query.isEmpty()) return
                searchDebounceJob = lifecycleScope.launch {
                    delay(SEARCH_DEBOUNCE_MS)
                    if (searchEditText.text?.toString()?.trim() == query) {
                        performSearchInternal(query)
                    }
                }
            }
        })
    }

    private fun setupHistory() {
        historyAdapter = HistoryAdapter(
            onItemClick = { query ->
                searchView.editText.setText(query)
                searchView.editText.setSelection(query.length)
                performSearch(query)
            },
            onItemRemoveClick = { query ->
                viewModel.removeHistoryItem(query)
            },
            onClearAllClick = {
                viewModel.clearHistory()
            }
        )
        val rvHistory = searchView.findViewById<RecyclerView>(R.id.rvSearchHistory)
        rvHistory.adapter = historyAdapter
        rvHistory.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)

        searchView.findViewById<View>(R.id.btnClearHistory).setOnClickListener {
            viewModel.clearHistory()
        }
    }

    private fun setupHotSearch() {
        hotSearchAdapter = HotSearchAdapter { chart ->
            Logger.d(TAG, "hot search clicked: ${chart.name}")
            val intent = Intent(requireContext(), SongListActivity::class.java).apply {
                putExtra("chart_id", chart.id)
                putExtra("chart_name", chart.name)
                putExtra("chart_server", chart.server)
            }
            startActivity(intent)
        }
        val rvHot = requireView().findViewById<RecyclerView>(R.id.rvHotSearch)
        rvHot.adapter = hotSearchAdapter
        rvHot.layoutManager = LinearLayoutManager(requireContext())
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    updateHistory(state.searchHistory)
                    hotSearchAdapter.submitList(state.hotSearch)

                    if (state.query.isNotEmpty()) {
                        showResultsState(state)
                    } else {
                        showHotSearchState()
                    }
                }
            }
        }
    }

    private fun updateHistory(history: List<String>) {
        historyAdapter.submitList(history)
        val hasHistory = history.isNotEmpty()
        searchView.findViewById<View>(R.id.tvSearchHistory).visibility =
            if (hasHistory) View.VISIBLE else View.GONE
        searchView.findViewById<View>(R.id.rvSearchHistory).visibility =
            if (hasHistory) View.VISIBLE else View.GONE
        searchView.findViewById<View>(R.id.btnClearHistory).visibility =
            if (hasHistory) View.VISIBLE else View.GONE
        searchView.findViewById<View>(R.id.tvHistoryEmpty).visibility =
            if (hasHistory) View.GONE else View.VISIBLE
    }

    /** 无搜索词：显示热搜榜，隐藏结果区。 */
    private fun showHotSearchState() {
        val view = requireView()
        view.findViewById<View>(R.id.tvHotTitle).visibility = View.VISIBLE
        view.findViewById<View>(R.id.rvHotSearch).visibility = View.VISIBLE
        view.findViewById<View>(R.id.tabLayout).visibility = View.GONE
        view.findViewById<View>(R.id.viewPager).visibility = View.GONE
        view.findViewById<View>(R.id.layoutState).visibility = View.GONE
    }

    /** 有搜索词：显示结果 Tab + ViewPager2，按状态切换加载/空/内容。 */
    private fun showResultsState(state: com.melodyflow.app.viewmodel.SearchState) {
        val view = requireView()
        view.findViewById<View>(R.id.tvHotTitle).visibility = View.GONE
        view.findViewById<View>(R.id.rvHotSearch).visibility = View.GONE

        val tabLayout = view.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabLayout)
        val viewPager = view.findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.viewPager)
        val layoutState = view.findViewById<View>(R.id.layoutState)
        val progressBar =
            view.findViewById<com.google.android.material.progressindicator.CircularProgressIndicator>(R.id.progressBar)
        val tvState = view.findViewById<com.google.android.material.textview.MaterialTextView>(R.id.tvState)

        if (state.isLoading) {
            tabLayout.visibility = View.GONE
            viewPager.visibility = View.GONE
            layoutState.visibility = View.VISIBLE
            progressBar.visibility = View.VISIBLE
            tvState.text = getString(R.string.loading)
        } else {
            val total = state.results.size + state.artistResults.size + state.albumResults.size
            if (total == 0) {
                tabLayout.visibility = View.GONE
                viewPager.visibility = View.GONE
                layoutState.visibility = View.VISIBLE
                progressBar.visibility = View.GONE
                tvState.text = if (state.error != null) {
                    getString(R.string.error_network)
                } else {
                    getString(R.string.search_no_result)
                }
            } else {
                tabLayout.visibility = View.VISIBLE
                viewPager.visibility = View.VISIBLE
                layoutState.visibility = View.GONE
                setupResultsPager(viewPager, tabLayout)
                currentSongResults = state.results
            }
        }
    }

    private fun setupResultsPager(
        viewPager: androidx.viewpager2.widget.ViewPager2,
        tabLayout: com.google.android.material.tabs.TabLayout
    ) {
        if (viewPager.adapter == null) {
            viewPager.adapter = SearchResultsPagerAdapter(this)
            TabLayoutMediator(tabLayout, viewPager) { tab, position ->
                tab.text = when (position) {
                    0 -> "歌曲"
                    1 -> "歌手"
                    2 -> "专辑"
                    else -> ""
                }
            }.attach()
        }
    }

    private fun performSearchInternal(query: String) {
        if (query.isEmpty()) return
        searchDebounceJob?.cancel()
        viewModel.search(query)
    }

    private fun performSearch(query: String = searchView.editText.text.toString().trim()) {
        if (query.isEmpty()) return
        searchDebounceJob?.cancel()
        Logger.d(TAG, "performSearch: $query")
        viewModel.search(query)
        searchBar.title = query
        searchView.hide()
    }

    // ============ 播放 / 收藏 / 缓存（供 SearchResultListFragment 回调） ============

    fun playSong(song: Song, position: Int, playlist: List<Song>) {
        repository.setPendingPlaylist(playlist)
        startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", position)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
    }

    fun toggleFavorite(song: Song, isFavorite: Boolean) {
        lifecycleScope.launch {
            if (isFavorite) repository.addFavorite(song) else repository.removeFavorite(song.id)
        }
    }

    fun cacheSong(song: Song, adapter: SongAdapter) {
        downloadingSongIds.add(song.id)
        adapter.setDownloading(downloadingSongIds.toSet())
        lifecycleScope.launch {
            try {
                SilentCacheManager.cacheSong(
                    context = requireContext(),
                    song = song,
                    rootView = requireView()
                )
            } catch (e: Exception) {
                Logger.e(TAG, "cacheSong failed: ${e.message}", e)
            } finally {
                downloadingSongIds.remove(song.id)
            }
        }
    }

    companion object {
        private const val TAG = "SearchFragment"
        private const val SEARCH_DEBOUNCE_MS = 300L
    }

    // ============ 搜索结果 ViewPager2 适配器 ============

    private inner class SearchResultsPagerAdapter(fragment: Fragment) :
        FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = 3
        override fun createFragment(position: Int): Fragment =
            SearchResultListFragment.newInstance(position)
    }
}

// ============================================================
// 搜索结果列表 Fragment（ViewPager2 子页）
// 共享父 SearchFragment 的 SearchViewModel。
// ============================================================

class SearchResultListFragment : Fragment() {

    private lateinit var songAdapter: SongAdapter
    private var albumAdapter: AlbumAdapter? = null
    private lateinit var rvResults: RecyclerView
    private lateinit var tvEmpty: View

    private val parentSearchFragment: SearchFragment?
        get() = parentFragment as? SearchFragment

    private val viewModel: SearchViewModel by viewModels(ownerProducer = { requireParentFragment() })

    private val resultType: Int by lazy { arguments?.getInt(ARG_TYPE) ?: 0 }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.fragment_search_result_list, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        rvResults = view.findViewById(R.id.rvSearchResults)
        tvEmpty = view.findViewById(R.id.tvResultEmpty)

        if (resultType == 2) {
            // V20: 专辑 Tab——聚合为专辑卡片，点击播放整张专辑
            albumAdapter = AlbumAdapter { album, _ ->
                parentSearchFragment?.playSong(album.songs.first(), 0, album.songs)
            }
            rvResults.adapter = albumAdapter
        } else {
            songAdapter = SongAdapter(
                onItemClick = { song, position ->
                    val playlist = currentList()
                    parentSearchFragment?.playSong(song, position, playlist)
                },
                onFavoriteClick = { song, fav ->
                    parentSearchFragment?.toggleFavorite(song, fav)
                },
                onCacheClick = { song ->
                    parentSearchFragment?.cacheSong(song, songAdapter)
                },
                showCacheIndicator = true
            )
            rvResults.adapter = songAdapter
        }
        rvResults.layoutManager = LinearLayoutManager(requireContext())

        observeViewModel()
    }

    override fun onResume() {
        super.onResume()
        if (resultType != 2) songAdapter.refreshUnplayable()
    }

    private fun currentList(): List<Song> = when (resultType) {
        0 -> viewModel.state.value.results
        1 -> viewModel.state.value.artistResults
        else -> emptyList()
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    if (resultType == 2) {
                        val groups = groupByAlbum(state.albumResults)
                        if (groups.isEmpty()) {
                            rvResults.visibility = View.GONE
                            tvEmpty.visibility = View.VISIBLE
                        } else {
                            rvResults.visibility = View.VISIBLE
                            tvEmpty.visibility = View.GONE
                            albumAdapter?.submitList(groups)
                        }
                    } else {
                        val list = when (resultType) {
                            0 -> state.results
                            1 -> state.artistResults
                            else -> emptyList()
                        }
                        if (list.isEmpty()) {
                            rvResults.visibility = View.GONE
                            tvEmpty.visibility = View.VISIBLE
                        } else {
                            rvResults.visibility = View.VISIBLE
                            tvEmpty.visibility = View.GONE
                            songAdapter.submitList(list)
                            songAdapter.setCached(state.cachedSongIds)
                        }
                    }
                }
            }
        }
    }

    private fun groupByAlbum(songs: List<Song>): List<AlbumGroup> =
        songs.groupBy { it.album.ifBlank { "未知专辑" } }
            .map { (album, list) ->
                val first = list.first()
                AlbumGroup(
                    name = album,
                    artist = first.artist.ifBlank { "未知歌手" },
                    coverUrl = first.getCoverUrl(),
                    songs = list
                )
            }

    companion object {
        private const val ARG_TYPE = "result_type"
        fun newInstance(type: Int): SearchResultListFragment =
            SearchResultListFragment().apply {
                arguments = Bundle().apply { putInt(ARG_TYPE, type) }
            }
    }
}

// ============================================================
// 搜索历史适配器（Chip 风格，横滑）
// ============================================================

class HistoryAdapter(
    private val onItemClick: (String) -> Unit,
    private val onItemRemoveClick: (String) -> Unit,
    private val onClearAllClick: () -> Unit
) : ListAdapter<String, HistoryAdapter.HistoryViewHolder>(
    object : DiffUtil.ItemCallback<String>() {
        override fun areItemsTheSame(oldItem: String, newItem: String) = oldItem == newItem
        override fun areContentsTheSame(oldItem: String, newItem: String) = oldItem == newItem
    }
) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_search_history, parent, false) as Chip
        return HistoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class HistoryViewHolder(private val chip: Chip) : RecyclerView.ViewHolder(chip) {
        fun bind(query: String) {
            chip.text = query
            chip.setOnClickListener { onItemClick(query) }
            chip.setOnCloseIconClickListener { onItemRemoveClick(query) }
        }
    }
}

// ============================================================
// 热搜榜适配器（排名 + 名称 + 箭头）
// ============================================================

class HotSearchAdapter(
    private val onItemClick: (Chart) -> Unit
) : ListAdapter<Chart, HotSearchAdapter.ViewHolder>(
    object : DiffUtil.ItemCallback<Chart>() {
        override fun areItemsTheSame(oldItem: Chart, newItem: Chart) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Chart, newItem: Chart) = oldItem == newItem
    }
) {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_hot_search, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position), position)
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvRank: android.widget.TextView = itemView.findViewById(R.id.tvRank)
        private val tvName: android.widget.TextView = itemView.findViewById(R.id.tvHotName)

        fun bind(chart: Chart, position: Int) {
            tvRank.text = (position + 1).toString()
            tvName.text = chart.name
            // 前三名高亮为 primary，其余 onSurfaceVariant
            val rankColor = if (position < 3) {
                androidx.core.content.ContextCompat.getColor(itemView.context, R.color.primary)
            } else {
                val tv = android.util.TypedValue()
                itemView.context.theme.resolveAttribute(
                    com.google.android.material.R.attr.colorOnSurfaceVariant, tv, true
                )
                if (tv.resourceId != 0) {
                    androidx.core.content.ContextCompat.getColor(itemView.context, tv.resourceId)
                } else {
                    tv.data
                }
            }
            tvRank.setTextColor(rankColor)
            itemView.setOnClickListener { onItemClick(chart) }
        }
    }
}
