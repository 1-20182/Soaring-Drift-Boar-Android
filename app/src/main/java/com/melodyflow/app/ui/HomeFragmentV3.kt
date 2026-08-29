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
import androidx.recyclerview.widget.DiffUtil
import android.view.animation.AnimationUtils
import com.bumptech.glide.Glide
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.textview.MaterialTextView
import com.melodyflow.app.BuildConfig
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
import com.melodyflow.app.ui.mood.TimeMoodPolicy
import com.melodyflow.app.ui.view.HomeDiscView
import com.melodyflow.app.ui.view.lga.LgaMotion
import com.melodyflow.app.util.BlurUtil
import com.melodyflow.app.util.Logger
import com.melodyflow.app.util.pressScale
import com.melodyflow.app.viewmodel.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class HomeFragmentV3 : Fragment() {

    private var _binding: FragmentHomeV3Binding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()
    private val repository by lazy { (requireActivity().application as com.melodyflow.app.MelodyFlowApp).repository }

    private lateinit var chartAdapter: ChartAdapter
    private lateinit var recentAdapter: HomeCardAdapter
    private lateinit var moodAdapter: MoodRecommendAdapter
    private var neteaseRadioSongs: List<Song> = emptyList()
    private var qqRadioSongs: List<Song> = emptyList()

    // ponytail: 内存缓存，避免重复 API 调用
    private val chartCoverCache = mutableMapOf<String, String>()
    private var radioCacheTime: Long = 0
    private val RADIO_CACHE_TTL = 5 * 60 * 1000L

    // 电台骨架屏：每个容器一条流光动画句柄（tag 标记占位状态）
    private val radioSkeletonAnims = mutableMapOf<FrameLayout, android.animation.ValueAnimator?>()
    private val SKELETON_TAG = "radio_skeleton"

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

    // LGA：Hero 玻璃扫光（12s 划过一次，DESIGN.md §6 --dur-loop-sheen）
    private var heroSheenAnim: android.animation.ValueAnimator? = null

    /** LGA 1.2：Hero 模糊底呼吸（scale 1.40→1.44 · 8s · L0），随 viewLifecycle 释放 */
    private var heroBlurAnim: android.animation.ValueAnimator? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeV3Binding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // J4: 首帧只绑定「首屏可见内容」；非首屏交互/后台增强延后到首帧布局之后执行，
        // 缩短首帧 measure/layout（第 8 轮真机实测 DrawStart−PerformTraversalsStart = 1.18s）。
        // LGA 1.1：极光背景常驻漂移（reducedMotion 时 start() 内部自动降级为静态渲染）
        binding.auroraBg?.start()
        updateGreeting()
        setupSectionHeads()
        setupChips()
        setupSwipeRefresh()
        setupRecyclerViews()
        setupMoodRecommend()
        setupDiscView()
        observeViewModel()
        observeRecentPlayed()

        viewModel.loadCharts()
        loadRadio()
        loadMoodRecommend()

        // J4: 以下非首帧必需项延后执行（一次主线程排队，首帧后毫秒级完成）：
        // 事件绑定/反馈横幅/BeatAnalyzer 均不参与首帧显示，延后无感知；
        // 快速退出时 isAdded 检查避免 post 回调在 destroy 后 addListener 泄漏。
        // observeNowPlayingForHeroBlur 保留同步：首帧唱片封面/英雄模糊背景依赖它
        view.post {
            if (!isAdded || _binding == null) return@post
            setupSoundTrailCard()
            setupMarqueeFeedback()
            setupTopBar()
            setupHeroSheen()
            setupHeroBlurBreath()
            setupTogetherCard()
            setupEnterReveal()
            initHomeBeatAnalyzer()
            NeteaseAuthManager.addListener(neteaseAuthListener)
            QqAuthManager.addListener(qqAuthListener)
            playHomeEntrance()
        }

        // Hero blur background: observe current playing song
        observeNowPlayingForHeroBlur()

        // V22: Hero parallax — 背景随滚动偏移；LGA：TopBarGlass 滚动迟滞（8px 进 / 4px 出，原型 1.4）
        var topBarScrolled = false
        binding.contentScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            binding.ivHeroBg?.translationY = scrollY * 0.3f
            val bar = binding.topBar ?: return@setOnScrollChangeListener
            val ctx = requireContext()
            if (!topBarScrolled && scrollY > 8) {
                topBarScrolled = true
                bar.animate().alpha(1f).setDuration(LgaMotion.DUR_MEDIUM)
                    .setInterpolator(LgaMotion.standard(ctx)).start()
            } else if (topBarScrolled && scrollY < 4) {
                topBarScrolled = false
                // ① 顶栏始终可见：仅轻微弱化到 0.85f，不再降到 0（反馈入口在顶端保持可点）
                bar.animate().alpha(0.85f).setDuration(LgaMotion.DUR_MEDIUM)
                    .setInterpolator(LgaMotion.standard(ctx)).start()
            }
        }
        prepareHomeEntrance()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        homeBeatAnalyzer?.stop()
        homeBeatAnalyzer = null
        beatAnalyzerJob?.cancel()
        beatAnalyzerJob = null
        heroSheenAnim?.cancel()
        heroSheenAnim = null
        heroBlurAnim?.cancel()
        heroBlurAnim = null
        radioSkeletonAnims.values.forEach { it?.cancel() }
        radioSkeletonAnims.clear()
        _binding?.auroraBg?.stop()
        NeteaseAuthManager.removeListener(neteaseAuthListener)
        QqAuthManager.removeListener(qqAuthListener)
        _binding = null
    }

    // ============ LGA：区块标题（.sec-head，原型屏① 6 个） ============

    private fun setupSectionHeads() {
        // 顺序与原型一致：电台 / 音迹 / 时光机 / 一起听歌 / 最近播放 / 排行榜
        bindSectionHead(binding.headRadio, "电台", "全部") {
            binding.cardRadio?.performClick()
        }
        bindSectionHead(binding.headTrail, "音迹", "查看") {
            startActivity(Intent(requireContext(), com.melodyflow.app.ui.astrology.MusicAstrologyActivity::class.java))
        }
        bindSectionHead(binding.headTimeMachine, "时光机", "更多") {
            startActivity(Intent(requireContext(), TimeMachineActivity::class.java))
        }
        bindSectionHead(binding.headTogether, "一起听歌", "房间") {
            startActivity(Intent(requireContext(), ListenTogetherActivity::class.java))
        }
        bindSectionHead(binding.headRecent, "最近播放", "全部") {
            (requireActivity() as? MainActivity)?.let { act ->
                act.viewPager.setCurrentItem(2, true)
                act.bottomNav?.selectedItemId = R.id.nav_library
            }
        }
        bindSectionHead(binding.headCharts, "排行榜", "完整榜单") {
            binding.rvCharts.scrollToPosition(0)
        }
        // ⑥-B 此刻心情：右上角"换一批"重新按当前时段搜一批
        bindSectionHead(
            binding.headMoodRecommend,
            getString(R.string.mood_recommend_title),
            getString(R.string.mood_recommend_more)
        ) {
            loadMoodRecommend()
        }
    }

    private fun bindSectionHead(
        head: com.melodyflow.app.databinding.LgaSectionHeadBinding?,
        title: String,
        more: String,
        onMore: () -> Unit
    ) {
        head ?: return
        head.tvSectionTitle.text = title
        head.tvSectionMore.text = more
        head.tvSectionMore.setOnClickListener { onMore() }
    }

    // ============ LGA：TopBarGlass ============

    private fun setupTopBar() {
        // ① 顶栏常驻可见（设计稿要求反馈/设置入口在页面顶端可见，不再隐藏）
        binding.topBar?.alpha = 1f
        // LGA 1.12：IconButtonGlass 点击 rippleOut（scale→2.6 / opacity→0，620ms decelerate，L2）
        binding.btnTopFeedback?.apply {
            com.melodyflow.app.ui.view.lga.LgaMotion.attachPressIcon(this)
            setOnClickListener { showFeedbackDialog() }
        }
        binding.btnTopSettings?.apply {
            com.melodyflow.app.ui.view.lga.LgaMotion.attachPressIcon(this)
            setOnClickListener {
                startActivity(Intent(requireContext(), SettingsActivity::class.java))
            }
        }
    }

    // ============ LGA：Hero 玻璃扫光 ============

    private fun setupHeroSheen() {
        val sheen = binding.heroSheen ?: return
        val hero = binding.cardHero ?: return
        // 无障碍降级：关闭动画时不跑扫光（DESIGN.md §6）
        if (com.melodyflow.app.ui.view.lga.LgaMotion.loopMotionOff(requireContext())) {
            sheen.visibility = View.GONE
            return
        }
        sheen.rotation = -18f
        heroSheenAnim?.cancel()
        heroSheenAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = resources.getInteger(R.integer.lga_dur_loop_sheen).toLong()
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = com.melodyflow.app.ui.view.lga.LgaMotion.standard(requireContext())
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                // 原型 sweep：0→62% 移动，62%→100% 停在终点（克制，几乎察觉不到）
                val p = (f / 0.62f).coerceAtMost(1f)
                val w = hero.width.toFloat()
                sheen.translationX = -sheen.width * 1.4f + p * (w + sheen.width * 2.4f)
            }
            start()
        }
    }

    // ============ LGA：Hero 模糊底呼吸（1.2） ============

    /**
     * PRD 1.2：`.hero-blurbg` 常驻呼吸，scale 1.40→1.44，8s，`ease-standard infinite alternate`，L0。
     * 与滚动视差（`translationY`）互不干扰——视差改位移，呼吸改缩放。
     */
    private fun setupHeroBlurBreath() {
        val bg = binding.ivHeroBg ?: return
        heroBlurAnim?.cancel()
        heroBlurAnim = com.melodyflow.app.ui.view.lga.LgaMotion.heroBlurBreath(
            bg,
            resources.getInteger(R.integer.lga_dur_loop_hero).toLong()
        )
    }

    // ============ LGA：一起听歌卡 ============

    private fun setupTogetherCard() {
        // ① 不再硬编码假头像：默认无成员（仅显示「和好友一起听」文案），活跃房间时由 ListenTogetherManager 填充
        binding.togetherAvatars?.setMembers(emptyList(), 0)
        binding.btnJoinTogether?.apply {
            com.melodyflow.app.ui.view.lga.LgaMotion.attachPress(this)
            setOnClickListener {
                startActivity(Intent(requireContext(), ListenTogetherActivity::class.java))
            }
        }
    }

    // ============ LGA：音迹柱（过去 7 天真实听歌次数） ============

    private fun loadTrendBars(history: List<HistoryEntity>) {
        val bars = binding.trendBars ?: return
        val cal = java.util.Calendar.getInstance()
        // 今天所在星期（周一=0 … 周日=6），与原型 tr-days 一致
        val todayIdx = ((cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis
        val dayMs = 24 * 60 * 60 * 1000L
        val counts = IntArray(7)
        history.forEach { h ->
            // 距今第几天（0=今天 … 6=六天前）
            val diff = ((todayStart - h.lastPlayedAt) / dayMs).toInt()
            if (h.lastPlayedAt >= todayStart) {
                counts[todayIdx]++
            } else if (diff in 0..5) {
                val idx = ((todayIdx - diff - 1) % 7 + 7) % 7
                counts[idx]++
            }
        }
        val max = (counts.maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
        val values = FloatArray(7) { counts[it] / max }
        bars.setData(values, todayIdx)
        bars.animateIn()
        val total = counts.sum()
        binding.tvTrailSub?.text = if (total > 0) "本周共 $total 首" else "周一至周日"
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
        // LGA：Hero kicker 由播放态决定（NOW PLAYING / MELODYFLOW），见 observeNowPlayingForHeroBlur
        if (binding.tvHeroGreet == null) {
            // 横屏旧布局：kicker 仍是品牌标记
            tvKicker.text = "MELODYFLOW"
            tvHomeTitle.text = cachedGreeting
            tvHomeSub.text = cachedSub
        } else {
            // 竖屏新布局（原型屏①）：hero-greet 放问候语，标题/副标题让位给当前播放曲目
            binding.tvHeroGreet?.text = cachedGreeting
            if (tvHomeTitle.text.isNullOrBlank() || tvHomeTitle.text == "你好") {
                tvHomeTitle.text = cachedGreeting
                tvHomeSub.text = cachedSub
            }
        }
        // V4: 听歌统计 / 音迹报告 入口按钮（A类-活力：按压回弹由 pressScale 提供，见下方 apply）
        binding.btnListeningStats?.apply {
            pressScale()
            setOnClickListener {
                startActivity(Intent(requireContext(), com.melodyflow.app.ui.listeningstats.ListeningStatsActivity::class.java))
            }
        }
        // LGA：Hero CTA「立即播放」 + hero-main 点击进播放页（原型 data-goto="s5"）
        binding.btnHeroPlay?.apply {
            pressScale()
            setOnClickListener { openPlayerOrPlayFirst() }
        }
        binding.heroMain?.apply {
            pressScale()
            setOnClickListener { openPlayerOrPlayFirst() }
        }
        // ponytail: 音乐时光机 + 情绪电台入口
        binding.cardTimeMachine?.apply {
            pressScale()
            setOnClickListener {
                startActivity(Intent(requireContext(), TimeMachineActivity::class.java))
            }
        }
        binding.cardMoodRadio?.apply {
            pressScale()
            setOnClickListener {
                startActivity(Intent(requireContext(), MoodRadioActivity::class.java))
            }
        }
    }

    // ============ Chip group (home-quick-row) ============

    private fun setupChips() {
        val tags = listOf("流行", "电子", "民谣", "摇滚", "R&B", "古典")
        chipGroup.removeAllViews()
        for ((index, tag) in tags.withIndex()) {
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
            chip.pressScale()
            chipGroup.addView(chip)
            // 1.7 快捷 chips 横向 stagger 滑入（L1）
            chip.post { LgaMotion.slideIn(chip, index) }
            // V22: chip 点击 → 跳转搜索页（A类-活力：按压回弹由 pressScale 提供）
            chip.setOnClickListener {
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

    // ============ LGA：折叠线以下区块进场（1.6 · 进视口加 .is-in，stagger 封顶 320ms） ============

    private fun setupEnterReveal() {
        val scroll = binding.contentScroll ?: return
        val targets = listOf<View?>(
            binding.headRadio?.root, binding.cardRadio,
            binding.headTrail?.root, binding.cardSoundTrail,
            binding.headTimeMachine?.root, binding.cardTimeMachine,
            binding.headTogether?.root, binding.cardListenTogether,
            binding.headRecent?.root, binding.rvRecent,
            binding.headMoodRecommend?.root, binding.rvMoodRecommend, binding.tvMoodState,
            binding.headCharts?.root, binding.rvCharts
        ).filterNotNull()
        val revealed = java.util.HashSet<View>()
        val reveal = {
            targets.forEachIndexed { i, v ->
                if (!revealed.contains(v)) {
                    val r = android.graphics.Rect()
                    v.getLocalVisibleRect(r)
                    if (r.bottom > 0) {
                        revealed.add(v)
                        LgaMotion.enter(v, i, LgaMotion.STAGGER_STEP_CARD)
                    }
                }
            }
        }
        scroll.viewTreeObserver.addOnScrollChangedListener { reveal() }
        scroll.post { reveal() }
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

    // A类-活力/流畅度：首页区块错峰入场（淡入 + 轻微上移）。
    // 同步把各区块藏起来（首帧前），首帧后再依次淡入，避免内容闪一下，也不拖慢 J4 首帧。
    private fun prepareHomeEntrance() {
        homeEntranceViews().forEach { it.alpha = 0f; it.translationY = 24f }
    }

    private fun playHomeEntrance() {
        if (!isAdded || _binding == null) return
        homeEntranceViews().forEachIndexed { index, v ->
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay(index * 55L)
                .setDuration(380)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
        }
    }

    private fun homeEntranceViews(): List<View> = listOf(
        binding.cardHero,
        binding.chipGroup,
        binding.cardRadio,
        binding.cardQqRadio,
        binding.cardTimeMachine,
        binding.cardMoodRadio,
        binding.cardListenTogether,
        binding.tvRecentTitle,
        binding.rvRecent,
        binding.headMoodRecommend?.root,
        binding.rvMoodRecommend,
        binding.tvMoodState,
        binding.tvChartsTitle,
        binding.rvCharts
    ).mapNotNull { it }

    // A类-活力：让列表以 item 错峰（layout_galaxy_enter）方式入场。
    // 必须在 submitList 之前调用，使下一次布局触发 LayoutAnimation；
    // 同时取消 A-4 容器淡入并置可见，避免 item 错峰在不可见容器里播完。
    private fun revealListWithStagger(rv: RecyclerView) {
        rv.animate().cancel()
        rv.alpha = 1f
        rv.translationY = 0f
        rv.scheduleLayoutAnimation()
    }

    private fun setupSoundTrailCard() {
        // LGA：音迹卡已按原型③重做（LgaTrendBarsView 真实 7 天数据），恢复入口
        binding.cardSoundTrail?.let { card ->
            card.visibility = View.VISIBLE
            card.pressScale()
            card.setOnClickListener {
                startActivity(Intent(requireContext(), com.melodyflow.app.ui.astrology.MusicAstrologyActivity::class.java))
            }
        }
        // ponytail: 测试启用——原 GONE 导致一起听歌功能完全不可达（无其他启动路径）。
        // 天花板：仅重新显示入口并接线，Activity/Manager 实现未改；移除此块后入口再次消失。
        binding.cardListenTogether?.let { card ->
            card.visibility = View.VISIBLE
            card.pressScale()
            card.setOnClickListener {
                startActivity(Intent(requireContext(), ListenTogetherActivity::class.java))
            }
        }
    }

    /** 1.16 圆形扩散转场启动播放页（优先传入的点击封面，缺失回退 Hero 封面 / 黑胶，再回退中心 reveal） */
    private fun launchPlayer(intent: Intent, coverView: View? = null) {
        val activity = requireActivity()
        val cover = coverView ?: binding.heroArt ?: binding.homeDiscView
        if (cover != null) {
            com.melodyflow.app.ui.anim.LgaTransitionController.launch(activity, cover, intent)
        } else {
            com.melodyflow.app.ui.anim.LgaTransitionController.launch(activity, intent)
        }
    }

    /** LGA：Hero CTA / hero-main 点击 —— 有当前歌进播放页，否则播最近一首 */
    private fun openPlayerOrPlayFirst() {
        val service = (activity as? MainActivity)?.musicService
        val current = service?.currentSongFlow?.value
        if (current != null) {
            launchPlayer(Intent(requireContext(), PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val recent = repository.getHistory().firstOrNull()?.maxByOrNull { it.lastPlayedAt }
            if (recent == null) {
                Toast.makeText(requireContext(), "还没有听过歌哦～先去搜一首吧！🎵", Toast.LENGTH_SHORT).show()
                return@launch
            }
            playSongById(recent.id, recent.name)
        }
    }

    // ============ 反馈通道横幅 ============

    private fun setupMarqueeFeedback() {
        if (binding.topBar != null) {
            // LGA 竖屏：原型⑧ FooterLink —— 静态一行，不滚动不呼吸（页脚不该抢视线）
            // round3（Q4 统一 "1.0"）：版本真源统一 BuildConfig.VERSION_NAME（单点改 build.gradle 全局生效），
            // 去 "v" 前缀 → 页脚显示 "反馈建议 · QQ 群 1070171969 ／ 1.0"
            val version = try {
                com.melodyflow.app.BuildConfig.VERSION_NAME
            } catch (_: Exception) { null }
            tvMarqueeFeedback.text = buildString {
                append("反馈建议 · QQ 群 1070171969")
                if (!version.isNullOrBlank()) append(" ／ ").append(version)
            }
            tvMarqueeFeedback.setOnClickListener { showFeedbackDialog() }
            return
        }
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

        // round3：ChartAdapter 新增 onPlayClick 末参后，尾随 lambda 会绑定到 onPlayClick，
        // 这里显式命名 onItemClick，避免把 lambda 误传给播放回调
        chartAdapter = ChartAdapter(onItemClick = { chart ->
            Logger.d(TAG, "chart clicked: " + chart.name)
            openChartSongs(chart)
        })
        binding.rvCharts.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.VERTICAL, false)
            adapter = chartAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(4)
        }

        recentAdapter = HomeCardAdapter(
            fixedWidthDp = RECENT_CARD_WIDTH_DP,
            onItemClick = { chart, cover ->
                Logger.d(TAG, "recent card clicked: " + chart.name)
                playSongById(chart.id, chart.name, cover)
            }
        )
        binding.rvRecent.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
            adapter = recentAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(4)
        }

        // A类-活力：首页两个列表用 item 错峰入场（layout_galaxy_enter）。
        // 数据异步到达后才 submitList，LayoutAnimation 在下次布局时播放，配合 revealListWithStagger 使用。
        binding.rvCharts.layoutAnimation = AnimationUtils.loadLayoutAnimation(ctx, R.anim.layout_galaxy_enter)
        binding.rvRecent.layoutAnimation = AnimationUtils.loadLayoutAnimation(ctx, R.anim.layout_galaxy_enter)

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
        binding.btnQqRadioRefresh!!.setOnClickListener {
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
            loadMoodRecommend()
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
                    revealListWithStagger(binding.rvRecent)
                    recentAdapter.submitList(charts)
                    // LGA：音迹柱用同一份历史数据统计过去 7 天
                    loadTrendBars(history)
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
        // A类-活力：列表 item 错峰入场（layout_galaxy_enter）。数据异步到达可能早于 A-4 容器淡入，
        // 故此处先取消容器淡入并置可见，改由列表自身 item 错峰动画承担入场，避免双重动画互相吞掉。
        revealListWithStagger(binding.rvRecent)
        revealListWithStagger(binding.rvCharts)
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

    private fun playSongById(songId: String, songName: String, coverView: View? = null) {
        viewLifecycleOwner.lifecycleScope.launch {
            val song = repository.getHistorySongById(songId)
                ?: repository.getSongDetailById(songId)
            if (song != null) {
                repository.setPendingPlaylist(listOf(song))
                launchPlayer(Intent(requireContext(), PlayerActivity::class.java).apply {
                    putExtra("song", song)
                    putExtra("clickIndex", 0)
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }, coverView)
            } else {
                Toast.makeText(requireContext(), "无法播放：" + songName, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ============ ⑥-B 此刻心情（按时段推荐） ============

    /** 配置横向 RecyclerView + 适配器；默认隐藏，待数据到达再显示。 */
    private fun setupMoodRecommend() {
        val ctx = requireContext()
        moodAdapter = MoodRecommendAdapter { song, cover -> playMoodSong(song, cover) }
        binding.rvMoodRecommend.apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
            adapter = moodAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(4)
            layoutAnimation = AnimationUtils.loadLayoutAnimation(ctx, R.anim.layout_galaxy_enter)
        }
        // 初始隐藏，加载中/成功时由 loadMoodRecommend 控制显隐
        binding.rvMoodRecommend.visibility = View.GONE
        binding.tvMoodState.visibility = View.GONE
    }

    /** 按当前时段关键词搜索，≤8 首随机展示；12s 超时或失败显示空态提示。 */
    private fun loadMoodRecommend() {
        viewLifecycleOwner.lifecycleScope.launch {
            binding.tvMoodState.setText(R.string.mood_recommend_loading)
            binding.tvMoodState.visibility = View.VISIBLE
            binding.rvMoodRecommend.visibility = View.GONE

            val res = withTimeoutOrNull(12_000) { repository.search(TimeMoodPolicy.currentKeyword()) }
            when (res) {
                is ApiResult.Success -> {
                    val list = res.data.shuffled().take(8)
                    moodAdapter.submitList(list)
                    binding.tvMoodState.visibility = View.GONE
                    binding.rvMoodRecommend.visibility = View.VISIBLE
                }
                else -> {
                    binding.tvMoodState.setText(R.string.mood_recommend_empty)
                    binding.rvMoodRecommend.visibility = View.GONE
                    binding.tvMoodState.visibility = View.VISIBLE
                }
            }
        }
    }

    /** 此刻心情小卡点击播放（已有完整 Song 对象，直接写入待播列表）。 */
    private fun playMoodSong(song: Song, coverView: View?) {
        repository.setPendingPlaylist(listOf(song))
        launchPlayer(Intent(requireContext(), PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", 0)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }, coverView)
    }

    // ============ 紧凑卡片 Adapter ============

    private inner class HomeCardAdapter(
        private val fixedWidthDp: Int,
        private val onItemClick: (Chart, View) -> Unit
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
                itemView.setOnClickListener { onItemClick(chart, ivCover) }
            }
        }
    }

    // ============ 此刻心情小卡 Adapter ============

    private inner class MoodRecommendAdapter(
        private val onItemClick: (Song, View) -> Unit
    ) : ListAdapter<Song, MoodRecommendAdapter.VH>(
        object : DiffUtil.ItemCallback<Song>() {
            override fun areItemsTheSame(oldItem: Song, newItem: Song): Boolean =
                oldItem.id == newItem.id && oldItem.source == newItem.source

            override fun areContentsTheSame(oldItem: Song, newItem: Song): Boolean =
                oldItem.getCoverUrl() == newItem.getCoverUrl() &&
                        oldItem.name == newItem.name &&
                        oldItem.artist == newItem.artist
        }
    ) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_mood_recommend, parent, false)
            return VH(view)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(getItem(position))
        }

        inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val ivCover: ImageView = itemView.findViewById(R.id.ivMoodCover)
            private val tvTitle: MaterialTextView = itemView.findViewById(R.id.tvMoodTitle)
            private val tvArtist: MaterialTextView = itemView.findViewById(R.id.tvMoodArtist)

            fun bind(song: Song) {
                tvTitle.text = song.name
                tvArtist.text = song.artist
                val coverUrl = song.getCoverUrl()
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
                itemView.setOnClickListener { onItemClick(song, ivCover) }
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
        val btnQqRefresh = binding.btnQqRadioRefresh!!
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
            btnQqRefresh.visibility = View.GONE
            tvRadioSub.text = "登录后解锁个性电台"
            tvQqSub.text = "登录 QQ 音乐解锁"
            return
        }
        cardRadioLogin.visibility = View.GONE
        cardQqRadioLogin.visibility = View.GONE
        btnRefresh.visibility = View.VISIBLE
        btnQqRefresh.visibility = View.VISIBLE

        if (neteaseLoggedIn) {
            radioNetease.visibility = View.VISIBLE
            binding.tvRadioNetease?.visibility = View.VISIBLE
            tvRadioSub.text = "为你推荐的个性化音乐"
        } else {
            radioNetease.visibility = View.GONE
            binding.tvRadioNetease?.visibility = View.GONE
            tvRadioSub.text = "登录网易云解锁"
        }

        if (qqLoggedIn) {
            radioQq.visibility = View.VISIBLE
            binding.tvRadioQq?.visibility = View.VISIBLE
            tvQqSub.text = "QQ 音乐为你推荐"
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

        // 无缓存 → 先铺骨架屏占位，加载完成后由 renderStackedCovers 替换
        if (neteaseLoggedIn) showRadioSkeleton(radioNetease, true)
        if (qqLoggedIn) showRadioSkeleton(radioQq, true)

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

    /** 电台骨架屏：圆角占位块 + 流光带横移（复用 lga_skel_* 与 LgaMotion.shimmer，与搜索屏一致） */
    private fun showRadioSkeleton(container: FrameLayout, show: Boolean) {
        if (show) {
            if (container.tag == SKELETON_TAG) return
            container.removeAllViews()
            val block = View(container.context).apply {
                background = ContextCompat.getDrawable(context, R.drawable.lga_skel_block)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val shimmer = View(container.context).apply {
                background = ContextCompat.getDrawable(context, R.drawable.lga_skel_shimmer)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            container.addView(block)
            container.addView(shimmer)
            container.tag = SKELETON_TAG
            shimmer.post {
                if (container.tag != SKELETON_TAG) return@post
                radioSkeletonAnims[container]?.cancel()
                radioSkeletonAnims[container] = LgaMotion.shimmer(shimmer)
            }
        } else {
            if (container.tag != SKELETON_TAG) return
            radioSkeletonAnims[container]?.cancel()
            radioSkeletonAnims[container] = null
            container.tag = null
            container.removeAllViews()
        }
    }

    private fun renderStackedCovers(container: FrameLayout, songs: List<Song>) {
        // 骨架屏结束：取消流光动画并清理占位
        showRadioSkeleton(container, false)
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
        // ② 封面防截断：46dp，叠放偏移 8/2dp，整体较原 64dp 方案上移约 4dp；3 张在 56dp 容器内底部留 4dp 余量（真机无裁切）
        val coverSizePx = (46 * dp).toInt()
        val cornerRadius = 10f * dp
        val covers = songs.mapIndexed { i, song ->
            val iv = ImageView(container.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(coverSizePx, coverSizePx).apply {
                    gravity = Gravity.CENTER
                    marginStart = (i * 8 * dp).toInt()
                    topMargin = (i * 2 * dp).toInt()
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
        launchPlayer(Intent(requireContext(), PlayerActivity::class.java).apply {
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
                    // LGA：黑胶自转 / 频谱条跟随播放态
                    updateHeroPlayingState(isPlaying)
                    // ponytail: isPlaying 变 true 时，如果 Visualizer 未运行，立即重试
                    if (isPlaying && (homeBeatAnalyzer == null || !homeBeatAnalyzer!!.isRunning())) {
                        homeBeatAnalyzer?.stop()
                        homeBeatAnalyzer = null
                        tryStartBeatAnalyzer(service)
                    }
                    // ponytail: 频谱分析器跟随播放态（驱动无权限合成回退的启停，停止时衰减归零）
                    homeBeatAnalyzer?.setPlaying(isPlaying)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // ponytail: 热更新问候语
        updateGreeting()
        // ponytail: RECORD_AUDIO 权限由 MainActivity.checkPermissions 统一请求，
        // 此处不再重复请求——重复弹窗会造成屏幕明暗闪烁（光敏安全）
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
                    // LGA：Hero 文案跟随当前播放（原型 hero-h / hero-s / kicker）
                    updateHeroNowPlaying(song)
                    // ponytail: 切歌时 stop 旧 BeatAnalyzer；若仍在播放则立即重启（含无权限合成回退），
                    // 避免切歌后频谱条停摆。新歌 audioSessionId 未就绪时 tryStart 内部会等待 isPlayingFlow 重试。
                    if (song != null) {
                        homeBeatAnalyzer?.stop()
                        homeBeatAnalyzer = null
                        if (service.isPlaying()) {
                            tryStartBeatAnalyzer(service)
                        }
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

    /** LGA：Hero 区文案跟随当前播放曲目（原型 kicker=NOW PLAYING / hero-h / hero-s） */
    private fun updateHeroNowPlaying(song: Song?) {
        val b = _binding ?: return
        if (b.tvHeroGreet == null) return   // 横屏旧布局保持问候语不变
        if (song == null) {
            b.tvKicker?.text = "MELODYFLOW"
            b.tvHomeTitle?.text = cachedGreeting
            b.tvHomeSub?.text = cachedSub
            b.heroNpDot?.visibility = View.GONE
            return
        }
        b.tvKicker?.text = "NOW PLAYING"
        b.heroNpDot?.visibility = View.VISIBLE
        b.tvHomeTitle?.text = song.name
        b.tvHomeSub?.text = listOf(song.artist, song.album)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { cachedSub }
    }

    /** LGA：播放态 → 黑胶自转 + 频谱条（原型 .disc / .disc-eq i） */
    private fun updateHeroPlayingState(isPlaying: Boolean) {
        val b = _binding ?: return
        b.heroEqBars?.isPlaying = isPlaying
        // 2026-08-17: 首页唱片走 TurntableMotion 状态机——播放旋转 / 暂停减速停止
        b.homeDiscView?.setPlaying(isPlaying)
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