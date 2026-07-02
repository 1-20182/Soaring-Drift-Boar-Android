package com.melodyflow.app.ui

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textview.MaterialTextView
import com.melodyflow.app.R
import com.melodyflow.app.ai.DefaultSmartRouter
import com.melodyflow.app.ai.RecommendationRequest
import com.melodyflow.app.ai.RecommendationSource
import com.melodyflow.app.adapter.ChartAdapter
import com.melodyflow.app.databinding.FragmentHomeV3Binding
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.model.Chart
import com.melodyflow.app.recommendation.RecommendationMode
import com.melodyflow.app.recommendation.RecommendationResult
import com.melodyflow.app.util.Logger
import com.melodyflow.app.util.ResponsiveUtils
import com.melodyflow.app.viewmodel.HomeViewModel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * v3.0 响应式 HomeFragment 生产级实现。
 *
 * 关键差异（vs 旧 [HomeFragment]）：
 * - 使用 `fragment_home_v3.xml` 单套布局，无 layout-land 副本
 * - 通过 [ResponsiveUtils] 在运行时调整「每日推荐」网格列数
 * - 全部使用 MD3 主题 token，无硬编码色值
 * - 接入 [HomeViewModel] 的 StateFlow，统一处理加载 / 空 / 错误态
 *
 * 数据说明：
 * - 「排行榜」区使用现有 [ChartAdapter] + `state.charts`（真实数据）
 * - 「最近播放」「每日推荐」区暂复用 `state.charts` 作为视觉占位内容
 *   （[HomeViewModel] 当前未提供 recentPlayed / dailyRecommendations 字段，
 *   且受阶段约束不修改 ViewModel；待阶段 2-F 接入时扩展 ViewModel 数据源）
 *
 * **本类暂不接入 [com.melodyflow.app.adapter.MainPagerAdapter]**——
 * 阶段 2-F 统一替换旧 [HomeFragment] 时再切换。
 */
class HomeFragmentV3 : Fragment() {

    private var _binding: FragmentHomeV3Binding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()
    private val smartRouter by lazy { DefaultSmartRouter.getInstance(requireContext()) }
    private val repository by lazy { (requireActivity().application as com.melodyflow.app.MelodyFlowApp).repository }

    private lateinit var chartAdapter: ChartAdapter
    private lateinit var recentAdapter: HomeCardAdapter
    private lateinit var recommendAdapter: HomeCardAdapter
    private var currentRecommendMode: RecommendationMode = RecommendationMode.DAILY

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeV3Binding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Logger.d(TAG, "onViewCreated")

        updateGreeting()
        setupSwipeRefresh()
        setupRecyclerViews()
        setupRecommendModeToggle()
        applyResponsiveLayout()
        observeViewModel()
        observeRecentPlayed()

        // 首次加载数据
        viewModel.loadCharts()
        // 首次加载 AI 推荐（每日推荐场景）
        loadAiRecommendations(RecommendationMode.DAILY)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Logger.d(TAG, "onConfigurationChanged: orientation=${newConfig.orientation}")
        applyResponsiveLayout()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    // ============ 响应式布局 ============

    /**
     * 根据 [ResponsiveUtils] 重新设置「每日推荐」网格列数。
     * COMPACT=1 / MEDIUM=2 / EXPANDED=3。
     */
    private fun applyResponsiveLayout() {
        val ctx = requireContext()
        val sizeClass = ResponsiveUtils.getWindowSizeClass(ctx)
        val columns = ResponsiveUtils.recommendedColumns(ctx)
        // ponytail: V7-2 横屏左栏仅 40% 宽，固定 2 列避免卡片过窄；竖屏沿用响应式列数
        val spanCount = if (ResponsiveUtils.isLandscape(ctx)) 2 else columns
        Logger.d(
            TAG,
            "applyResponsiveLayout: sizeClass=$sizeClass, columns=$columns, spanCount=$spanCount, " +
                "landscape=${ResponsiveUtils.isLandscape(ctx)}, tablet=${ResponsiveUtils.isTablet(ctx)}"
        )
        (binding.rvRecommend.layoutManager as? GridLayoutManager)?.spanCount = spanCount
    }

