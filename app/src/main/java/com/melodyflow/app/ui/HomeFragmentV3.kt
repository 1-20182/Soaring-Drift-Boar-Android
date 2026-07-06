package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textview.MaterialTextView
import com.melodyflow.app.R
import com.melodyflow.app.adapter.ChartAdapter
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.databinding.FragmentHomeV3Binding
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.Logger
import com.melodyflow.app.viewmodel.HomeViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class HomeFragmentV3 : Fragment() {

    private var _binding: FragmentHomeV3Binding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()
    private val repository by lazy { (requireActivity().application as com.melodyflow.app.MelodyFlowApp).repository }

    private lateinit var chartAdapter: ChartAdapter
    private lateinit var recentAdapter: HomeCardAdapter
    private var neteaseRadioSongs: List<Song> = emptyList()
    private var qqRadioSongs: List<Song> = emptyList()

    // ponytail: 内存缓存，避免重复 API 调用
    private val chartCoverCache = mutableMapOf<String, String>()
    private var radioCacheTime: Long = 0
    private val RADIO_CACHE_TTL = 5 * 60 * 1000L // 5 分钟

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeV3Binding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        updateGreeting()
        setupSwipeRefresh()
        setupRecyclerViews()
        observeViewModel()
        observeRecentPlayed()

        viewModel.loadCharts()
        loadRadio()

        NeteaseAuthManager.addListener(neteaseAuthListener)
        QqAuthManager.addListener(qqAuthListener)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        NeteaseAuthManager.removeListener(neteaseAuthListener)
        QqAuthManager.removeListener(qqAuthListener)
        _binding = null
    }

    private val neteaseAuthListener: (Boolean) -> Unit = { _ ->
        radioCacheTime = 0 // 登录状态变化，强制刷新
        loadRadio()
    }
    private val qqAuthListener: (Boolean) -> Unit = { _ ->
        radioCacheTime = 0
        loadRadio()
    }

    // ============ RecyclerView 配置 ============

    private fun setupRecyclerViews() {
        val ctx = requireContext()

        chartAdapter = ChartAdapter { chart ->
            Logger.d(TAG, "chart clicked: ${chart.name}")
            openChartSongs(chart)
        }
        binding.rvCharts.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.VERTICAL, false)
            adapter = chartAdapter
            setHasFixedSize(false)
        }

        recentAdapter = HomeCardAdapter(
            fixedWidthDp = RECENT_CARD_WIDTH_DP,
            onItemClick = { chart ->
                Logger.d(TAG, "recent card clicked: ${chart.name}")
                playSongById(chart.id, chart.name)
            }
        )
        binding.rvRecent.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
            adapter = recentAdapter
            setHasFixedSize(false)
        }

        binding.radioNetease?.setOnClickListener { playRadioSource(neteaseRadioSongs) }
        binding.radioQq?.setOnClickListener { playRadioSource(qqRadioSongs) }
        binding.btnRadioRefresh?.setOnClickListener {
            radioCacheTime = 0
            loadRadio()
        }
        binding.btnRadioLogin?.setOnClickListener {
            val intent = if (NeteaseAuthManager.isLoggedIn()) {
                Intent(requireContext(), QqLoginActivity::class.java)
            } else {
                Intent(requireContext(), NeteaseLoginActivity::class.java)
            }
            startActivity(intent)
        }
    }

    // ============ 下拉刷新 ============

    private fun setupSwipeRefresh() {
        val typedValue = android.util.TypedValue()
        requireContext().theme.resolveAttribute(android.R.attr.colorPrimary, typedValue, true)
        val primaryColor = if (typedValue.resourceId != 0) {
            ContextCompat.getColor(requireContext(), typedValue.resourceId)
        } else {
            typedValue.data
        }
        binding.swipeRefresh.setColorSchemeColors(primaryColor)

        binding.swipeRefresh.setOnRefreshListener {
            Logger.d(TAG, "swipe refresh triggered")
            radioCacheTime = 0
            chartCoverCache.clear()
            viewModel.loadCharts()
            loadRadio()
        }
    }

    // ============ ViewModel 观察 ============

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    binding.swipeRefresh.isRefreshing = false
                    val charts = state.charts
                    when {
                        charts.isNotEmpty() -> showContent(charts)
                        state.isLoading -> showLoading()
                        state.error != null -> showError(state.error)
                        else -> showEmpty()
                    }
                }
            }
        }
    }

    private fun observeRecentPlayed() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.getHistory().collectLatest { history ->
                    val charts = history
                        .sortedByDescending { it.lastPlayedAt }
                        .take(RECENT_MAX)
                        .map { it.toChart() }
                    recentAdapter.submitList(charts)
                }
            }
        }
    }

    private fun HistoryEntity.toChart(): Chart =
        Chart(id = id, name = "$name - $artist", server = source).apply { picUrl = pic }

    // ============ 状态切换 ============

    private fun showContent(charts: List<Chart>) {
        binding.layoutState.visibility = View.GONE
        binding.rvRecent.visibility = View.VISIBLE
        binding.rvCharts.visibility = View.VISIBLE
        // ponytail: 先用缓存封面填入，再异步补全缺失的
        charts.forEach { chart ->
            chartCoverCache[chart.id]?.let { chart.picUrl = it }
        }
        chartAdapter.submitList(charts.toList())
        loadChartCovers(charts)
    }

    private fun loadChartCovers(charts: List<Chart>) {
        val missing = charts.filter { !chartCoverCache.containsKey(it.id) && it.picUrl.isNullOrBlank() }
        if (missing.isEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch {
            val results = missing.map { chart ->
                async {
                    try {
                        val source = MusicSource.entries.find { it.server == chart.server }
                        val songs = repository.getPlaylist(chart.id, source)
                        val firstCover = songs.firstOrNull()?.getCoverUrl()
                        if (!firstCover.isNullOrEmpty()) {
                            chartCoverCache[chart.id] = firstCover
                            chart.picUrl = firstCover
                        }
                    } catch (e: Exception) {
                        Logger.e(TAG, "loadChartCovers failed for ${chart.id}: ${e.message}")
                    }
                }
            }
            results.awaitAll()
            // ponytail: 合并为一次提交，避免 N 次全量 diff
            chartAdapter.submitList(charts.toList())
        }
    }

    private fun showLoading() {
        binding.rvRecent.visibility = View.GONE
        binding.rvCharts.visibility = View.GONE
        binding.layoutState.visibility = View.VISIBLE
        binding.progressBar.visibility = View.VISIBLE
        binding.tvState.text = "加载中…"
    }

    private fun showEmpty() {
        binding.rvRecent.visibility = View.GONE
        binding.rvCharts.visibility = View.GONE
        binding.layoutState.visibility = View.VISIBLE
        binding.progressBar.visibility = View.GONE
        binding.tvState.text = "暂无数据"
    }

    private fun showError(message: String) {
        binding.rvRecent.visibility = View.GONE
        binding.rvCharts.visibility = View.GONE
        binding.layoutState.visibility = View.VISIBLE
        binding.progressBar.visibility = View.GONE
        binding.tvState.text = "加载失败：$message"
        Logger.e(TAG, "load failed: $message")
    }

    // ============ Greeting ============

    private fun updateGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when (hour) {
            in 5..10 -> "早上好"
            in 11..13 -> "中午好"
            in 14..17 -> "下午好"
            else -> "晚上好"
        }
        binding.tvGreeting.text = greeting
        val dateFmt = SimpleDateFormat("M月d日 E", Locale.CHINA)
        binding.tvDate.text = dateFmt.format(Date())
    }

    // ============ 点击跳转 ============

    private fun openChartSongs(chart: Chart) {
        Logger.d(TAG, "openChartSongs: ${chart.name}")
        val intent = Intent(requireContext(), SongListActivity::class.java).apply {
            putExtra("chart_id", chart.id)
            putExtra("chart_name", chart.name)
            putExtra("chart_server", chart.server)
        }
        startActivity(intent)
    }

    private fun playSongById(songId: String, songName: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val song = repository.getHistorySongById(songId)
                ?: repository.getSongDetailById(songId)
            if (song != null) {
                repository.setPendingPlaylist(listOf(song))
                startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
                    putExtra("song", song)
                    putExtra("clickIndex", 0)
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            } else {
                Toast.makeText(requireContext(), "无法播放：$songName", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ============ 紧凑卡片 Adapter ============

    private inner class HomeCardAdapter(
        private val fixedWidthDp: Int,
        private val onItemClick: (Chart) -> Unit
    ) : ListAdapter<Chart, HomeCardAdapter.CardViewHolder>(ChartAdapter.ChartDiffCallback()) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_home_card, parent, false)
            if (fixedWidthDp > 0) {
                val density = parent.resources.displayMetrics.density
                val widthPx = (fixedWidthDp * density).toInt()
                view.layoutParams = RecyclerView.LayoutParams(widthPx, RecyclerView.LayoutParams.WRAP_CONTENT)
            }
            return CardViewHolder(view)
        }

        override fun onBindViewHolder(holder: CardViewHolder, position: Int) {
            holder.bind(getItem(position))
        }

        inner class CardViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val ivCover: ImageView = itemView.findViewById(R.id.ivCardCover)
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

    // ============ 个性电台 ============

    private fun loadRadio() {
        val radioNetease = binding.radioNetease ?: return
        val radioQq = binding.radioQq ?: return
        val cardRadioLogin = binding.cardRadioLogin
        val neteaseLoggedIn = NeteaseAuthManager.isLoggedIn()
        val qqLoggedIn = QqAuthManager.isLoggedIn()

        if (!neteaseLoggedIn && !qqLoggedIn) {
            radioNetease.visibility = View.GONE
            radioQq.visibility = View.GONE
            binding.tvRadioNetease?.visibility = View.GONE
            binding.tvRadioQq?.visibility = View.GONE
            cardRadioLogin?.visibility = View.VISIBLE
            return
        }
        cardRadioLogin?.visibility = View.GONE
        radioNetease.visibility = if (neteaseLoggedIn) View.VISIBLE else View.GONE
        binding.tvRadioNetease?.visibility = if (neteaseLoggedIn) View.VISIBLE else View.GONE
        radioQq.visibility = if (qqLoggedIn) View.VISIBLE else View.GONE
        binding.tvRadioQq?.visibility = if (qqLoggedIn) View.VISIBLE else View.GONE

        // ponytail: 5分钟内使用缓存，避免频繁 API 调用
        val cacheValid = System.currentTimeMillis() - radioCacheTime < RADIO_CACHE_TTL
        if (cacheValid && (neteaseRadioSongs.isNotEmpty() || qqRadioSongs.isNotEmpty())) {
            if (neteaseLoggedIn) renderStackedCovers(radioNetease, neteaseRadioSongs.take(3))
            if (qqLoggedIn) renderStackedCovers(radioQq, qqRadioSongs.take(3))
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val neteaseSongs = mutableListOf<Song>()
            val qqSongs = mutableListOf<Song>()
            if (neteaseLoggedIn) {
                try {
                    val result = repository.getPersonalFmWeapi()
                    if (result is ApiResult.Success) neteaseSongs.addAll(result.data)
                } catch (_: Exception) {}
            }
            if (qqLoggedIn) {
                try {
                    val result = repository.getQqRadio()
                    if (result is ApiResult.Success) qqSongs.addAll(result.data)
                } catch (_: Exception) {}
            }
            neteaseRadioSongs = neteaseSongs
            qqRadioSongs = qqSongs
            radioCacheTime = System.currentTimeMillis()
            if (neteaseLoggedIn) renderStackedCovers(radioNetease, neteaseSongs.take(3))
            if (qqLoggedIn) renderStackedCovers(radioQq, qqSongs.take(3))
        }
    }

    private fun renderStackedCovers(container: FrameLayout, songs: List<Song>) {
        container.removeAllViews()
        if (songs.isEmpty()) return
        val dp = container.resources.displayMetrics.density
        val coverSizePx = (72 * dp).toInt()
        val covers = songs.mapIndexed { i, song ->
            MaterialCardView(container.context).apply {
                radius = 10f * dp
                cardElevation = (3 - i) * dp
                layoutParams = FrameLayout.LayoutParams(coverSizePx, coverSizePx).apply {
                    gravity = Gravity.CENTER
                    marginStart = (i * 10 * dp).toInt()
                    topMargin = (i * 5 * dp).toInt()
                }
                rotation = (i - 1) * 5f
                val iv = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                }
                val url = song.getCoverUrl()
                if (url.isNotBlank()) {
                    Glide.with(context).load(url).centerCrop().into(iv)
                } else {
                    iv.setImageResource(R.drawable.ic_music_note)
                }
                addView(iv)
            }
        }
        covers.reversed().forEach { container.addView(it) }
    }

    private fun playRadioSource(songs: List<Song>) {
        if (songs.isEmpty()) return
        repository.setPendingPlaylist(songs)
        startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
            putExtra("song", songs.first())
            putExtra("clickIndex", 0)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
    }

    companion object {
        private const val TAG = "HomeFragmentV3"
        private const val RECENT_MAX = 5
        private const val RECENT_CARD_WIDTH_DP = 130
    }
}
