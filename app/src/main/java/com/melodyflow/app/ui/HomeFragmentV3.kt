package com.melodyflow.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import com.google.android.material.chip.Chip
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
import com.melodyflow.app.ui.view.HomeDiscView
import com.melodyflow.app.util.BlurUtil
import com.melodyflow.app.util.Logger
import com.melodyflow.app.viewmodel.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private val RADIO_CACHE_TTL = 5 * 60 * 1000L

    // V21: 频谱条 BPM 分析器
    private var homeBeatAnalyzer: com.melodyflow.app.util.BeatAnalyzer? = null

    // ponytail: 缓存 nullable binding 视图引用，避免到处 !!
    private val heroBinding get() = binding.cardHero
    private val tvKicker get() = binding.tvKicker!!
    private val tvHomeTitle get() = binding.tvHomeTitle!!
    private val tvHomeSub get() = binding.tvHomeSub!!
    private val homeDiscView get() = binding.homeDiscView!!
    private val chipGroup get() = binding.chipGroup!!
    private val tvMarqueeFeedback get() = binding.tvMarqueeFeedback!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeV3Binding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        updateGreeting()
        setupChips()
        setupSwipeRefresh()
        setupRecyclerViews()
        setupDiscView()
        setupMosaicClicks()
        setupSoundTrailCard()
        setupMarqueeFeedback()
        observeViewModel()
        observeRecentPlayed()

        viewModel.loadCharts()
        loadRadio()

        // Hero blur background: observe current playing song
        observeNowPlayingForHeroBlur()

        // V22: Hero parallax — 背景随滚动偏移
        binding.contentScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            binding.ivHeroBg?.translationY = scrollY * 0.3f
        }

        // V21: 频谱条 BPM — 连接 BeatAnalyzer → HomeDiscView
        initHomeBeatAnalyzer()

        NeteaseAuthManager.addListener(neteaseAuthListener)
        QqAuthManager.addListener(qqAuthListener)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        homeBeatAnalyzer?.stop()
        homeBeatAnalyzer = null
        beatAnalyzerJob?.cancel()
        beatAnalyzerJob = null
        NeteaseAuthManager.removeListener(neteaseAuthListener)
        QqAuthManager.removeListener(qqAuthListener)
        _binding = null
    }

    private val neteaseAuthListener: (Boolean) -> Unit = { _ ->
        radioCacheTime = 0
        loadRadio()
    }
    private val qqAuthListener: (Boolean) -> Unit = { _ ->
        radioCacheTime = 0
        loadRadio()
    }

    // ============ Greeting (Mineradio hero style) ============

    // ponytail: 可爱活泼风格问候语——与 promote dialog 同语气
    private val morningGreetings = listOf(
        "早上好呀主人～☀️", "早安～新的一天开始啦！🌟", "早上好！今天也要元气满满哦～✨",
        "早安～微风和旋律都在等你呢！", "早上好呀～用一首歌唤醒今天吧！🎶"
    )
    private val noonGreetings = listOf(
        "中午好呀～该吃午饭啦！🍜", "午安～记得休息一下哦！💕", "中午好！吃饱了才有力气听歌呀～😋",
        "午安～让音乐陪你度过悠闲午休吧！", "中午好呀～饭后听首歌最舒服啦～💤"
    )
    private val afternoonGreetings = listOf(
        "下午好呀～来首好歌提提神？🎵", "午安～人家陪你度过下午时光！💖", "下午好！继续加油哦～🌟",
        "下午好～来杯下午茶配音乐如何？☕", "午后时光～让人家的旋律驱赶困意吧！"
    )
    private val eveningGreetings = listOf(
        "晚上好呀～今天辛苦啦！🌙", "晚上好～让人家陪你放松一下吧！✨", "晚上好！今晚想听什么歌呀？🎶",
        "晚上好～夜色温柔，音乐更配哦！", "晚安前再来一首吧～人家舍不得你走！🥺"
    )

    private val cuteSubs = listOf(
        "呜～人家准备了好多好歌，快来听嘛～🥺",
        "嘿！人家每天都在偷偷变乖哦～💖",
        "叮咚！你的小可爱已上线，随时准备唱歌给你听！🎵",
        "主人～让人家的旋律陪你度过每一刻吧！🌟",
        "嘘——偷偷告诉你，现在听歌心情会变好哦～💕",
        "今天的歌单已经准备好啦，人家超用心的！✨",
        "主人知道吗？每首歌都是人家精心挑选的哦～🐱",
        "呜呜…人家好想让你多听几首歌呀～拜托拜托！🥺"
    )

    // ponytail: 缓存当前时段的问候语和副标题，避免 onResume 频繁调用时 .random() 每次选不同内容导致文字闪烁
    private var cachedGreetingHour = -1
    private var cachedGreeting: String = ""
    private var cachedSub: String = ""

    private fun updateGreeting() {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        // ponytail: 同一时段内复用缓存，只在时段变化时重新随机
        if (hour != cachedGreetingHour) {
            cachedGreetingHour = hour
            cachedGreeting = when (hour) {
                in 5..10 -> morningGreetings.random()
                in 11..13 -> noonGreetings.random()
                in 14..17 -> afternoonGreetings.random()
                else -> eveningGreetings.random()
            }
            cachedSub = cuteSubs.random()
        }
        tvKicker.text = "MELODYFLOW"
        tvHomeTitle.text = cachedGreeting
        tvHomeSub.text = cachedSub
        // V4: 听歌统计 / 音迹报告 入口按钮
        binding.btnListeningStats?.setOnClickListener {
            startActivity(Intent(requireContext(), com.melodyflow.app.ui.listeningstats.ListeningStatsActivity::class.java))
        }
        binding.btnSoundTrail?.setOnClickListener {
            startActivity(Intent(requireContext(), com.melodyflow.app.ui.astrology.MusicAstrologyActivity::class.java))
        }
        // ponytail: 音乐时光机 + 情绪电台入口
        binding.cardTimeMachine?.setOnClickListener {
            startActivity(Intent(requireContext(), TimeMachineActivity::class.java))
        }
        binding.cardMoodRadio?.setOnClickListener {
            startActivity(Intent(requireContext(), MoodRadioActivity::class.java))
        }
    }

    // ============ Chip group (home-quick-row) ============

    private fun setupChips() {
        val tags = listOf("流行", "电子", "民谣", "摇滚", "R&B", "古典")
        chipGroup.removeAllViews()
        for (tag in tags) {
            val chip = Chip(requireContext()).apply {
                text = tag
                isClickable = true
                isCheckable = false
                setChipBackgroundColorResource(android.R.color.transparent)
                setChipStrokeColorResource(R.color.home_chip_text)
                chipStrokeWidth = 0.5f * resources.displayMetrics.density
                setTextColor(ContextCompat.getColor(context, R.color.home_chip_text))
                textSize = 11.5f
                chipMinHeight = 32f * resources.displayMetrics.density
                isCloseIconVisible = false
            }
            chipGroup.addView(chip)
            // V22: chip 弹性点击动画 + 跳转搜索页
            chip.setOnClickListener {
                it.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80)
                    .withEndAction {
                        it.animate().scaleX(1f).scaleY(1f)
                            .setDuration(200).setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
                    }.start()
                // ponytail: chip 点击 → 切到搜索页并搜索标签
                val activity = (requireActivity() as? MainActivity) ?: return@setOnClickListener
                activity.viewPager.setCurrentItem(1, true)
                activity.bottomNav?.selectedItemId = com.melodyflow.app.R.id.nav_search
                // 延迟一帧等搜索页 onResume 后再触发搜索
                it.postDelayed({
                    val searchFrag = activity.supportFragmentManager.findFragmentByTag("f1") as? SearchFragment
                    searchFrag?.performSearchFromExternal(tag)
                }, 300)
            }
        }
    }

    // ============ Disc view (landscape / wide only) ============

    private fun setupDiscView() {
        // ponytail: 竖屏和横屏都显示旋转唱片 + 频谱条
        homeDiscView.visibility = View.VISIBLE
    }

    fun setDiscCover(bitmap: Bitmap?) {
        if (_binding != null) {
            homeDiscView.setCoverBitmap(bitmap)
        }
    }

    // ============ Mosaic cell clicks ============

    private fun setupMosaicClicks() {
        binding.mosaicCell1!!.setOnClickListener {
            animateViewClick(it)
            binding.cardRadio?.performClick()
        }
        binding.mosaicCell2!!.setOnClickListener {
            animateViewClick(it)
            binding.rvRecent.scrollToPosition(0)
        }
        binding.mosaicCell3!!.setOnClickListener {
            animateViewClick(it)
            binding.rvCharts.scrollToPosition(0)
        }
    }

    /** ponytail: 视图点击缩放反馈 — 与 chip 动画一致 */
    private fun animateViewClick(v: View) {
        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80)
            .withEndAction {
                v.animate().scaleX(1f).scaleY(1f)
                    .setDuration(200).setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
            }.start()
    }

    private fun setupSoundTrailCard() {
        // TODO: 重新设计后开放入口
        binding.cardSoundTrail?.visibility = View.GONE
        // ponytail: 测试启用——原 GONE 导致一起听歌功能完全不可达（无其他启动路径）。
        // 天花板：仅重新显示入口并接线，Activity/Manager 实现未改；移除此块后入口再次消失。
        binding.cardListenTogether?.let { card ->
            card.visibility = View.VISIBLE
            card.setOnClickListener {
                startActivity(Intent(requireContext(), ListenTogetherActivity::class.java))
            }
        }
    }

    // ============ 反馈通道横幅 ============

    private fun setupMarqueeFeedback() {
        tvMarqueeFeedback.isSelected = true  // ponytail: marquee 必须设为 selected 才会滚动
        // ponytail: 呼吸动画——alpha 0.6↔1.0 + 轻微 scale，让横幅在 Hero 区"浮现"吸引视线
        // 天花板：scale 动画在 marquee TextView 上可能与滚动文字略有抖动；升级路径：只动 alpha
        val pulse = android.view.animation.AnimationUtils.loadAnimation(
            requireContext(), com.melodyflow.app.R.anim.feedback_banner_pulse
        )
        tvMarqueeFeedback.startAnimation(pulse)
        tvMarqueeFeedback.setOnClickListener { showFeedbackDialog() }
    }

    internal fun showFeedbackDialog() {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(requireContext())
        val ctx = dialog.context
        val dp = ctx.resources.displayMetrics.density

        val root = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (24 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
            // ponytail: 浅色玻璃背景（与项目玻璃风格一致），保证深色文字可读性
            background = android.graphics.drawable.GradientDrawable().apply {
                orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(0xFFF3EDF7.toInt(), 0xFFECE6F0.toInt(), 0xFFE6E0E9.toInt())
            }
        }

        // 标题
        val tvTitle = android.widget.TextView(ctx).apply {
            text = "反馈通道"
            setTextColor(ctx.getColor(com.melodyflow.app.R.color.mf_text_primary))
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        root.addView(tvTitle)

        // ponytail: 8dp 间距
        val spacer = android.view.View(ctx).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, (8 * dp).toInt()
            )
        }
        root.addView(spacer)

        // 选项卡片
        val options = listOf(
            Triple("QQ 群", "1070171969", { copyToClipboard("1070171969", "群号已复制到剪贴板") }),
            Triple("链接加入", "qm.qq.com/q/eDv9IMrsI2", {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://qm.qq.com/q/eDv9IMrsI2")))
            }),
            Triple("扫码加入", "扫描下方二维码", { /* 二维码已展示 */ })
        )

        options.forEach { (title, subtitle, action) ->
            val card = com.google.android.material.card.MaterialCardView(ctx).apply {
                cardElevation = 0f
                radius = 14f * dp
                setCardBackgroundColor(0x1A1D1B20)  // ponytail: 10% 深色，浅底上的玻璃质感
                strokeWidth = 0
                isClickable = true
                isFocusable = true
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * dp).toInt() }
                setOnClickListener { action() }
            }

            val content = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
            }

            content.addView(android.widget.TextView(ctx).apply {
                text = title
                setTextColor(ctx.getColor(com.melodyflow.app.R.color.mf_accent))
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            content.addView(android.widget.TextView(ctx).apply {
                text = subtitle
                setTextColor(ctx.getColor(com.melodyflow.app.R.color.mf_text_secondary))
                textSize = 12f
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (4 * dp).toInt() }
            })

            // "扫码加入" 卡片内嵌二维码图片
            if (title == "扫码加入") {
                content.addView(android.widget.ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_feedback_qrcode)
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        (180 * dp).toInt(), (180 * dp).toInt()
                    ).apply { topMargin = (12 * dp).toInt(); gravity = android.view.Gravity.CENTER }
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                })
            }

            card.addView(content)
            root.addView(card)
        }

        dialog.setContentView(root)
        dialog.show()
    }

    private fun copyToClipboard(text: String, toastMsg: String) {
        val clipboard = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("label", text))
        Toast.makeText(requireContext(), toastMsg, Toast.LENGTH_SHORT).show()
    }

    // ============ RecyclerView 配置 ============

    private fun setupRecyclerViews() {
        val ctx = requireContext()

        chartAdapter = ChartAdapter { chart ->
            Logger.d(TAG, "chart clicked: " + chart.name)
            openChartSongs(chart)
        }
        binding.rvCharts.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.VERTICAL, false)
            adapter = chartAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(4)
        }

        recentAdapter = HomeCardAdapter(
            fixedWidthDp = RECENT_CARD_WIDTH_DP,
            onItemClick = { chart ->
                Logger.d(TAG, "recent card clicked: " + chart.name)
                playSongById(chart.id, chart.name)
            }
        )
        binding.rvRecent.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
            adapter = recentAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(4)
        }

        binding.radioNetease.setOnClickListener {
            playRadioSource(neteaseRadioSongs, "netease")
        }
        binding.radioQq.setOnClickListener {
            playRadioSource(qqRadioSongs, "tencent")
        }
        binding.btnRadioRefresh!!.setOnClickListener {
            radioCacheTime = 0
            loadRadio()
        }
        binding.btnRadioLogin!!.setOnClickListener {
            val intent = if (NeteaseAuthManager.isLoggedIn()) {
                Intent(requireContext(), QqLoginActivity::class.java)
            } else {
                Intent(requireContext(), NeteaseLoginActivity::class.java)
            }
            startActivity(intent)
        }
        binding.btnQqRadioLogin!!.setOnClickListener {
            startActivity(Intent(requireContext(), QqLoginActivity::class.java))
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
        Chart(id = id, name = name + " - " + artist, server = source).apply { picUrl = pic }

    // ============ 状态切换 ============

    private fun showContent(charts: List<Chart>) {
        binding.layoutState.visibility = View.GONE
        binding.rvRecent.visibility = View.VISIBLE
        binding.rvCharts.visibility = View.VISIBLE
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
                        val firstCover = songs.firstOrNull { it.getCoverUrl().isNotBlank() }?.getCoverUrl()
                        if (!firstCover.isNullOrEmpty()) {
                            chartCoverCache[chart.id] = firstCover
                            chart.picUrl = firstCover
                        }
                    } catch (e: Exception) {
                        Logger.e(TAG, "loadChartCovers failed for " + chart.id + ": " + e.message)
                    }
                }
            }
            results.awaitAll()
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
        binding.tvState.text = "加载失败：" + message
        Logger.e(TAG, "load failed: " + message)
    }

    // ============ 点击跳转 ============

    private fun openChartSongs(chart: Chart) {
        Logger.d(TAG, "openChartSongs: " + chart.name)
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
                Toast.makeText(requireContext(), "无法播放：" + songName, Toast.LENGTH_SHORT).show()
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

    // ============ 个性电台 ============

    private fun loadRadio() {
        val radioNetease = binding.radioNetease
        val radioQq = binding.radioQq
        val cardRadioLogin = binding.cardRadioLogin!!
        val cardQqRadioLogin = binding.cardQqRadioLogin!!
        val btnRefresh = binding.btnRadioRefresh!!
        val tvRadioSub = binding.tvCardRadioSub!!
        val tvQqSub = binding.tvCardQqSub!!
        val neteaseLoggedIn = NeteaseAuthManager.isLoggedIn()
        val qqLoggedIn = QqAuthManager.isLoggedIn()

        if (!neteaseLoggedIn && !qqLoggedIn) {
            radioNetease.visibility = View.GONE
            radioQq.visibility = View.GONE
            binding.tvRadioNetease?.visibility = View.GONE
            binding.tvRadioQq?.visibility = View.GONE
            cardRadioLogin.visibility = View.VISIBLE
            cardQqRadioLogin.visibility = View.VISIBLE
            btnRefresh.visibility = View.GONE
            tvRadioSub.text = "登录后解锁个性电台"
            tvQqSub.text = "登录QQ音乐"
            return
        }
        cardRadioLogin.visibility = View.GONE
        cardQqRadioLogin.visibility = View.GONE
        btnRefresh.visibility = View.VISIBLE

        if (neteaseLoggedIn) {
            radioNetease.visibility = View.VISIBLE
            binding.tvRadioNetease?.visibility = View.VISIBLE
            tvRadioSub.text = "为你推荐的个性化音乐"
        } else {
            radioNetease.visibility = View.GONE
            binding.tvRadioNetease?.visibility = View.GONE
            tvRadioSub.text = "登录网易云音乐解锁"
        }

        if (qqLoggedIn) {
            radioQq.visibility = View.VISIBLE
            binding.tvRadioQq?.visibility = View.VISIBLE
            tvQqSub.text = "QQ音乐为你推荐"
        } else {
            radioQq.visibility = View.GONE
            binding.tvRadioQq?.visibility = View.GONE
            tvQqSub.text = "登录QQ音乐解锁"
        }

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
        if (songs.isEmpty()) {
            val tv = android.widget.TextView(container.context).apply {
                text = "暂无数据"
                setTextColor(ContextCompat.getColor(context, R.color.mf_text_tertiary))
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            container.addView(tv)
            return
        }
        val dp = container.resources.displayMetrics.density
        val coverSizePx = (72 * dp).toInt()
        val cornerRadius = 10f * dp
        val covers = songs.mapIndexed { i, song ->
            val iv = ImageView(container.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(coverSizePx, coverSizePx).apply {
                    gravity = Gravity.CENTER
                    marginStart = (i * 10 * dp).toInt()
                    topMargin = (i * 5 * dp).toInt()
                }
                rotation = (i - 1) * 5f
                elevation = (3 - i) * dp
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerRadius)
                    }
                }
                clipToOutline = true
            }
            val url = song.getCoverUrl()
            if (url.isNotBlank()) {
                Glide.with(container.context).load(url).centerCrop().into(iv)
            } else {
                iv.setImageResource(R.drawable.ic_music_note)
            }
            iv
        }
        covers.reversed().forEach { container.addView(it) }
    }

    private fun playRadioSource(songs: List<Song>, source: String) {
        if (songs.isEmpty()) {
            Toast.makeText(requireContext(), "电台数据加载中，请稍后重试", Toast.LENGTH_SHORT).show()
            return
        }
        repository.setPendingPlaylist(songs)
        val service = (requireActivity() as? MainActivity)?.musicService
        service?.isRadioMode = true
        service?.radioSource = source
        startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
            putExtra("song", songs.first())
            putExtra("clickIndex", 0)
            putExtra("radioSource", source) // V22: 传递电台源，确保 PlayerActivity setPlaylist 开启电台模式
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
    }

    // ============ Hero blur background ============

    /** ponytail: V21 频谱条 BPM — 连接 BeatAnalyzer → HomeDiscView。
     *  获取 MusicService audioSessionId，启动 BeatAnalyzer，
     *  beatLevel 分发给 HomeDiscView 驱动真实频谱动画。
     *  如果 service 未绑定或 audioSessionId==0，在 onResume 和 isPlayingFlow 中重试。 */
    private fun initHomeBeatAnalyzer() {
        val service = (activity as? MainActivity)?.musicService
        if (service != null) {
            tryStartBeatAnalyzer(service)
            observePlayingState(service)
        }
        // ponytail: service 未绑定时在 onResume 和 isPlayingFlow 中重试
    }

    private var beatAnalyzerJob: kotlinx.coroutines.Job? = null

    private fun observePlayingState(service: com.melodyflow.app.service.MusicService) {
        beatAnalyzerJob?.cancel()
        beatAnalyzerJob = viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                service.isPlayingFlow.collect { isPlaying ->
                    // ponytail: isPlaying 变 true 时，如果 Visualizer 未运行，立即重试
                    if (isPlaying && (homeBeatAnalyzer == null || !homeBeatAnalyzer!!.isRunning())) {
                        homeBeatAnalyzer?.stop()
                        homeBeatAnalyzer = null
                        tryStartBeatAnalyzer(service)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // ponytail: 热更新问候语
        updateGreeting()
        // ponytail: 检查 RECORD_AUDIO 权限——频谱 Visualizer 的硬性前提
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            if (activity?.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                androidx.core.app.ActivityCompat.requestPermissions(
                    requireActivity(),
                    arrayOf(android.Manifest.permission.RECORD_AUDIO),
                    1002
                )
                return  // 权限未授予，频谱无法启动，等下次 onResume
            }
        }
        // ponytail: 在 onResume 重试连接 BeatAnalyzer（service 可能在 Fragment onViewCreated 之后才绑定）
        val service = (activity as? MainActivity)?.musicService
        if (service != null && (homeBeatAnalyzer == null || !homeBeatAnalyzer!!.isRunning())) {
            homeBeatAnalyzer?.stop()
            homeBeatAnalyzer = null
            tryStartBeatAnalyzer(service)
            if (beatAnalyzerJob == null) observePlayingState(service)
        }
    }

    /**
     * ponytail: 尝试启动 BeatAnalyzer。
     * 如果 audioSessionId==0（MediaPlayer 还没 prepare 完成），
     * 不轮询等待，依赖 observePlayingState 在 isPlaying 变 true 时重试。
     */
    private fun tryStartBeatAnalyzer(service: com.melodyflow.app.service.MusicService) {
        val audioSessionId = service.getAudioSessionId()
        val isPrepared = service.isPrepared()
        val isPlaying = service.isPlaying()
        android.util.Log.w("HomeFragment", "tryStartBeatAnalyzer: audioSessionId=$audioSessionId, isPrepared=$isPrepared, isPlaying=$isPlaying, existing=${homeBeatAnalyzer != null}")
        if (audioSessionId == 0) {
            // ponytail: MediaPlayer 还没准备好，不轮询——等 isPlayingFlow 回调自动重试
            android.util.Log.i("HomeFragment", "BeatAnalyzer: audioSessionId=0, waiting for isPlayingFlow callback")
            return
        }
        doStartBeatAnalyzer(audioSessionId)
    }

    private fun doStartBeatAnalyzer(audioSessionId: Int) {
        homeBeatAnalyzer?.stop()
        homeBeatAnalyzer = null
        val analyzer = com.melodyflow.app.util.BeatAnalyzer()
        analyzer.setListener(object : com.melodyflow.app.util.BeatAnalyzer.BeatListener {
            override fun onBeatLevel(level: Float) {
                if (_binding != null) {
                    homeDiscView.setBeatLevel(level)
                }
            }
            override fun onFftBands(bands: FloatArray) {
                if (_binding != null) {
                    homeDiscView.setFftBands(bands)
                }
            }
        })
        val success = analyzer.start(audioSessionId)
        if (success) {
            homeBeatAnalyzer = analyzer
            android.util.Log.w("HomeFragment", "BeatAnalyzer started successfully with sessionId=$audioSessionId")
        } else {
            // ponytail: Visualizer 初始化失败，不赋值 homeBeatAnalyzer，
            // 这样 isPlayingFlow 回调会重新触发 tryStartBeatAnalyzer
            android.util.Log.w("HomeFragment", "BeatAnalyzer failed to start with sessionId=$audioSessionId, will retry on next isPlaying event")
        }
    }

    /** ponytail: Observe MusicService.currentSongFlow to update hero blur + disc cover + sleeve info. Ceiling: relies on activity cast. */
    private fun observeNowPlayingForHeroBlur() {
        val service = (activity as? MainActivity)?.musicService ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                service.currentSongFlow.collect { song ->
                    val url = song?.getCoverUrl()
                    if (!url.isNullOrBlank()) {
                        loadHeroBlur(url)
                        // ponytail: 同步更新唱片封面
                        loadDiscCover(url)
                    } else {
                        // ponytail: 无封面时清除旧封面，避免切歌后显示上一首封面
                        homeDiscView.setCoverBitmap(null)
                    }
                    // ponytail: 同步更新 sleeve 歌曲信息
                    if (_binding != null) {
                        homeDiscView.setSongInfo(song?.name, song?.artist)
                    }
                    // ponytail: 切歌时 stop 旧 BeatAnalyzer，等 isPlayingFlow 回调自动重启
                    // 不在此处 tryStart——新歌可能还没 prepare，audioSessionId 不可用
                    if (song != null && homeBeatAnalyzer != null) {
                        homeBeatAnalyzer?.stop()
                        homeBeatAnalyzer = null
                    }
                }
            }
        }
    }

    private fun loadDiscCover(coverUrl: String) {
        if (_binding == null) return
        if (coverUrl.isBlank()) {
            homeDiscView.setCoverBitmap(null)
            return
        }
        Glide.with(this)
            .asBitmap()
            .load(coverUrl)
            .override(240, 240)
            .centerCrop()
            .into(object : com.bumptech.glide.request.target.CustomTarget<Bitmap>() {
                override fun onResourceReady(resource: Bitmap, transition: com.bumptech.glide.request.transition.Transition<in Bitmap>?) {
                    homeDiscView.setCoverBitmap(resource)
                }
                override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {
                    homeDiscView.setCoverBitmap(null)
                }
                override fun onLoadFailed(errorDrawable: android.graphics.drawable.Drawable?) {
                    homeDiscView.setCoverBitmap(null)
                }
            })
    }

    private fun loadHeroBlur(coverUrl: String) {
        val iv = _binding?.ivHeroBg ?: return
        Glide.with(this)
            .load(coverUrl)
            .centerCrop()
            .into(object : com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>() {
                override fun onResourceReady(
                    resource: android.graphics.drawable.Drawable,
                    transition: com.bumptech.glide.request.transition.Transition<in android.graphics.drawable.Drawable>?
                ) {
                    (resource as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { bmp ->
                        viewLifecycleOwner.lifecycleScope.launch {
                            val blurred = withContext(Dispatchers.IO) {
                                BlurUtil.blurCover(bmp, sampleSize = 8, brightness = 0.22f, saturation = 1.6f)
                            }
                            _binding?.ivHeroBg?.setImageBitmap(blurred)
                        }
                    }
                }
                override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {
                    _binding?.ivHeroBg?.setImageDrawable(null)
                }
            })
    }

    companion object {
        private const val TAG = "HomeFragmentV3"
        private const val RECENT_MAX = 5
        private const val RECENT_CARD_WIDTH_DP = 130
    }
}