    // ============ RecyclerView 配置 ============

    private fun setupRecyclerViews() {
        val ctx = requireContext()

        // 排行榜：纵向列表，复用现有 ChartAdapter
        chartAdapter = ChartAdapter { chart ->
            Logger.d(TAG, "chart clicked: ${chart.name}")
            openChartSongs(chart)
        }
        binding.rvCharts.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.VERTICAL, false)
            adapter = chartAdapter
            setHasFixedSize(false)
        }

        // 最近播放：横向滑动，固定宽度卡片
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

        // 每日推荐：网格，列数由 applyResponsiveLayout 动态设置
        recommendAdapter = HomeCardAdapter(
            fixedWidthDp = 0, // 0 = match_parent，填满网格 cell
            onItemClick = { chart ->
                Logger.d(TAG, "recommend card clicked: ${chart.name}")
                playSongById(chart.id, chart.name)
            }
        )
        binding.rvRecommend.apply {
            layoutManager = GridLayoutManager(ctx, ResponsiveUtils.recommendedColumns(ctx))
            adapter = recommendAdapter
            setHasFixedSize(false)
        }
    }

    // ============ 下拉刷新 ============

    private fun setupSwipeRefresh() {
        // 刷新指示器颜色跟随 MD3 colorPrimary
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
            viewModel.loadCharts()
            loadAiRecommendations(currentRecommendMode)
        }
    }

    // ============ AI 推荐三场景切换 ============

    private fun setupRecommendModeToggle() {
        binding.toggleRecommendMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.btnModeDaily -> RecommendationMode.DAILY
                R.id.btnModeSimilar -> RecommendationMode.SIMILAR
                R.id.btnModeRadio -> RecommendationMode.RADIO
                else -> RecommendationMode.DAILY
            }
            currentRecommendMode = mode
            loadAiRecommendations(mode)
        }
    }

    private fun loadAiRecommendations(mode: RecommendationMode) {
        val request = RecommendationRequest(
            mode = mode,
            limit = RECOMMEND_MAX,
            taskType = com.melodyflow.app.ai.TaskType.RECOMMENDATION_GENERATION
        )
        viewLifecycleOwner.lifecycleScope.launch {
            // 先显示来源标签
            val source = smartRouter.previewSource(request)
            binding.tvRecommendSource.text = "来源：${source.displayLabel}"

            val results = mutableListOf<RecommendationResult>()
            try {
                smartRouter.recommend(request).collect { routed ->
                    results.add(routed.result)
                    // 实时更新来源标签（降级时反映真实来源）
                    if (routed.fellBack) {
                        binding.tvRecommendSource.text =
                            "来源：${routed.source.displayLabel}（已降级）"
                    }
                    // 流式更新列表
                    recommendAdapter.submitList(results.toChartList())
                }
                if (results.isEmpty()) {
                    binding.tvRecommendSource.text = "暂无推荐，下拉刷新重试"
                }
            } catch (e: Exception) {
                Logger.e(TAG, "loadAiRecommendations failed: ${e.message}")
                binding.tvRecommendSource.text = "推荐加载失败：${e.message}"
            } finally {
                binding.swipeRefresh.isRefreshing = false
            }
        }
    }

    /** ponytail: RecommendationResult 转 Chart 复用 HomeCardAdapter，避免新建 Adapter。 */
    private fun List<RecommendationResult>.toChartList(): List<Chart> {
        return map { r ->
            Chart(
                id = r.songId.ifBlank { r.songName },
                name = r.songName,
                server = ""
            ).apply { picUrl = r.coverUrl }
        }
    }

    // ============ ViewModel 观察 ============

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    // 数据返回后停止下拉刷新动画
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

    /**
     * ponytail: 「最近播放」区订阅真实播放历史 Flow，HistoryEntity → Chart 复用 HomeCardAdapter。
     * 之前用 charts 占位导致用户看到「热歌榜/新歌榜」等榜单名而非真实最近播放的歌曲。
     * 复用现有 repository.getHistory() + Chart 模型，不引入新依赖、不新建 Adapter。
     */
    private fun observeRecentPlayed() {
        val repository = (requireActivity().application as com.melodyflow.app.MelodyFlowApp).repository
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
        Chart(id = id, name = "$name - $artist", server = "").apply { picUrl = pic }

    // ============ 状态切换 ============

    private fun showContent(charts: List<Chart>) {
        binding.layoutState.visibility = View.GONE
        binding.rvRecent.visibility = View.VISIBLE
        binding.rvRecommend.visibility = View.VISIBLE
        binding.rvCharts.visibility = View.VISIBLE

        chartAdapter.submitList(charts)
        // 最近播放数据源已切换到 repository.getHistory()（见 observeRecentPlayed），此处不再用 charts 占位
        // 每日推荐数据源已切换到 SmartRouter（见 loadAiRecommendations），此处不再覆盖

        // ponytail: Chart 模型无封面字段，异步加载每个榜单第一首歌的封面填入 chart.picUrl。
        // 复用 repository.getPlaylist()，不引入新依赖；填回后刷新对应 Adapter。
        loadChartCovers(charts)
    }

    private fun loadChartCovers(charts: List<Chart>) {
        val repository = (requireActivity().application as com.melodyflow.app.MelodyFlowApp).repository
        viewLifecycleOwner.lifecycleScope.launch {
            charts.forEach { chart ->
                launch {
                    try {
                        val songs = repository.getPlaylist(chart.id)
                        val firstCover = songs.firstOrNull()?.getCoverUrl()
                        if (!firstCover.isNullOrEmpty()) {
                            chart.picUrl = firstCover
                            // 重新提交以触发 Glide 加载封面
                            // ponytail: recentAdapter 数据源已切换到 getHistory()，此处不刷新
                            chartAdapter.submitList(charts.toList())
                        }
                    } catch (e: Exception) {
                        Logger.e(TAG, "loadChartCovers failed for ${chart.id}: ${e.message}")
                    }
                }
            }
        }
    }

    private fun showLoading() {
        binding.rvRecent.visibility = View.GONE
        binding.rvCharts.visibility = View.GONE
        // ponytail: rvRecommend 数据源独立（SmartRouter），不随 charts 状态隐藏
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

    /** 跳转到榜单歌曲列表，与旧 [HomeFragment] 行为一致。 */
    private fun openChartSongs(chart: Chart) {
        Logger.d(TAG, "openChartSongs: ${chart.name}")
        val intent = Intent(requireContext(), SongListActivity::class.java).apply {
            putExtra("chart_id", chart.id)
            putExtra("chart_name", chart.name)
            putExtra("chart_server", chart.server)
        }
        startActivity(intent)
    }

    /**
     * ponytail: 推荐/最近播放卡片是单曲，用 songId 查 Song 直接播放。
     * 不能复用 openChartSongs（那会用 songId 当榜单 ID 查 API，必然空）。
     */
    private fun playSongById(songId: String, songName: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val song = repository.getSongDetailById(songId)
            if (song != null) {
                repository.setPendingPlaylist(listOf(song))
                val serviceIntent = Intent(requireContext(), com.melodyflow.app.service.MusicService::class.java).apply {
                    action = com.melodyflow.app.service.MusicService.ACTION_PLAY_SONG
                    putExtra("song", song)
                    putExtra("position", 0)
                }
                requireContext().startService(serviceIntent)
                startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
                    putExtra("song", song)
                    putExtra("clickIndex", 0)
                })
            } else {
                android.widget.Toast.makeText(requireContext(), "无法播放：$songName", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ============ 紧凑卡片 Adapter（最近播放 / 每日推荐共用） ============

    /**
     * 紧凑卡片 Adapter：展示封面 + 歌名。
     * @param fixedWidthDp 固定宽度（dp），>0 时用于横滑场景；=0 时 match_parent 填满网格 cell
     */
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

    companion object {
        private const val TAG = "HomeFragmentV3"
        private const val RECENT_MAX = 5
        private const val RECOMMEND_MAX = 10
        private const val RECENT_CARD_WIDTH_DP = 160
    }
}
