package com.melodyflow.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.graphics.PorterDuff
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CircleCrop
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.PlaylistStackAdapter
import com.melodyflow.app.data.CacheManager
import com.melodyflow.app.data.FollowArtistStore
import com.melodyflow.app.data.LocalScanService
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.Logger
import com.melodyflow.app.viewmodel.LibraryViewModel
import com.melodyflow.app.ui.view.lga.LgaAuroraBackgroundView
import com.melodyflow.app.ui.view.lga.LgaMotion
import kotlinx.coroutines.launch

class LibraryFragment : Fragment() {

    private val viewModel: LibraryViewModel by viewModels()
    private val repository by lazy { (requireActivity().application as MelodyFlowApp).repository }
    private val scanService by lazy { LocalScanService.getInstance(requireContext()) }

    private lateinit var tvFavCount: com.google.android.material.textview.MaterialTextView
    private lateinit var tvHistoryCount: com.google.android.material.textview.MaterialTextView
    private lateinit var tvLocalCount: com.google.android.material.textview.MaterialTextView
    private lateinit var chipNeteaseSync: com.google.android.material.chip.Chip
    // ① 账号卡（设计稿 _lib.png：头像 + 未登录 + 第三方音源聚合 + 两按钮）
    private lateinit var cardAccount: androidx.constraintlayout.widget.ConstraintLayout
    private lateinit var ivAccountAvatar: com.google.android.material.imageview.ShapeableImageView
    private lateinit var tvAccountTitle: com.google.android.material.textview.MaterialTextView
    private lateinit var tvAccountSubtitle: com.google.android.material.textview.MaterialTextView
    private lateinit var btnLoginMusicPlatform: android.view.View
    private lateinit var btnBindOtherSource: android.view.View
    // ④ 我的收藏 / 最近播放：堆叠封面卡片
    private lateinit var cardFavorites: android.view.View
    private lateinit var cardHistory: android.view.View
    private lateinit var tvFavoritesEmpty: com.google.android.material.textview.MaterialTextView
    private lateinit var tvHistoryEmpty: com.google.android.material.textview.MaterialTextView
    private lateinit var btnFavoritesAll: android.view.View
    private lateinit var btnHistoryAll: android.view.View
    // ⑦ 平台歌单（网易云 / QQ 音乐）
    private lateinit var layoutNeteasePlaylists: android.view.View
    private lateinit var rvNeteasePlaylists: androidx.recyclerview.widget.RecyclerView
    private lateinit var layoutQqPlaylists: android.view.View
    private lateinit var rvQqPlaylists: androidx.recyclerview.widget.RecyclerView
    private lateinit var tvLocalSongInfo: com.google.android.material.textview.MaterialTextView

    private lateinit var neteasePlaylistAdapter: PlaylistStackAdapter
    private lateinit var qqPlaylistAdapter: PlaylistStackAdapter

    // LGA 动效相关视图引用
    private var auroraBg: LgaAuroraBackgroundView? = null
    private var ivDlRing: ImageView? = null

    private val neteaseLoginLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            viewModel.refreshNeteaseState()
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    viewModel.syncNetease()
                } catch (e: Exception) {
                    Logger.e(TAG, "auto sync failed", e)
                }
            }
        }
    }

    private val qqLoginLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            viewModel.refreshQqState()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? = inflater.inflate(R.layout.fragment_library, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindViews(view)
        setupQuickActions(view)
        setupAccountCard()
        setupPlaylistCards()
        setupPlaylists()
        setupLocalSongs(view)
        observeViewModel()
        observeSyncResult()
        // ponytail: 版本更新后首次打开个人页，弹框提示反向同步
        checkAndShowSyncPrompt()
        // LGA：资料库动效编排（s3.1–s3.10）
        setupLgaMotion(view)
    }

    override fun onResume() {
        super.onResume()
        (view as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        // ③ 统一转场：返回后清空列表封面 transitionName，避免残留共享元素导致二次点击跳转异常
        clearCoverTransitionNames()
    }

    override fun onPause() {
        super.onPause()
        // ponytail: Fragment 不可见时禁用子 View 的触摸事件，防止触摸穿透到 ViewPager2 的其他页面
        // （否则 LibraryFragment 的歌单 item 会拦截 HomeFragment 电台封面的点击）
        (view as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    private fun bindViews(view: View) {
        tvFavCount = view.findViewById(R.id.tvFavCount)
        tvHistoryCount = view.findViewById(R.id.tvHistoryCount)
        tvLocalCount = view.findViewById(R.id.tvLocalCount)
        chipNeteaseSync = view.findViewById(R.id.chipNeteaseSync)
        // ① 账号卡
        cardAccount = view.findViewById(R.id.cardAccount)
        ivAccountAvatar = view.findViewById(R.id.ivAccountAvatar)
        tvAccountTitle = view.findViewById(R.id.tvAccountTitle)
        tvAccountSubtitle = view.findViewById(R.id.tvAccountSubtitle)
        btnLoginMusicPlatform = view.findViewById(R.id.btnLoginMusicPlatform)
        btnBindOtherSource = view.findViewById(R.id.btnBindOtherSource)
        // ④ 我的收藏 / 最近播放卡片
        cardFavorites = view.findViewById(R.id.cardFavorites)
        cardHistory = view.findViewById(R.id.cardHistory)
        tvFavoritesEmpty = view.findViewById(R.id.tvFavoritesEmpty)
        tvHistoryEmpty = view.findViewById(R.id.tvHistoryEmpty)
        btnFavoritesAll = view.findViewById(R.id.btnFavoritesAll)
        btnHistoryAll = view.findViewById(R.id.btnHistoryAll)
        // ⑦ 平台歌单
        layoutNeteasePlaylists = view.findViewById(R.id.layoutNeteasePlaylists)
        rvNeteasePlaylists = view.findViewById(R.id.rvNeteasePlaylists)
        layoutQqPlaylists = view.findViewById(R.id.layoutQqPlaylists)
        rvQqPlaylists = view.findViewById(R.id.rvQqPlaylists)
        tvLocalSongInfo = view.findViewById(R.id.tvLocalSongInfo)
    }

    // ============ LGA 动效编排（屏③ s3.1–s3.10） ============

    private fun setupLgaMotion(view: View) {
        val ctx = requireContext()

        // 3.10 极光背景 3 层（常驻 L0）
        auroraBg = view.findViewById(R.id.auroraBg)
        auroraBg?.start()

        // 3.1 Large Title dropIn + 右上「+」popIn
        val tvTitle = view.findViewById<View>(R.id.tvLibraryTitle)
        val btnGear = view.findViewById<View>(R.id.btnSettings)
        LgaMotion.dropIn(tvTitle)
        LgaMotion.popIn(btnGear)
        // round3 P0 关键：删「我的」tab 后资料库设置入口必须可用——btnSettings 补点击监听 → SettingsActivity
        btnGear.setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }

        // 3.2 分组卡 riseIn stagger（封顶 320ms）——设计稿顺序：账号卡 → 统计卡 → 我的收藏 → 最近播放 → 本地 → 更多
        LgaMotion.enterSequence(
            view.findViewById(R.id.cardAccount),
            view.findViewById(R.id.cardProfile),
            view.findViewById(R.id.layoutFavorites),
            view.findViewById(R.id.layoutHistory),
            view.findViewById(R.id.layoutLocalSongs),
            view.findViewById(R.id.layoutMore)
        )

        // 3.3 渐变分类图标 conic 高光常转 6s
        LgaMotion.spinConic(view.findViewById(R.id.ivFollowSheen))
        LgaMotion.spinConic(view.findViewById(R.id.ivStorageSheen))

        // 3.4 行 hover 图标 scale 1.12 + rotate −5° + 光晕
        val rowFollow = view.findViewById<View>(R.id.rowFollowArtist)
        val rowStorage = view.findViewById<View>(R.id.rowStorage)
        setupRowHover(rowFollow, view.findViewById<ImageView>(R.id.ivFollowIcon))
        setupRowHover(rowStorage, view.findViewById<ImageView>(R.id.ivStorageIcon))

        // 3.6 chevron 右移 4px 染色 + 3.8 行按压 scale .975 + 涟漪 + 触觉
        setupRowPress(
            rowFollow,
            view.findViewById<ImageView>(R.id.ivFollowIcon),
            view.findViewById(R.id.ivFollowChevron)
        )
        setupRowPress(
            rowStorage,
            view.findViewById<ImageView>(R.id.ivStorageIcon),
            view.findViewById(R.id.ivStorageChevron)
        )

        // 3.5 下载进度环（依据既有缓存数据，无新数据源）
        ivDlRing = view.findViewById(R.id.ivDlRing)
        refreshDownloadRing()

        // 3.7 资料库不再展示歌曲行，无需注入播放中态
    }

    /** 3.4 行 hover：图标 scale 1.12 + rotate −5° + 专属品牌光晕（鼠标/触控笔悬停场景） */
    private fun setupRowHover(row: View?, icon: ImageView?) {
        if (row == null || icon == null) return
        val ctx = requireContext()
        if (LgaMotion.reducedMotion(ctx)) return
        val brand = ContextCompat.getColor(ctx, R.color.lga_brand_primary)
        row.setOnHoverListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_HOVER_ENTER -> {
                    icon.animate().scaleX(1.12f).scaleY(1.12f).rotation(-5f)
                        .setDuration(LgaMotion.DUR_FAST)
                        .setInterpolator(LgaMotion.springBouncy(ctx)).start()
                    icon.setColorFilter(brand, PorterDuff.Mode.SRC_IN)
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    icon.animate().scaleX(1f).scaleY(1f).rotation(0f)
                        .setDuration(LgaMotion.DUR_FAST)
                        .setInterpolator(LgaMotion.springSoft(ctx)).start()
                    icon.clearColorFilter()
                }
            }
            false
        }
    }

    /** 3.6 + 3.8 行按压：scale .975 + 图标抬起 + chevron 右移染色 + 触觉（保留 selectableItemBackground 涟漪） */
    private fun setupRowPress(row: View, icon: ImageView?, chevron: ImageView?) {
        val ctx = requireContext()
        if (LgaMotion.reducedMotion(ctx)) return
        val brand = ContextCompat.getColor(ctx, R.color.lga_brand_primary)
        val shift = 4f * ctx.resources.displayMetrics.density
        row.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.975f).scaleY(0.975f)
                        .setDuration(LgaMotion.DUR_FAST)
                        .setInterpolator(LgaMotion.standard(ctx)).start()
                    icon?.animate()?.scaleX(1.12f)?.scaleY(1.12f)?.rotation(-5f)
                        ?.setDuration(LgaMotion.DUR_FAST)
                        ?.setInterpolator(LgaMotion.springBouncy(ctx))?.start()
                    icon?.setColorFilter(brand, PorterDuff.Mode.SRC_IN)
                    chevron?.animate()?.translationX(shift)
                        ?.setDuration(LgaMotion.DUR_FAST)
                        ?.setInterpolator(LgaMotion.standard(ctx))?.start()
                    chevron?.setColorFilter(brand, PorterDuff.Mode.SRC_IN)
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(LgaMotion.DUR_FAST)
                        .setInterpolator(LgaMotion.springBouncy(ctx)).start()
                    icon?.animate()?.scaleX(1f)?.scaleY(1f)?.rotation(0f)
                        ?.setDuration(LgaMotion.DUR_FAST)
                        ?.setInterpolator(LgaMotion.springSoft(ctx))?.start()
                    icon?.clearColorFilter()
                    chevron?.animate()?.translationX(0f)
                        ?.setDuration(LgaMotion.DUR_FAST)
                        ?.setInterpolator(LgaMotion.standard(ctx))?.start()
                    chevron?.clearColorFilter()
                }
            }
            false
        }
    }

    /** 3.5 下载进度环：依据既有缓存数据决定是否展示常转指示（无新数据源） */
    private fun refreshDownloadRing() {
        val ring = ivDlRing ?: return
        val ctx = requireContext()
        if (LgaMotion.reducedMotion(ctx)) {
            ring.visibility = View.GONE
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val hasCache = try {
                CacheManager.getInstance(ctx).getCacheCount() > 0
            } catch (_: Exception) {
                false
            }
            if (hasCache) {
                ring.visibility = View.VISIBLE
                LgaMotion.ringFill(ring)
            } else {
                ring.visibility = View.GONE
            }
        }
    }

    // ============ Quick Actions ============

    private fun setupQuickActions(view: View) {
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipFavorites).setOnClickListener {
            startActivity(Intent(requireContext(), FavoritesActivity::class.java))
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipHistory).setOnClickListener {
            startActivity(Intent(requireContext(), HistoryActivity::class.java))
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipLocal).setOnClickListener {
            startActivity(Intent(requireContext(), LocalSongsActivity::class.java))
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipDownload).setOnClickListener {
            startActivity(Intent(requireContext(), DownloadManagerActivity::class.java))
        }

        // LGA：更多分组入口（设计稿屏③「更多 · 关注的艺人 / 存储管理」）
        FollowArtistStore.init(requireContext())
        view.findViewById<View>(R.id.rowFollowArtist).setOnClickListener {
            startActivity(Intent(requireContext(), FollowArtistActivity::class.java))
        }
        view.findViewById<View>(R.id.rowStorage).setOnClickListener {
            startActivity(Intent(requireContext(), StorageManagerActivity::class.java))
        }
        val followCount = FollowArtistStore.getFollowed().size
        view.findViewById<android.widget.TextView>(R.id.tvFollowCount).text =
            if (followCount > 0) "$followCount 位" else ""
        chipNeteaseSync.setOnClickListener {
            viewModel.syncNetease()
            Toast.makeText(requireContext(), "正在同步...", Toast.LENGTH_SHORT).show()
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipImportPlaylist).setOnClickListener {
            startActivity(Intent(requireContext(), PlaylistImportActivity::class.java))
        }
        // 区块标题「查看全部」
        btnFavoritesAll.setOnClickListener {
            startActivity(Intent(requireContext(), FavoritesActivity::class.java))
        }
        btnHistoryAll.setOnClickListener {
            startActivity(Intent(requireContext(), HistoryActivity::class.java))
        }
    }

    // ============ Account Card（设计稿 _lib.png） ============

    /** ① 账号卡：未登录显示「未登录」+ 两按钮；登录后拼接各音源昵称。 */
    private fun setupAccountCard() {
        val ctx = requireContext()
        // 两按钮：登录音乐平台（主音源=网易云）/ 绑定其他音源（QQ 音乐）
        btnLoginMusicPlatform.setOnClickListener {
            startActivity(Intent(ctx, NeteaseLoginActivity::class.java))
        }
        btnBindOtherSource.setOnClickListener {
            startActivity(Intent(ctx, QqLoginActivity::class.java))
        }
        renderAccountState()

        // 登录态变化后刷新昵称/头像
        NeteaseAuthManager.addListener { renderAccountState() }
        QqAuthManager.addListener { renderAccountState() }
    }

    private fun renderAccountState() {
        val ctx = requireContext()
        val neteaseLogged = NeteaseAuthManager.isLoggedIn()
        val qqLogged = QqAuthManager.isLoggedIn()
        val parts = mutableListOf<String>()
        if (neteaseLogged) {
            val n = NeteaseAuthManager.getNickname()
            if (n.isNotBlank()) parts.add(n)
        }
        if (qqLogged) {
            val n = QqAuthManager.getNickname()
            if (n.isNotBlank()) parts.add(n)
        }
        tvAccountTitle.text = if (parts.isNotEmpty()) parts.joinToString(" · ") else "未登录"
        tvAccountSubtitle.text = "通过开放第三方音源聚合多个音乐平台"

        // 登录后优先用网易云头像，其次 QQ 头像
        val avatarUrl = if (neteaseLogged) NeteaseAuthManager.getAvatar() else if (qqLogged) QqAuthManager.getAvatar() else ""
        if (avatarUrl.isNotBlank()) {
            Glide.with(ctx).load(avatarUrl).placeholder(R.drawable.ic_person)
                .error(R.drawable.ic_person).circleCrop().into(ivAccountAvatar)
        } else {
            ivAccountAvatar.setImageResource(R.drawable.ic_person)
        }
    }

    // ============ Favorites / History stacked-cover cards ============

    private fun setupPlaylistCards() {
        cardFavorites.setOnClickListener {
            startActivity(Intent(requireContext(), FavoritesActivity::class.java))
        }
        cardHistory.setOnClickListener {
            startActivity(Intent(requireContext(), HistoryActivity::class.java))
        }
    }

    private fun bindPlaylistCard(
        card: View,
        title: String,
        songs: List<com.melodyflow.app.model.Song>,
        emptyView: View,
        onClick: () -> Unit
    ) {
        if (songs.isEmpty()) {
            card.visibility = View.GONE
            emptyView.visibility = View.VISIBLE
            return
        }
        card.visibility = View.VISIBLE
        emptyView.visibility = View.GONE

        card.findViewById<com.google.android.material.textview.MaterialTextView>(R.id.tvTitle).text = title
        card.findViewById<com.google.android.material.textview.MaterialTextView>(R.id.tvSubtitle).text =
            "${songs.size} 首"

        val covers = listOf(
            card.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.ivCover1),
            card.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.ivCover2),
            card.findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.ivCover3)
        )
        covers.forEach { it.setImageResource(R.drawable.ic_music_note) }
        songs.take(3).map { it.getCoverUrl() }.forEachIndexed { index, url ->
            if (url.isNotBlank()) {
                Glide.with(card.context)
                    .load(url)
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .centerCrop()
                    .into(covers[index])
            }
        }
        card.setOnClickListener { onClick() }
    }

    // ============ Playlists（round4：按平台拆分为网易云 / QQ 音乐两个分组） ============

    private fun setupPlaylists() {
        neteasePlaylistAdapter = PlaylistStackAdapter(
            onItemClick = { chart -> openPlaylist(chart) },
            coverLoader = { loadPlaylistCoverUrls(it) },
            scope = viewLifecycleOwner.lifecycleScope
        )
        qqPlaylistAdapter = PlaylistStackAdapter(
            onItemClick = { chart -> openPlaylist(chart) },
            coverLoader = { loadPlaylistCoverUrls(it) },
            scope = viewLifecycleOwner.lifecycleScope
        )
        rvNeteasePlaylists.adapter = neteasePlaylistAdapter
        rvNeteasePlaylists.layoutManager = LinearLayoutManager(requireContext())
        rvNeteasePlaylists.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()

        rvQqPlaylists.adapter = qqPlaylistAdapter
        rvQqPlaylists.layoutManager = LinearLayoutManager(requireContext())
        rvQqPlaylists.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()
    }

    /**
     * 取某歌单前 3 首歌曲封面 URL，用于堆叠封面卡。
     *
     * 规则（避免"3 张封面一模一样"的观感）：
     * 1) 优先取歌单前 3 首歌曲各自的封面（getPlaylistCovers 轻量取，封面为 Meting 代理 URL，Glide 可加载）；
     * 2) 若取到的歌曲封面不足 3 张，用歌单自身封面（chart.getCoverUrl()）补 1 张空缺，且不与已有封面重复；
     * 3) 仍不足则留空串，下游 PlaylistStackAdapter 显示 ic_music_note 占位——绝不把歌单封面复制成 3 份一样。
     */
    private suspend fun loadPlaylistCoverUrls(chart: com.melodyflow.app.model.Chart): List<String> {
        val songCovers = runCatching {
            repository.getPlaylistCovers(chart.server, chart.id, 3)
        }.getOrDefault(emptyList())
            .mapNotNull { it.getCoverUrl().takeIf { u -> u.isNotBlank() } }
            .distinct()
            .take(3)

        val result = songCovers.toMutableList()
        val pc = chart.getCoverUrl()
        // 仅用歌单自身封面补 1 张空缺，且不重复已出现的封面
        if (result.size < 3 && pc.isNotBlank() && result.none { it == pc }) {
            result.add(pc)
        }
        while (result.size < 3) result.add("")
        return result.take(3)
    }

    /** 歌单详情：跳 SongListActivity（歌单长条行主体点击，保留浏览能力） */
    private fun openPlaylist(chart: com.melodyflow.app.model.Chart) {
        val intent = Intent(requireContext(), SongListActivity::class.java).apply {
            putExtra("chart_id", chart.id)
            putExtra("chart_name", chart.name)
            putExtra("chart_server", chart.server)
            putExtra("is_playlist", true)
        }
        startActivity(intent)
    }

    /**
     * round3：行内 ▶ 直接播放整张歌单（目标路径 2 步）。
     * 数据流与 SongListActivity.loadPlaylistSongs+playSong 同构，零新 API：
     * getPlaylistTracksWithAuth(server, id) → setPendingPlaylist(songs) →
     * PlayerActivity(song=songs[0], clickIndex=0) 走 LgaTransitionController 640ms reveal 转场。
     */
    private fun playPlaylist(chart: com.melodyflow.app.model.Chart, coverView: View? = null) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = repository.getPlaylistTracksWithAuth(chart.server, chart.id)
                val songs = when (result) {
                    is com.melodyflow.app.data.ApiResult.Success -> result.data
                    is com.melodyflow.app.data.ApiResult.Error -> {
                        Logger.e(TAG, "playPlaylist: API error", result.exception)
                        emptyList()
                    }
                    else -> emptyList()
                }
                if (songs.isEmpty()) {
                    Toast.makeText(requireContext(), "暂无歌曲数据", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                repository.setPendingPlaylist(songs)
                val intent = Intent(requireContext(), PlayerActivity::class.java).apply {
                    putExtra("song", songs[0])
                    putExtra("clickIndex", 0)
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                // 6 决策不变：640ms reveal 进；行内播放封面为真实点击封面（水波纹从封面出发），缺失回退中心 reveal
                if (coverView != null) {
                    com.melodyflow.app.ui.anim.LgaTransitionController.launch(requireActivity(), coverView, intent)
                } else {
                    com.melodyflow.app.ui.anim.LgaTransitionController.launch(requireActivity(), intent)
                }
            } catch (e: Exception) {
                Logger.e(TAG, "playPlaylist: exception", e)
                Toast.makeText(requireContext(), "暂无歌曲数据", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ============ Local Songs ============

    private fun setupLocalSongs(view: View) {
        view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnScanLocal).setOnClickListener {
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
    }

    // ============ Observe ViewModel ============

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    // Stats
                    tvFavCount.text = state.favorites.size.toString()
                    tvHistoryCount.text = state.recentHistory.size.toString()
                    tvLocalCount.text = state.localSongCount.toString()

                    // NetEase section visibility
                    val loggedIn = state.isLoggedIn
                    chipNeteaseSync.visibility = if (loggedIn) View.VISIBLE else View.GONE

                    // ⑦ 平台歌单：网易云
                    if (state.neteasePlaylists.isNotEmpty()) {
                        layoutNeteasePlaylists.visibility = View.VISIBLE
                        neteasePlaylistAdapter.submitList(state.neteasePlaylists)
                    } else {
                        layoutNeteasePlaylists.visibility = View.GONE
                        neteasePlaylistAdapter.submitList(emptyList())
                    }

                    // ⑦ 平台歌单：QQ 音乐
                    if (state.qqPlaylists.isNotEmpty()) {
                        layoutQqPlaylists.visibility = View.VISIBLE
                        qqPlaylistAdapter.submitList(state.qqPlaylists)
                    } else {
                        layoutQqPlaylists.visibility = View.GONE
                        qqPlaylistAdapter.submitList(emptyList())
                    }

                    // ④ 我的收藏 / 最近播放卡片
                    bindPlaylistCard(cardFavorites, "我的收藏", state.favorites, tvFavoritesEmpty) {
                        startActivity(Intent(requireContext(), FavoritesActivity::class.java))
                    }
                    bindPlaylistCard(cardHistory, "最近播放", state.recentHistory, tvHistoryEmpty) {
                        startActivity(Intent(requireContext(), HistoryActivity::class.java))
                    }

                    // Local songs info
                    tvLocalSongInfo.text = "${state.localSongCount} 首歌曲"
                }
            }
        }
    }

    private fun observeSyncResult() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.syncResult.collect { (favCount, histCount) ->
                    if (favCount > 0 || histCount > 0) {
                        Toast.makeText(requireContext(), "已同步：$favCount 首收藏，$histCount 条记录", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(requireContext(), "同步完成，无新数据", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    /** ③ 返回后清空列表封面 transitionName（避免残留共享元素导致二次点击跳转异常） */
    private fun clearCoverTransitionNames() {
        val lists = listOfNotNull(
            rvNeteasePlaylists, rvQqPlaylists
        )
        lists.forEach { rv ->
            for (i in 0 until rv.childCount) {
                rv.getChildAt(i)?.findViewById<View>(R.id.ivIcon)?.transitionName = null
            }
        }
    }

    // ponytail: 版本更新后首次打开个人页弹框 — 提示用户是否要将本地收藏同步至已登录的第三方音源
    private fun checkAndShowSyncPrompt() {
        val versionCode = com.melodyflow.app.BuildConfig.VERSION_CODE
        if (!com.melodyflow.app.util.FavoriteSyncManager.shouldShowSyncPrompt(versionCode)) return

        // 只在有收藏歌曲时弹框
        viewLifecycleOwner.lifecycleScope.launch {
            val favorites = repository.getAllFavoritesDirect()
            if (favorites.isEmpty()) {
                com.melodyflow.app.util.FavoriteSyncManager.markSyncPromptShown(versionCode)
                return@launch
            }

            val hasNetease = favorites.any { it.source == "netease" }
            val hasQq = favorites.any { it.source == "tencent" }

            val items = mutableListOf<String>()
            if (hasNetease) items.add("同步至已登录音源")
            if (hasQq) items.add("同步至其他音源")
            if (items.isEmpty()) {
                com.melodyflow.app.util.FavoriteSyncManager.markSyncPromptShown(versionCode)
                return@launch
            }

            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("收藏反向同步")
                .setMessage("检测到您有 ${favorites.size} 首收藏歌曲。\n是否要将这些歌曲同步至已登录音乐平台的「我喜欢」歌单？\n\n您也可以在设置中随时开启/关闭此功能。")
                .setPositiveButton("选择同步") { _, _ ->
                    // 弹出多选框让用户选择同步方向
                    val checkedItems = BooleanArray(items.size) { true }
                    androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle("选择同步方向")
                        .setMultiChoiceItems(items.toTypedArray(), checkedItems) { _, which, isChecked ->
                            checkedItems[which] = isChecked
                        }
                        .setPositiveButton("开始同步") { _, _ ->
                            if (hasNetease && checkedItems[0]) {
                                com.melodyflow.app.util.FavoriteSyncManager.neteaseSyncEnabled = true
                            }
                            val qqIndex = if (hasNetease) 1 else 0
                            if (hasQq && checkedItems[qqIndex]) {
                                com.melodyflow.app.util.FavoriteSyncManager.qqSyncEnabled = true
                            }
                            viewLifecycleOwner.lifecycleScope.launch {
                                val result = com.melodyflow.app.util.FavoriteSyncManager.syncFavorites(favorites, repository)
                                Toast.makeText(requireContext(),
                                    "同步完成：音源 A ${result.neteaseSynced} 首，音源 B ${result.qqSynced} 首",
                                    Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
                .setNegativeButton("暂不同步") { _, _ ->
                    // 不开启同步，但标记已提示
                }
                .setNeutralButton("以后再说") { _, _ -> }
                .setOnDismissListener {
                    com.melodyflow.app.util.FavoriteSyncManager.markSyncPromptShown(versionCode)
                }
                .show()
        }
    }

    companion object {
        private const val TAG = "LibraryFragment"
    }
}
