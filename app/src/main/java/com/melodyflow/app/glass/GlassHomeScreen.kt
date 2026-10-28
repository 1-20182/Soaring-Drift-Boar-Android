package com.melodyflow.app.glass

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import android.graphics.Bitmap
import android.content.Intent
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.melodyflow.app.anim.MfMotion
import com.melodyflow.app.anim.MfPageTransitions
import com.melodyflow.app.anim.MfSprings
import com.melodyflow.app.musicintelligence.MusicIntelligenceEngine
import com.melodyflow.app.ui.view.lga.LgaMotion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bumptech.glide.Glide
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.recommend.DailyRecommendCoordinator
import com.melodyflow.app.util.EggModeManager
import com.melodyflow.app.glass.liquid.KTGlassSurface
import com.melodyflow.app.glass.liquid.LiquidGlassTokens
import com.melodyflow.app.ui.MoodRadioActivity
import com.melodyflow.app.ui.SoundTrailActivity
import com.melodyflow.app.ui.TimeMachineActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * v19 首页（Compose 落地·批次 1）
 *
 * ⚠️ 唯一真源：D:\UI\prototype-v19-all-pages.html 的 `#pg-home`。
 * 所有文案、字号、间距、圆角均按原型 CSS 1:1 还原，禁止凭手感调整。
 *
 * 结构（自上而下）：
 *   标题卡 → 个性电台 → 今日推荐 → 快捷入口 → 此刻心情 → 排行榜 → 歌单墙 → 最近播放
 *   底部浮层：MiniPlayer(248×56) + 三 Tab(232×56)，均为磨砂玻璃（GlassFloat）
 */
@Composable
fun GlassHomeScreen(
    modifier: Modifier = Modifier,
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onOpenSub: (String) -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    onOpenSongList: (Chart) -> Unit = {}
) {
    Box(modifier = modifier.fillMaxSize()) {

        // Glass Music 2.0 状态层：数据全部走 ViewModel，Composable 不再直接碰 Repository。
        val vm: GlassHomeViewModel = viewModel()
        val charts by vm.charts.collectAsStateWithLifecycle()
        val wall by vm.wall.collectAsStateWithLifecycle()
        val recent by vm.recent.collectAsStateWithLifecycle()
        val dailySongs by vm.dailySongs.collectAsStateWithLifecycle()
        // ponytail: "换一批"重载触发器（ini 0，递增一次就重拉一批）；电台批由 RadioRow 内部消费
        var wallTick by remember { mutableIntStateOf(0) }
        var radioTick by remember { mutableIntStateOf(0) }
        val ctx = LocalContext.current
        // V24 彩蛋：eggActive/eggAsk 的检测与读写全在 ViewModel，UI 只读状态 + 派发动作
        val eggActive = vm.eggActive
        val eggAsk = vm.eggAsk
        // 2026-09-27：检测到但未激活的模式——驱动头像露出表情包（手动入口可见性）
        val eggDetected = vm.eggDetected
        LaunchedEffect(wallTick) { vm.reloadWall() }

        // V28 性能优化：竖屏改用 LazyColumn 只合成可见项，Column 一次性全量合成是 70% jank 主因。
        // 横屏保持原 TwoPane Column 避免同步双列滚动复杂度。
        val landscape = isLandscape()
        if (landscape) {
            val landscapeScroll = rememberScrollState()
            FreezeShimmerWhileScrolling(landscapeScroll) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(landscapeScroll)
                        // 原型 .page{padding-bottom:120px}：给底部浮层留出空间
                        .padding(horizontal = GlassTokens.Layout.PageHPad)
                        // 横屏汉堡键隐藏（抽屉改由右缘把手唤出）→ 只按 Tab 根页基础起始让位；
                        // 原先沿用竖屏「88dp 给汉堡键」的预留，等于给一个不存在的按钮留 28dp 空隙。
                        .padding(
                            top = GlassTokens.Layout.PageTopTab,
                            bottom = GlassTokens.Layout.PageBottom
                        )
                ) {
                    LandscapeTwoPane(left = {
                            HomeHeaderSection(eggMode = eggActive, eggDetected = eggDetected, onEggClick = {
                                // 2026-09-27：统一交给 ViewModel.onEggTap()——点击时**现场重扫历史**，
                                // 命中即弹询问层（无视 hasAsked 闸门，因为是用户主动要求），
                                // 未命中则给 Toast。根除"两者皆空 → 点了没反应"的死区。
                                vm.onEggTap()
                            })
                            HomeRecommendationSection(dailySongs = dailySongs, onPlay = { songs, i -> playSongsAndOpenPlayer(ctx, songs, i) })
                            // QA 回归：排行榜无独立列表页，「更多」为假入口 → 移除（诚实降级）
                            Section("排行榜") { RankCard(charts = charts, onOpen = onOpenSongList) }
                        },
                        right = {
                            HomeContinuePlayingSection(history = recent, onPlay = { h ->
                                playSongsAndOpenPlayer(ctx,
                                    listOf(
                                        com.melodyflow.app.model.Song(
                                            id = h.id, name = h.name, artist = h.artist, album = h.album,
                                            pic = h.pic, url = h.url, source = h.source, vid = h.vid, mid = h.mid
                                        )
                                    ),
                                    0
                                )
                            })
                            HomeRadioSection(
                                reloadTick = radioTick,
                                onMore = { radioTick++ },
                                onOpenRadio = { onOpenSub("radio") },
                                onOpenPrivateRadio = { onOpenSub("radio_private") }
                            )
                            Section("歌单墙", "换一批", onMore = { wallTick++ }) { PlaylistWall(playlists = wall, onOpenSongList = onOpenSongList) }
                        }
                    )
                }
            }
        } else {
            val homeScroll = rememberPageLazyListState()
            FreezeShimmerWhileScrolling(homeScroll) {
                LazyColumn(
                    state = homeScroll,
                    modifier = Modifier.fillMaxSize(),
                    // 原型 .page{padding-bottom:120px}：给底部浮层留出空间；
                    // 顶部让位 = Tab 根页基础起始 + 汉堡键让位（竖屏汉堡键可见），不再自绘状态栏。
                    contentPadding = PaddingValues(
                        start = GlassTokens.Layout.PageHPad,
                        top = GlassTokens.Layout.PageTopTab + GlassTokens.Layout.HamburgerClearance,
                        end = GlassTokens.Layout.PageHPad,
                        bottom = GlassTokens.Layout.PageBottom
                    )
                ) {
                    // Glass Music 2.0 六段骨架（规范 §七）：Header / Continue / Recommendation / Radio / Discover / MiniPlayerSpacer
                    // MiniPlayerSpacer = 底部 contentPadding 120dp 已提供，无需显式 item。
                    item(key = "header") {
                        HomeHeaderSection(eggMode = eggActive, eggDetected = eggDetected, includeQuickGrid = false, onEggClick = {
                            // 同上：统一走 ViewModel.onEggTap()（现场重扫历史 + 未命中 Toast 反馈）
                            vm.onEggTap()
                        })
                    }
                    // 电台上提到快捷入口之上（2026-09-25 用户要求）。
                    item(key = "radio") {
                        HomeRadioSection(
                            reloadTick = radioTick,
                            onMore = { radioTick++ },
                            onOpenRadio = { onOpenSub("radio") },
                            onOpenPrivateRadio = { onOpenSub("radio_private") }
                        )
                    }
                    // 「继续播放」入口行（竖屏专用）：今日推荐 + 我喜欢/我的歌单/播放历史/本地音乐。
                    // 2026-09-25 三次迭代：命名从「为你推荐」→「我的音乐」→「继续播放」；
                    // 方块封面接真实数据（Room Flow 实时跟随收藏/历史/本地曲库变化）；
                    // 「导入歌单」入口从主屏移除（用户判定多余，导入能力完整保留在资料库）。
                    item(key = "continue") {
                        HomeMineRow(
                            dailySongs = dailySongs,
                            onPlayDaily = { songs, i -> playSongsAndOpenPlayer(ctx, songs, i) },
                            onOpenSub = onOpenSub
                        )
                    }
                    // 快捷入口从 header 拆出，单独成 item（这样电台才能插到它上面）
                    item(key = "quick") {
                        Section("快捷入口") { QuickGrid() }
                    }
                    item(key = "discover") {
                        HomeDiscoverSection(charts = charts, wall = wall, onOpenSongList = onOpenSongList, onMoreWall = { wallTick++ })
                    }
                }
            }
        }

        // 左上角圆形玻璃汉堡键：滑出左侧抽屉。用系统状态栏 inset 对齐，随分辨率/系统栏高度自适应
        // 横屏批次：抽屉改由右缘把手唤出（全局壳层），主页汉堡键横屏隐藏，避免"左键开右抽屉"
        if (!isLandscape()) Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding() // 顶到可见状态栏下方，代替原先硬编码 top=50
                .padding(
                    start = GlassTokens.Layout.HamburgerStart,
                    top = GlassTokens.Layout.HamburgerTop
                )
        ) {
            HamburgerButton(onClick = onOpenDrawer)
        }

        // V24 彩蛋：模式询问/退出管理弹层（盖在最上层）
        eggAsk?.let { mode ->
            EggModeOverlay(
                mode = mode,
                alreadyActive = eggActive == mode,
                onEnter = { vm.onEggEnter(mode) },
                onExit = { vm.onEggExit() },
                onDismiss = { vm.onEggDismiss(mode) }
            )
        }

        }
}

// ================================================================
// Glass Music 2.0 六段骨架（规范 §七）：Header/Continue/Recommend/Radio/Discover/MiniPlayerSpacer
// 各段内里复用既有内容块，仅重组结构与命名；MiniPlayerSpacer 由底部 contentPadding 承担。
// ================================================================

@Composable
private fun HomeHeaderSection(
    eggMode: EggModeManager.EggMode,
    /** 2026-09-27：把"检测到但未激活"的模式透传给 HeroCard，让头像提前露出表情包（手动入口）。 */
    eggDetected: EggModeManager.EggMode = EggModeManager.EggMode.NONE,
    onEggClick: () -> Unit,
    /**
     * 竖屏传 false：快捷入口拆成独立 item，好让「电台」插到标题卡与快捷入口之间。
     * 横屏 TwoPane 仍走合并形态，不改动横向布局。
     */
    includeQuickGrid: Boolean = true
) {
    Column {
        HeroCard(eggMode = eggMode, eggDetected = eggDetected, onEggClick = onEggClick)
        if (includeQuickGrid) Section("快捷入口") { QuickGrid() }
    }
}

@Composable
private fun HomeContinuePlayingSection(
    history: List<HistoryEntity>,
    onPlay: (HistoryEntity) -> Unit
) {
    Section("继续播放", "全部") {
        RecentCard(history = history, onPlay = onPlay)
    }
}

/**
 * 「继续播放」入口行（**仅竖屏**）。
 *
 * 形态沿革：
 *  - 首版（2026-09-25）：整宽 [RecentCard]「继续播放」占掉首页一整段 → 收成一排横滑方块，
 *    第 1 张「今日推荐」+ 其后播放历史。
 *  - 二次（2026-09-25，用户反馈）：① 区块名「为你推荐」与实际内容（几乎全是"我的"入口）不符 → 改名
 *    「我的音乐」；② 方块外的 [GlassCardLight] 玻璃壳在照片背景上观感突兀 → **去掉外壳**改扁平磁贴；
 *    ③ 补五个直达入口：我喜欢 / 我的歌单 / 导入歌单 / 播放历史 / 本地音乐。
 *  - 三次（2026-09-25，用户反馈）：① 名「我的音乐」→「继续播放」（这一行的语义是"接着听你的库"）；
 *    ② 方块封面接**真实数据**：我喜欢 / 播放历史 / 本地音乐取各自列表第一首封面，且用 Room Flow
 *    持续订阅 → 新增收藏、新播放、扫到新歌都会**实时换封面**；「我的歌单」取歌单封面，≥4 个时拼
 *    2×2 组合封面；③ 「导入歌单」入口从主屏**移除**（用户判定在主屏属多余，导入能力完整保留在资料库）。
 *
 * 封面直接用 Room Flow 订阅，不轮询、不手动刷新 —— 这不是破坏分层：既有
 * [GlassLocalSongsScreen] / [GlassLibraryScreen] 同样直接持 DAO 引用。
 *
 * 横屏 TwoPane 仍走原来的整宽卡（[HomeContinuePlayingSection] / [HomeRecommendationSection]），
 * 那两个函数因此必须保留 —— 不要因为"竖屏不用了"就删。
 */
@Composable
private fun HomeMineRow(
    dailySongs: List<Song>,
    onPlayDaily: (List<Song>, Int) -> Unit,
    onOpenSub: (String) -> Unit
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as MelodyFlowApp
    // 四类封面各自订阅：Flow 一旦发新值，对应方块的封面即时更替（用户要求"实时更换"）
    var favCover by remember { mutableStateOf<String?>(null) }
    var histCover by remember { mutableStateOf<String?>(null) }
    var localArt by remember { mutableStateOf<ImageBitmap?>(null) }
    var playlistCovers by remember { mutableStateOf<List<String>>(emptyList()) }
    // 本地曲目数：-1 = 未知（未扫描）。0 与"未知"分开，0 时留图标（用户：本地没歌显示图标就行）
    var localCount by remember { mutableIntStateOf(-1) }

    // 我喜欢：favorites 表按 addedAt DESC 第一首封面
    LaunchedEffect(Unit) {
        app.repository.getFavorites().collect { list ->
            favCover = list.firstOrNull()?.pic?.takeIf { it.isNotBlank() }
        }
    }
    // 播放历史：history 表按 playedAt DESC 第一首封面
    LaunchedEffect(Unit) {
        app.repository.getHistory().collect { list ->
            histCover = list.firstOrNull()?.pic?.takeIf { it.isNotBlank() }
        }
    }
    // 本地音乐：local_songs **不存封面字段**，只能从音频文件读内嵌图；提取在 IO 线程 + 进程级缓存
    LaunchedEffect(Unit) {
        app.repository.getLocalSongs().collect { list ->
            localCount = list.size
            val path = list.firstOrNull()?.filePath
            localArt = if (path.isNullOrBlank()) null else localArtOf(path)
        }
    }
    // 我的歌单：本地自建歌单前 4 个的封面（≥4 拼组合封面；不足则单图/空 → 图标）
    LaunchedEffect(Unit) {
        app.customPlaylistRepository.getPlaylists().collect { list ->
            playlistCovers = list.take(4).mapNotNull { pl ->
                runCatching { app.customPlaylistRepository.resolveCover(pl.id) }
                    .getOrNull()?.takeIf { it.isNotBlank() }
            }
        }
    }

    Section("继续播放") {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(GlassTokens.Layout.BlockGap)
        ) {
            item(key = "daily") {
                TodayBlock(songs = dailySongs, onPlay = onPlayDaily)
            }
            // LazyRow：只合成可见块，横滑不付出"全量合成"的代价
            item(key = "favorites") {
                MineEntryBlock(
                    label = "我喜欢",
                    glyph = Glyph.HEART,
                    tint = GlassTokens.Accent.Favorite,
                    covers = listOfNotNull(favCover)
                ) { onOpenSub("favorites") }
            }
            item(key = "playlists") {
                MineEntryBlock(
                    label = "我的歌单",
                    glyph = Glyph.LIST,
                    tint = GlassTokens.Accent.Playlist,
                    covers = playlistCovers
                ) { onOpenSub("playlists") }
            }
            item(key = "history") {
                MineEntryBlock(
                    label = "播放历史",
                    glyph = Glyph.CLOCK,
                    tint = GlassTokens.Accent.History,
                    covers = listOfNotNull(histCover)
                ) { onOpenSub("history") }
            }
            item(key = "localsongs") {
                MineEntryBlock(
                    label = "本地音乐",
                    glyph = Glyph.PHONE,
                    tint = GlassTokens.Accent.Local,
                    covers = emptyList(),
                    art = localArt,
                    subtitle = if (localCount > 0) "$localCount 首" else null
                ) { onOpenSub("localsongs") }
            }
        }
    }
}

/** 今日推荐方块：1:1 封面 + 文案。**无玻璃外壳**（用户 2026-09-25 反馈壳体突兀）。 */
@Composable
private fun TodayBlock(songs: List<Song>, onPlay: (List<Song>, Int) -> Unit) {
    val song = songs.firstOrNull()
    // morph 起点必须由方块自己上报，上层 onPlay 签名无需感知（与旧整宽卡同一约定）
    val holder = remember { CoverRectHolder() }
    Column(
        modifier = Modifier
            .width(GlassTokens.Layout.BlockWidth)
            .pressClick {
                reportCoverMorphStart(song?.getCoverUrl(), holder.rect)
                onPlay(songs, 0)
            }
    ) {
        NetCover(
            url = song?.getCoverUrl(),
            colors = coverColors(0),
            modifier = Modifier
                .coverRectReport(holder)
                .fillMaxWidth()
                .aspectRatio(1f),
            cornerShape = RoundedCornerShape(GlassTokens.Radius.Block)
        )
        BlockLabel(title = "今日推荐", subtitle = song?.name ?: "每日为你生成")
    }
}

/**
 * 「继续播放」入口方块：1:1 磁贴 + 文案。
 *
 * 封面优先级（用户 2026-09-25 要求：有数据就用真实封面，没数据留扁平图标）：
 *  ① [art] 非空 → 本地音频内嵌图（「本地音乐」专用；文件里没有内嵌图时为 null）；
 *  ② [covers] 恰好 1 张 → 单张真实封面（我喜欢 / 播放历史）；
 *  ③ [covers] ≥2 张 → 2×2 组合封面（我的歌单）；
 *  ④ 都没有 → 原来的扁平渐变磁贴 + 白色图标（与改造前观感完全一致，不是降级）。
 */
@Composable
private fun MineEntryBlock(
    label: String,
    glyph: Glyph,
    tint: Color,
    covers: List<String>,
    art: ImageBitmap? = null,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(GlassTokens.Layout.BlockWidth)
            .pressClick(onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(GlassTokens.Radius.Block))
        ) {
            when {
                art != null -> Image(
                    bitmap = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                covers.size == 1 -> NetCover(
                    url = covers[0],
                    colors = coverColors(0),
                    modifier = Modifier.fillMaxSize(),
                    cornerShape = RoundedCornerShape(GlassTokens.Radius.Block)
                )

                covers.size >= 2 -> ComboCover(covers)

                else -> IconTile(glyph = glyph, tint = tint)
            }
        }
        BlockLabel(title = label, subtitle = subtitle)
    }
}

/** 无封面时的扁平渐变磁贴（改造前的观感，原样保留）。 */
@Composable
private fun IconTile(glyph: Glyph, tint: Color) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(tint.copy(alpha = 0.62f), tint.copy(alpha = 0.34f))
                ),
                RoundedCornerShape(GlassTokens.Radius.Block)
            ),
        contentAlignment = Alignment.Center
    ) {
        GlyphCanvas(
            glyph = glyph,
            tint = Color.White,
            modifier = Modifier.size(30.dp),
            strokeWidth = 2f
        )
    }
}

/**
 * 2×2 组合封面（「我的歌单」专用）：取前 4 个歌单封面拼一张。
 * 不足 4 张时循环取用；圆角由外层 [MineEntryBlock] 统一裁切 —— 内部四格必须直角拼接，
 * 否则相邻两格的圆角会在拼缝处露出背景，形成一条"虚线缝"。
 */
@Composable
private fun ComboCover(urls: List<String>) {
    val quad = (0 until 4).map { urls[it % urls.size] }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            quad.take(2).forEachIndexed { i, u ->
                NetCover(
                    url = u,
                    colors = coverColors(i),
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    cornerShape = RectangleShape
                )
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            quad.drop(2).forEachIndexed { i, u ->
                NetCover(
                    url = u,
                    colors = coverColors(i + 2),
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    cornerShape = RectangleShape
                )
            }
        }
    }
}

/**
 * 本地封面缓存容量。键含目标边长（见 [localArtOf]），因此同时容纳首页大图与列表小图：
 * 96 条 × 小图 ≈ 20MB 量级，比"按曲库规模增长"可控得多，也不会一进列表就互相挤掉。
 */
private val localArtCache = object : LruCache<String, Any>(96) {
    override fun sizeOf(key: String, value: Any): Int = 1
}

/** 否定缓存哨兵：标记"该文件确认没有内嵌图"，避免每次重组都重新解一遍文件。 */
private val LOCAL_ART_NONE = Any()

private fun localArtKey(filePath: String, maxSide: Int): String = "$maxSide:$filePath"

/**
 * 取本地音频的内嵌封面（进程级缓存）。
 *
 * 为什么需要它：`local_songs` 表**不存封面**（[com.melodyflow.app.db.LocalSongEntity] 只有
 * filePath/title/artist/album 等文本字段），唯一来源是音频文件里的 ID3/APE 内嵌图，
 * 必须用 [android.media.MediaMetadataRetriever] 解一次文件。
 *
 * 三条约束：
 *  - 在 IO 线程解码，绝不占主线程（首页方块横滑时会频繁重组）；
 *  - 结果按「目标边长 + 文件路径」缓存，**含否定结果**（无内嵌图也记一笔），否则同一文件会被反复解码；
 *  - 默认长边缩到 600 —— 与 [NetCover] 的解码上限对齐（首页方块只有 108dp，
 *    不解码直接持有 3000px 的原图会在横滑时制造 GC 尖峰）；**列表行只需传小 [maxSide]**，
 *    否则一屏几十行的原尺寸位图会把缓存挤爆、也白占内存。
 *
 * 返回 null 表示"这个文件确实没封面"，由调用方回退成扁平图标（不是错误态）。
 */
internal suspend fun localArtOf(filePath: String, maxSide: Int = 600): ImageBitmap? = withContext(Dispatchers.IO) {
    val key = localArtKey(filePath, maxSide)
    localArtCache.get(key)?.let { return@withContext it as? ImageBitmap }
    val raw = runCatching {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(filePath)
            val bytes = retriever.embeddedPicture ?: return@runCatching null
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
    val shrunk = raw?.let { src ->
        val longSide = maxOf(src.width, src.height)
        if (longSide <= maxSide || longSide <= 0) src
        else android.graphics.Bitmap.createScaledBitmap(
            src,
            (src.width * maxSide.toFloat() / longSide).toInt().coerceAtLeast(1),
            (src.height * maxSide.toFloat() / longSide).toInt().coerceAtLeast(1),
            true
        )
    }
    val result = shrunk?.asImageBitmap()
    localArtCache.put(key, result ?: LOCAL_ART_NONE)
    result
}

/**
 * 方块下方文案（标题粗、可选副标题细，均单行省略）。
 * 只在 [Column] 作用域内调用（依赖 Column 纵向堆叠）。
 */
@Composable
private fun BlockLabel(title: String, subtitle: String?) {
    Spacer(Modifier.height(7.dp))
    // 2026-09-27：磁贴文案**没有玻璃外壳**（见 TodayBlock / MineEntryBlock 的注释），
    // 直接压在花壁纸上 → 与区块标题同一处理：按各自位置采样背景，自动取对比色。
    // 接入点选在这里而不是逐个磁贴：一处覆盖「今日推荐 + 我的音乐 5 个入口」的全部标题。
    val titleInk = rememberBackdropInk(InkRole.Primary)
    Text(
        text = title,
        fontSize = GlassTokens.Type.Label.fontSize,
        fontWeight = FontWeight.W800,
        color = titleInk.color,
        modifier = titleInk.modifier,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    if (subtitle != null) {
        Spacer(Modifier.height(1.dp))
        val subInk = rememberBackdropInk(InkRole.Secondary)
        Text(
            text = subtitle,
            fontSize = GlassTokens.Type.Micro.fontSize,
            color = subInk.color,
            modifier = subInk.modifier,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HomeRecommendationSection(
    dailySongs: List<Song>,
    onPlay: (List<Song>, Int) -> Unit
) {
    Section("今日推荐", "轮播") {
        TodayCard(songs = dailySongs, onPlay = onPlay)
    }
}

@Composable
private fun HomeRadioSection(
    reloadTick: Int,
    onMore: () -> Unit,
    onOpenRadio: () -> Unit,
    onOpenPrivateRadio: () -> Unit
) {
    // 命名红线：不点名具体平台，用"私人 / 漫游"这种中性且覆盖面更广的说法
    Section("电台漫游", "换一批", onMore = onMore) {
        RadioRow(onOpenRadio = onOpenRadio, onOpenPrivateRadio = onOpenPrivateRadio, reloadTick = reloadTick)
    }
}

@Composable
private fun HomeDiscoverSection(
    charts: List<Chart>,
    wall: List<Chart>,
    onOpenSongList: (Chart) -> Unit,
    onMoreWall: () -> Unit,
    includeRank: Boolean = true,
    includeWall: Boolean = true
) {
    Column {
        // QA 回归：排行榜无独立列表页，「更多」为假入口 → 移除（诚实降级）
        if (includeRank) Section("排行榜") { RankCard(charts = charts, onOpen = onOpenSongList) }
        if (includeWall) Section("歌单墙", "换一批", onMore = onMoreWall) { PlaylistWall(playlists = wall, onOpenSongList = onOpenSongList) }
    }
}

// 自绘状态栏已全部移除：整条沉浸式，顶部不再显示时间 / 电量 / WiFi。

// ==================================================================
// 区块：标题 + 更多
// ==================================================================

/**
 * 二级页通用顶部栏：返回键 + 标题 + 搜索图标（1:1 还原原型各二级页 .topbar）。
 * 供电台详情 / 我的收藏 / 我的歌单等二级页复用。
 */
@Composable
internal fun SubTopBar(
    title: String,
    onBack: () -> Unit,
    onSearch: (() -> Unit)? = null
) {
    // ponytail: 顶栏属"浮动层",按治理原则允许用玻璃;背景本体改由 KTGlassSurface 统一负责
    // (高端 = Haze 真背景模糊,低端自动 Fallback 成不透明面板)。
    KTGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        radius = LiquidGlassTokens.TopBarRadius
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .pressClick { onBack() },
                contentAlignment = Alignment.Center
            ) {
                GlyphCanvas(
                    glyph = Glyph.BACK,
                    tint = GlassTokens.Ink,
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.2f
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                fontSize = GlassTokens.Type.Title1.fontSize,
                fontWeight = FontWeight.W800,
                color = GlassTokens.Ink,
                modifier = Modifier.weight(1f)
            )
            // ponytail: 搜索键可点击（BUG-06）——调用方不传 onSearch 时保持纯展示无副作用
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(GlassTokens.OnBrandVeil, RoundedCornerShape(50))
                    .then(
                        if (onSearch != null) Modifier.pressClick { onSearch() } else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlyphCanvas(
                    glyph = Glyph.SEARCH,
                    tint = GlassTokens.Brand,
                    modifier = Modifier.size(17.dp),
                    strokeWidth = 2f
                )
            }
        }
    }
}

@Composable
internal fun Section(
    title: String,
    more: String? = null,
    onMore: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    // 原型 .sec{margin:20px 2px 10px}
    Spacer(Modifier.height(20.dp))
    // 2026-09-27「字体像素级采样自动对比色」：区块标题是**直接压在壁纸上**的文字，
    // 背景偏紫/偏暗时写死的深墨色对比度不足（黑字压紫底尤其糊）。
    // 这里按标题自身位置采样背景亮度，自动在「深墨 / 白系」之间取对比更强的一侧。
    val titleInk = rememberBackdropInk(InkRole.Primary)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = GlassTokens.Type.Title2.fontSize,
            fontWeight = FontWeight.W800,
            color = titleInk.color,
            modifier = titleInk.modifier
        )
        Spacer(Modifier.weight(1f))
        if (more != null) {
            // ponytail: more 文案可点击（修"换一批/清空"点了没反应），传 onMore 才可点
            val moreMod = if (onMore != null) Modifier.pressClick { onMore() } else Modifier
            // 2026-09-27：原本写死品牌紫 —— 紫字压紫底比黑字更糊，同样按位置自适应（暗底退白）
            val moreInk = rememberBackdropInk(InkRole.Brand)
            Text(
                text = more,
                fontSize = GlassTokens.Type.Label.fontSize,
                fontWeight = FontWeight.W700,
                color = moreInk.color,
                modifier = moreInk.modifier.then(moreMod)
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    content()
}

// ==================================================================
// 标题卡
// ==================================================================

@Composable
internal fun HeroCard(
    eggMode: EggModeManager.EggMode = EggModeManager.EggMode.NONE,
    /** 最近**检测到**的模式（未必已激活）。检测到即露出表情包，给用户一个可见的手动入口。 */
    eggDetected: EggModeManager.EggMode = EggModeManager.EggMode.NONE,
    onEggClick: () -> Unit = {}
) {
    // 显示哪个表情包：已激活优先，其次"检测到但没进"
    val displayMode = if (eggMode != EggModeManager.EggMode.NONE) eggMode else eggDetected
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // V24 彩蛋：占位色块 → 对应表情包（点击呼出管理/询问弹层）
            // 2026-09-27 修复"彩蛋无法被正常触发"：
            //   原实现只在**已激活**时给表情包挂 clickable，未激活时是个**不可点击**的 GradientOrb。
            //   而唯一另一条入口（冷启动自动弹窗）被 EggModeManager.hasAsked 永久闸门压制
            //   （KEY_ASKED 一旦写入永不清除 + 覆盖安装保留数据）→ 自动不弹、手动点不动，双保险锁死。
            //   现在无论激活与否，头像都是一块可点区域：激活→管理模式；检测到未激活→发起询问。
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onEggClick() }
            ) {
                if (displayMode != EggModeManager.EggMode.NONE) {
                    Image(
                        painter = painterResource(EggModeManager.memeRes(displayMode)),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    GradientOrb(
                        modifier = Modifier.fillMaxSize(),
                        colors = listOf(GlassTokens.AvatarFrom, GlassTokens.AvatarTo)
                    )
                }
            }
            Spacer(Modifier.width(13.dp))
            Column {
                Text(
                    text = "星河低语",
                    fontSize = GlassTokens.Type.Title1.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink,
                    letterSpacing = GlassTokens.Tracking.Wide
                )
                Text(
                    // V24 彩蛋：激活模式后问候语替换为对应词库随机一条（同次会话内稳定）
                    text = if (eggMode == EggModeManager.EggMode.NONE) "傍晚好，给你留了几首慢一点的歌"
                    else remember(eggMode) { EggModeManager.randomQuote(eggMode) },
                    fontSize = GlassTokens.Type.Label.fontSize,
                    color = GlassTokens.InkSub,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** V24 彩蛋：模式询问 / 退出管理弹层（居中玻璃卡 + 表情包） */
@Composable
internal fun EggModeOverlay(
    mode: EggModeManager.EggMode,
    alreadyActive: Boolean,
    onEnter: () -> Unit,
    onExit: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GlassTokens.Scrim.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        GlassCard(modifier = Modifier.padding(horizontal = 40.dp)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(20.dp)
                    // 吞掉卡片内点击，不透传给遮罩
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { }
            ) {
                Image(
                    painter = painterResource(EggModeManager.memeRes(mode)),
                    contentDescription = null,
                    modifier = Modifier
                        .size(120.dp)
                        .clip(RoundedCornerShape(GlassTokens.Radius.Block)),
                    contentScale = ContentScale.Crop
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = EggModeManager.askTitle(mode),
                    fontSize = GlassTokens.Type.Title2.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    text = EggModeManager.askBody(mode),
                    fontSize = GlassTokens.Type.Label.fontSize,
                    color = GlassTokens.InkSub,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (alreadyActive) {
                        PillButton("退出彩蛋", ghost = true) { onExit() }
                        PillButton("继续") { onDismiss() }
                    } else {
                        PillButton("保持默认", ghost = true) { onDismiss() }
                        PillButton("进入模式") { onEnter() }
                    }
                }
            }
        }
    }
}

// ==================================================================
// 个性电台（双卡）
// ==================================================================

@Composable
internal fun RadioRow(
    onOpenRadio: () -> Unit = {},
    onOpenPrivateRadio: () -> Unit = {},
    reloadTick: Int = 0
) {
    // 私人电台 = 网易云私人FM（唯一真实数据源，读取失败/未登录即回退纯色占位）
    var fmSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var roamSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    val ctx = LocalContext.current
    val iLoggedIn = NeteaseAuthManager.isLoggedIn()
    val qLoggedIn = QqAuthManager.isLoggedIn()
    val repo = (ctx.applicationContext as MelodyFlowApp).repository
    // ponytail: 依赖 reloadTick —— "换一批"递增触发重拉一批新歌/新封面
    // PERF-04(2026-09-13)：两请求改真并行（原串行串接等待，首页首帧变慢）
    LaunchedEffect(reloadTick) {
        launch {
            if (iLoggedIn) runCatching {
                // ponytail: V23 服务端单次只回1首时，批量拉取合并去重，保证"共 N 首"可连续播
                val r = repo.getPersonalFmBatch()
                if (r is ApiResult.Success) fmSongs = r.data
            }
        }
        launch {
            if (qLoggedIn) runCatching {
                // ponytail: 漫游电台真实封面——取 QQ 电台首批，仅为了首页卡 3 张封面展示
                val r = repo.getQqRadio()
                if (r is ApiResult.Success) roamSongs = r.data
            }
        }
    }
    // 2026-09-13 用户反馈：私人电台与漫游电台体验统一——点卡片先进详情页（Head 卡 + 正在播放
    // + 稍后播放），在详情页点「开始收听」走电台模式自动续播；不再点击直接播放。
    // 未登录仍引导登录（原 onOpenRadio 语义）。
    fun openPrivateFmDetail() {
        if (!iLoggedIn) { onOpenRadio(); return }
        onOpenPrivateRadio()
    }
    // ponytail: 封面不足3张时循环复用真实封面填满3格，避免两侧落下纯色占位块（用户反馈：2首是占位色块）
    val fill3: (List<String>) -> List<String> = { list ->
        if (list.isEmpty()) emptyList() else (list + list + list).take(3)
    }
    val fmCovers = fill3(fmSongs.take(3).map { it.getCoverUrl() }.filter { it.isNotBlank() })
    val roamCovers = fill3(roamSongs.take(3).map { it.getCoverUrl() }.filter { it.isNotBlank() })

    // 左右并排两张电台卡（不上下堆叠，节省顶部空间）
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        PrivateRadioCard(
            name = "私人电台",
            desc = if (iLoggedIn) "按口味生成" else "请登录后查看",
            modifier = Modifier.weight(1f),
            coverUrls = if (iLoggedIn) fmCovers else emptyList(),
            fmCount = if (iLoggedIn) fmSongs.size else 0,
            locked = !iLoggedIn,
            onClick = ::openPrivateFmDetail
        )
        RadioCard(
            name = "漫游电台",
            desc = if (qLoggedIn) "全平台随机漫游" else "请登录后查看",
            modifier = Modifier.weight(1f),
            coverUrls = if (qLoggedIn) roamCovers else emptyList(),
            colors = listOf(coverColors(3), coverColors(4), coverColors(1)),
            locked = !qLoggedIn,
            onClick = onOpenRadio
        )
    }
}

// ==================================================================
// 私人电台：圆形专辑 · 扇形排布（中间最大，左右各一张微倾斜）
// ==================================================================

/** 私人电台卡：三张圆形专辑呈扇形，真实封面由 [coverUrls] 提供，缺失时回退纯色 */
@Composable
private fun PrivateRadioCard(
    name: String,
    desc: String,
    modifier: Modifier = Modifier,
    coverUrls: List<String>,
    fmCount: Int = 0,
    locked: Boolean = false,
    onClick: () -> Unit = {}
) {
    GlassCard(modifier = modifier, onClick = onClick) {
        Column(Modifier.padding(12.dp)) {
            if (locked) {
                // 未登录：隐藏封面/播放钮，仅留锁定提示，不显示色块占位
                Box(modifier = Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                    GlyphCanvas(glyph = Glyph.LOCK, tint = GlassTokens.Ink3, modifier = Modifier.size(22.dp), strokeWidth = 1.8f)
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    RadioDisc(
                        url = coverUrls.getOrNull(1),
                        colors = coverColors(3),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset(x = (-38).dp, y = 6.dp)
                            .rotate(-15f)
                            .size(42.dp)
                    )
                    RadioDisc(
                        url = coverUrls.getOrNull(2),
                        colors = coverColors(4),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset(x = 38.dp, y = 6.dp)
                            .rotate(15f)
                            .size(42.dp)
                    )
                    RadioDisc(
                        url = coverUrls.getOrNull(0),
                        colors = coverColors(0),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(52.dp)
                    )
                }
            }
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = name,
                        fontSize = GlassTokens.Type.Body.fontSize,
                        fontWeight = FontWeight.W800,
                        color = GlassTokens.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (fmCount > 0) "共 $fmCount 首 · $desc" else desc,
                        fontSize = GlassTokens.Type.Micro.fontSize,
                        fontWeight = FontWeight.W500,
                        color = if (locked) GlassTokens.Brand else GlassTokens.InkSub
                    )
                }
                // ponytail: V23 圆钮此前未传 onClick，内部 pressClick{} 吞掉点击成为死区——
                // 用户点最显眼的播放圆钮毫无反应。现接上卡片自身的播放动作。
                if (!locked) GradientCircleButton(size = 26.dp, glyph = Glyph.PLAY, iconSize = 11.dp, onClick = onClick)
            }
        }
    }
}

/** 圆形专辑封面：有真实 URL 用 Glide 加载，否则回退纯色渐变 */
@Composable
private fun RadioDisc(url: String?, colors: List<Color>, modifier: Modifier = Modifier) {
    // V28e 性能：滚动简化模式下去掉圆形裁切（改矩形），圆形 stencil 同样是 GPU 主负载；快滚不可辨，停下恢复圆。
    val discShape = CircleShape
    val disc = Modifier
        .clip(discShape)
        .border(2.dp, GlassTokens.CoverRing, discShape)
    NetCover(url, colors, modifier = modifier.then(disc), cornerShape = discShape)
}

/**
 * 网络封面（方形圆角）：有 URL 用 Glide 加载真实图，否则回退纯色渐变。
 * 首页榜单 / 歌单墙 / 最近播放等真实封面统一走这里。圆角形状由 [cornerShape] 决定。
 */
// ponytail: 封面同步解码并发闸（见 NetCover.withPermit），进程级共享，限制瞬时加载数防卡顿
private val coverLoadWait = Semaphore(4)

/**
 * 进程级封面位图 LRU。
 *
 * 为什么必须要有它：`NetCover` 的位图由 `remember(url)` 持有，而列表条目滚出视口后这份
 * remember 状态会被 dispose；滚回来时 `bmp == null`，只能重新走一次 Glide 解码 + 位图拷贝。
 * 再叠上 `coverLoadWait`（并发上限 4）的串行闸门，表现就是"松手之后封面一张接一张才淡入"。
 *
 * 缓存命中后滚出/滚回都是零解码直接出图，也顺带消掉加载期那一次占位色块闪现。
 *
 * 预算 32MB：单张 600×600 ARGB_8888 ≈ 1.44MB，约可缓存 22 张（一屏出头）。
 * 超预算按 LRU 淘汰，不会无限增长。
 */
private const val COVER_CACHE_BYTES = 32 * 1024 * 1024

private val coverBitmapCache = object : LruCache<String, ImageBitmap>(COVER_CACHE_BYTES) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

// ⛔ 红线（2026-09-24）：封面渲染**保真优先**。禁止为帧预算压缩封面解码尺寸或缓存质量。
// 性能只允许从"运动中看不见的修饰层"下手（见下方 frozen 分支：跳过 Crossfade / 圆角裁切），
// 绝不动位图本身的像素。解码上限与 LRU 预算见 NetCover 内部注释。
@Composable
internal fun NetCover(
    url: String?,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    cornerShape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(GlassTokens.Radius.Small),
    /** 加载期占位：true=显示渐变占位块，false=透明等待（图片淡入）。缓存页等已在本机的封面用 false 避免色块闪现 */
    showPlaceholder: Boolean = true
) {
    // 先查 LRU：滚出视口再滚回来时直接命中，不重新解码、也不会闪一次占位色块。
    var bmp by remember(url) {
        mutableStateOf(url?.takeIf { it.isNotBlank() }?.let(coverBitmapCache::get))
    }
    val ctx = LocalContext.current
    LaunchedEffect(url) {
        if (url.isNullOrBlank()) { bmp = null; return@LaunchedEffect }
        if (bmp != null) return@LaunchedEffect   // LRU 命中，无需解码
        val loaded = withContext(Dispatchers.IO) {
            // ponytail: Glide submit().get() 是阻塞式同步解码，首页/搜索最多会同时来 30+ 封面。
            // 用信号量把并发压到 4，避免瞬时吃满 IO 池 + 大量大位图导致内存/GC 压力、主线程卡顿(ANR)。
            // 上限=4 是保守值，可依设备内存调大；换 Coil/异步 Target 可彻底去阻塞，属升级路径。
            coverLoadWait.withPermit {
                runCatching {
                    val f = Glide.with(ctx).asBitmap().load(url).centerCrop()
                        // ⛔ 红线（2026-09-24 产品决策）：**封面不做画质压缩** —— 高级感优先于帧预算。
                        // 600 是"防 ANR"的上限，不是画质妥协：界面最大封面约 200dp(≈560px @density 2.75)
                        // → 600 实际不损任何可见画质。
                        // 曾评估"600→200 换帧率"的杠杆（任务 #10 杠杆 2），已明确否决：禁止为省帧/省内存
                        // 下调此值。要提帧请从并发闸(coverLoadWait)/LRU 预算/合成层下手，不动解码尺寸。
                        // 它存在的理由：避免超大原图全分辨率解码后绘制报
                        // "Canvas: trying to draw too large bitmap"，导致历史页 ANR 僵尸化。
                        .override(600, 600).submit()
                    try {
                        // submit() 返回的 bitmap 归 Glide 位图池所有，finally 的 clear() 会回收它。
                        // 先拷一份不可变副本，避免之后绘制用到已回收位图而 "trying to use a recycled bitmap"。
                        f.get()?.copy(Bitmap.Config.ARGB_8888, false)
                    } catch (e: Exception) {
                        null
                    } finally {
                        Glide.with(ctx).clear(f)
                    }
                }.getOrNull()
            }
        }
        loaded?.let {
            val image = it.asImageBitmap()
            coverBitmapCache.put(url, image)
            bmp = image
        }
    }
    val img = bmp
    // V29 修复：滚动期**不再**把封面替换成渐变占位块。
    // 原 V28d 在滚动中把 Crossfade 的目标直接置为 null → 屏上每一张封面瞬间变成纯色块，
    // 松手才淡回真图，正是用户反馈的"一滑动唱片全变成占位色块"。
    // 封面是已解码好的纹理，滚动期照常绘制；配合上面的 LRU，滚出滚回都直接出图。
    // ponytail: 封面解码完成后经 Crossfade 淡入。加载期按 showPlaceholder 决定显渐变块还是透明。
    // 已在本机/缓存(缓存页、最近播放)的封面加载极快，淡入瞬时完成，不会造成明显延迟；
    // 但若加载期也显示渐变块，用户会先看到"一大块纯色占位"再跳成真图（观感=占位色块闪现）。
    // 缓存页传 showPlaceholder=false 让加载期透明，图片一到便平滑淡入，彻底消掉色块。
    // ponytail(fix): 这里不能再用 matchParentSize()——Crossfade 内部不是直接 Box 父级，
    // ParentData 匹配断链会让内容尺寸塌成 0 → 封面/占位全白屏（即本版本"封面全丢"根因）。
    // 用 fillMaxSize() 按 Crossfade 传递的约束填充容器，二者同样填满 88dp 盒子。
    // V28e 性能：滚动简化模式下去掉圆角裁切（改矩形），去除 Skia 圆角 stencil 开销；快滚不可辨，停下恢复圆角。
    // PERF(2026-09-24)：滚动中**跳过 Crossfade**。列表快速滑动时，每个滚入视口的行都会新发起
    // 一次封面加载（LRU 32MB ≈ 22 张，长列表基本全落空），随后每行各跑一条淡入动画 ——
    // 十几条动画同时逐帧重组 + 双层 alpha 合成，正是"滑动一卡一卡"的次要来源。
    // 滚动中直接出图（或占位块），松手恢复淡入：淡入是修饰层，封面本身照旧绘制。
    val frozen = LocalGlassShimmerFrozen.current
    Box(modifier = modifier.clip(cornerShape)) {
        if (frozen) {
            if (img != null) {
                Image(
                    bitmap = img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (showPlaceholder) {
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(colors)))
            }
        } else {
            Crossfade(targetState = img, animationSpec = tween(MfMotion.D_CROSSFADE), label = "netCoverFade") { target ->
                if (target != null) {
                    Image(
                        bitmap = target,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (showPlaceholder) {
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(colors)))
                } else {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
    }
}

/**
 * 电台卡片：左右并排时的紧凑版，每张内部自带三张封面（中间略高为焦点）。
 * 接真实数据时把 coverColors(i) 换成真实封面 URL 即可，布局无需再动。
 */
@Composable
internal fun RadioCard(
    name: String,
    desc: String,
    modifier: Modifier = Modifier,
    coverUrls: List<String> = emptyList(),
    colors: List<List<Color>>,
    locked: Boolean = false,
    onClick: () -> Unit = {}
) {
    GlassCard(modifier = modifier, onClick = onClick) {
        Column(Modifier.padding(12.dp)) {
            if (locked) {
                // 未登录：隐藏封面/播放钮，仅留锁定提示，不显示色块占位
                Box(modifier = Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                    GlyphCanvas(glyph = Glyph.LOCK, tint = GlassTokens.Ink3, modifier = Modifier.size(22.dp), strokeWidth = 1.8f)
                }
            } else {
                // ponytail: 漫游电台同样用扇形排布（与私人电台一致的三张封面，真实URL缺失时回退纯色）
                Box(modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    colors.getOrNull(0)?.let {
                        RadioDisc(coverUrls.getOrNull(0), it, Modifier.align(Alignment.Center).offset(x = (-38).dp, y = 6.dp).rotate(-15f).size(42.dp))
                    }
                    colors.getOrNull(2)?.let {
                        RadioDisc(coverUrls.getOrNull(1), it, Modifier.align(Alignment.Center).offset(x = 38.dp, y = 6.dp).rotate(15f).size(42.dp))
                    }
                    colors.getOrNull(1)?.let {
                        RadioDisc(coverUrls.getOrNull(2), it, Modifier.align(Alignment.Center).size(52.dp))
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = name,
                        fontSize = GlassTokens.Type.Body.fontSize,
                        fontWeight = FontWeight.W800,
                        color = GlassTokens.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = desc,
                        fontSize = GlassTokens.Type.Micro.fontSize,
                        fontWeight = FontWeight.W500,
                        color = if (locked) GlassTokens.Brand else GlassTokens.InkSub
                    )
                }
                if (!locked) GradientCircleButton(size = 26.dp, glyph = Glyph.PLAY, iconSize = 11.dp, onClick = onClick)
            }
        }
    }
}

// ==================================================================
// 今日推荐
// ==================================================================

@Composable
internal fun TodayCard(songs: List<Song> = emptyList(), onPlay: ((List<Song>, Int) -> Unit)? = null) {
    val song = songs.firstOrNull()
    // 卡片封面矩形（非 State）：点击时作为播放页封面 morph 的起点。
    // 桥在**本卡片内部**写入 —— 上层 onPlay 签名与各调用点因此无需感知 morph。
    val holder = remember { CoverRectHolder() }
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = if (onPlay == null) null else {
            {
                reportCoverMorphStart(song?.getCoverUrl(), holder.rect)
                onPlay(songs, 0)
            }
        }
    ) {
        Column(Modifier.padding(15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NetCover(
                    url = song?.getCoverUrl(),
                    colors = coverColors(0),
                    modifier = Modifier.coverRectReport(holder).size(88.dp),
                    cornerShape = RoundedCornerShape(GlassTokens.Radius.Block)
                )
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (songs.isNotEmpty()) "为你精选 · ${songs.size} 首" else "今日推荐 · 加载中",
                        fontSize = GlassTokens.Type.Title2.fontSize,
                        fontWeight = FontWeight.W800,
                        color = GlassTokens.Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = song?.let { "${it.name} · ${it.artist}" } ?: "每日为你生成",
                        fontSize = GlassTokens.Type.Label.fontSize,
                        color = GlassTokens.InkSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(11.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillChip("安静")
                PillChip("傍晚")
                PillChip("循环")
            }

            Spacer(Modifier.height(11.dp))
            PrimaryButton(text = "立即播放")
        }
    }
}

// ==================================================================
// 快捷入口（3×2）
// ==================================================================

@Composable
internal fun QuickGrid() {
    // ponytail: 快捷入口是纯功能网格，无视觉焦点，用轻量卡降低滚动 GPU 负载（PERF-01）
    GlassCardLight(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(15.dp)) {
            val ctx = LocalContext.current
            fun showRecognizer() {
                // RecognizerFragment 是 BottomSheetDialogFragment，用 Activity 的 fragmentManager 弹出
                val host = ctx as? FragmentActivity ?: return
                com.melodyflow.app.recognizer.RecognizerFragment().show(host.supportFragmentManager, "recognizer")
            }
            // 每项带真实跳转目标（与旧版首页一致：识曲→BottomSheet，其余→各自 Activity）
            // 标识色统一取自 GlassTokens.Accent，不再就地写字面量
            val items = listOf(
                QuickItemSpec("听歌识曲", Glyph.MIC, GlassTokens.Accent.Recognize) {
                    showRecognizer()
                },
                QuickItemSpec("情绪电台", Glyph.SPARK, GlassTokens.Accent.Mood) {
                    runCatching { ctx.startActivity(Intent(ctx, MoodRadioActivity::class.java)) }
                },
                QuickItemSpec("音乐星座", Glyph.STAR, GlassTokens.Accent.Astrology) {
                    runCatching { ctx.startActivity(Intent(ctx, com.melodyflow.app.ui.astrology.MusicAstrologyActivity::class.java)) }
                },
                QuickItemSpec("音迹报告", Glyph.REPORT, GlassTokens.Accent.SoundTrail) {
                    runCatching { ctx.startActivity(Intent(ctx, SoundTrailActivity::class.java)) }
                },
                QuickItemSpec("时光机", Glyph.CLOCK, GlassTokens.Accent.TimeMachine) {
                    runCatching { ctx.startActivity(Intent(ctx, TimeMachineActivity::class.java)) }
                },
                QuickItemSpec("听歌统计", Glyph.CHART, GlassTokens.Accent.Stats) {
                    runCatching { ctx.startActivity(Intent(ctx, com.melodyflow.app.ui.listeningstats.ListeningStatsActivity::class.java)) }
                },
            )
            for (row in 0 until 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(GlassTokens.Layout.BlockGap)
                ) {
                    for (col in 0 until 3) {
                        val spec = items[row * 3 + col]
                        QuickItem(
                            label = spec.label,
                            glyph = spec.glyph,
                            tint = spec.tint,
                            onClick = spec.onClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (row == 0) Spacer(Modifier.height(15.dp))
            }
        }
    }
}

/** pojntail: 快捷入口规格——名称 + 图标 + 主题色 + 点击跳转（真实页面） */
internal data class QuickItemSpec(
    val label: String,
    val glyph: Glyph,
    val tint: Color,
    val onClick: () -> Unit
)

@Composable
internal fun QuickItem(
    label: String,
    glyph: Glyph,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .let { if (onClick != null) it.pressClick(onClick) else it },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        GlyphIcon(glyph = glyph, tint = tint, size = 40.dp, corner = 14.dp, iconSize = 22.dp)
        Text(
            text = label,
            fontSize = GlassTokens.Type.Micro.fontSize,
            fontWeight = FontWeight.W700,
            color = GlassTokens.Ink,
            textAlign = TextAlign.Center,
            lineHeight = GlassTokens.Type.Micro.lineHeight
        )
    }
}

// ==================================================================
// 排行榜
// ==================================================================

@Composable
internal fun RankCard(charts: List<Chart> = emptyList(), onOpen: (Chart) -> Unit = {}) {
    val shown = charts.take(4)
    // ponytail: 排行榜区块包含 4 行榜单，用轻量卡降低滚动 GPU 负载（PERF-01）
    GlassCardLight(modifier = Modifier.fillMaxWidth()) {
        if (shown.isEmpty()) {
            // 空态：加载中 / 无数据时占位，避免空白塌陷
            Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                Text("榜单加载中", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink3)
            }
        } else {
            Column {
                shown.forEachIndexed { i, chart ->
                    val colors = coverColors(i)
                    RankRow(
                        no = (i + 1).toString(),
                        title = chart.name,
                        desc = chartSub(chart),
                        tint = colors.getOrElse(0) { GlassTokens.Brand },
                        cover = {
                            ChartCover(
                                chart = chart,
                                colors = colors,
                                modifier = Modifier.size(36.dp),
                                corner = 12.dp
                            )
                        },
                        onClick = { onOpen(chart) }
                    )
                }
            }
        }
    }
}

/** 榜单/歌单副标题（按数据源命名，与 View 版一致） */
internal fun chartSub(chart: Chart): String = when (chart.server) {
    "netease" -> "网易云 · 实时更新"
    "tencent" -> "QQ 音乐 · 每日"
    else -> "实时更新"
}

/**
 * 榜单 / 歌单封面：异步取首曲真实封面（榜单与歌单走各自接口），失败回退纯色。
 * 与 View 版 fillChartCover 同策略，但改为局部分解复用封装。
 */
@Composable
internal fun ChartCover(
    chart: Chart,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp
) {
    // 数据源自带封面（网易云官方 personalized 接口直接返回 picUrl）→ 零请求直接用。
    // 只有内置榜单这类没有 picUrl 的，才走 getChartCoverUrl（limit=1 + 进程级缓存 + 并发合流）。
    val preset = chart.getCoverUrl()
    var url by remember(chart) { mutableStateOf(preset.ifEmpty { null }) }
    val ctx = LocalContext.current
    LaunchedEffect(chart) {
        // 已有现成封面 → 一个网络请求都不发
        if (preset.isNotEmpty()) return@LaunchedEffect
        // 并发封面拉取错峰：按 id 抖 0–240ms，摊平首屏网络尖峰，减轻主线程 Looper 压力
        delay(chart.id.hashCode().mod(5) * 60L)
        val repo = (ctx.applicationContext as MelodyFlowApp).repository
        url = runCatching { repo.getChartCoverUrl(chart.server, chart.id) }.getOrNull()
    }
    NetCover(url = url, colors = colors, modifier = modifier, cornerShape = RoundedCornerShape(corner))
}

@Composable
internal fun RankRow(
    no: String,
    title: String,
    desc: String,
    tint: Color,
    cover: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp)
                .let { if (onClick != null) it.pressClick(onClick) else it },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = no,
                fontSize = GlassTokens.Type.Body.fontSize,
                fontWeight = FontWeight.W800,
                color = tint,
                modifier = Modifier.width(14.dp)
            )
            Spacer(Modifier.width(6.dp))
            if (cover != null) {
                cover()
            } else {
                GlyphIcon(glyph = Glyph.CHART, tint = tint, size = 36.dp, corner = 12.dp, iconSize = 19.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink
                )
                Spacer(Modifier.height(2.dp))
                Text(text = desc, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
            }
            ArrowRight()
        }
        // 原型 .row + .row{border-top:1px solid rgba(122,99,196,.09)}
        if (no != "3") {
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(GlassTokens.Divider)
            )
        }
    }
}

// ==================================================================
// 歌单墙（2 列）
// ==================================================================

@Composable
internal fun PlaylistWall(
    playlists: List<Chart> = emptyList(),
    onOpenSongList: (Chart) -> Unit = {}
) {
    val shown = playlists.take(4)
    // ponytail: 歌单墙 4 张封面卡，用轻量卡降低滚动 GPU 负载（PERF-01）
    GlassCardLight(modifier = Modifier.fillMaxWidth()) {
        if (shown.isEmpty()) {
            // 空态：加载中 / 无数据时占位，避免空白塌陷
            Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                Text("歌单加载中", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink3)
            }
            return@GlassCardLight
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val rows = (shown.size + 1) / 2
            for (row in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    for (col in 0 until 2) {
                        val idx = row * 2 + col
                        if (idx < shown.size) {
                            val chart = shown[idx]
                            val colors = coverColors(idx)
                            PlaylistCard(
                                title = chart.name,
                                count = if (chart.isPlaylist) "歌单 · 精选" else chartSub(chart),
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenSongList(chart) },
                                cover = {
                                    // 歌单墙封面偏大 → 缩到约原尺寸 46%（比一半小一点），
                                    // 居中呈现，弱化「大唱片」的压迫感，留白更通透。
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = androidx.compose.ui.Alignment.Center
                                    ) {
                                        ChartCover(
                                            chart = chart,
                                            colors = colors,
                                            modifier = Modifier
                                                .fillMaxWidth(0.46f)
                                                .aspectRatio(1f),
                                            corner = 14.dp
                                        )
                                    }
                                }
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaylistCard(
    title: String,
    count: String,
    modifier: Modifier = Modifier,
    // QA 全量回归：歌单墙卡接真点击（主页/搜索页共用），null 则纯展示
    onClick: (() -> Unit)? = null,
    cover: (@Composable () -> Unit)? = null
) {
    // ponytail: PlaylistCard 在歌单墙 2×2 网格中重复 4 次，是最密集的玻璃卡，用轻量版（PERF-01）
    GlassCardLight(modifier = modifier, onClick = onClick) {
        Column(Modifier.padding(8.dp)) {
            if (cover != null) {
                cover()
            } else {
                GradientCover(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                    corner = 14.dp,
                    colors = listOf(GlassTokens.AvatarFrom, GlassTokens.AvatarTo)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = title,
                fontSize = GlassTokens.Type.Body.fontSize,
                fontWeight = FontWeight.W700,
                color = GlassTokens.Ink,
                lineHeight = GlassTokens.Leading.Tight,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(text = count, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ==================================================================
// 最近播放
// ==================================================================

@Composable
internal fun RecentCard(history: List<HistoryEntity> = emptyList(), onPlay: (HistoryEntity) -> Unit = {}) {
    val shown = history.take(8)
    // ponytail: 最近播放含 8 行，用轻量卡降低滚动 GPU 负载（PERF-01）
    GlassCardLight(modifier = Modifier.fillMaxWidth()) {
        if (shown.isEmpty()) {
            // 空态：无播放记录时占位，避免空白塌陷
            Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                Text("暂无播放记录", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink3)
            }
            return@GlassCardLight
        }
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            shown.forEachIndexed { i, e ->
                RecentRow(
                    entity = e,
                    isLast = i == shown.lastIndex,
                    onPlayRect = { rect -> reportCoverMorphStart(e.pic, rect); onPlay(e) }
                )
            }
        }
    }
}

/** 最近播放单行：真实封面（NetCover 回调纯色）+ 曲名/歌手 + 播放次数 */
@Composable
internal fun RecentRow(
    entity: HistoryEntity,
    isLast: Boolean,
    onPlayRect: (android.graphics.Rect?) -> Unit = {}
) {
    // 行封面矩形（非 State，滚动期零重组）——点击时交给播放页做"同一张封面"飞入补间
    val holder = remember { CoverRectHolder() }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressClick { onPlayRect(holder.rect) }
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NetCover(
                url = entity.pic,
                colors = coverColors(0),
                modifier = Modifier.coverRectReport(holder).size(36.dp),
                cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entity.name,
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = entity.artist,
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (entity.playCount > 1) "${entity.playCount} 次" else "最近",
                fontSize = GlassTokens.Type.Caption.fontSize,
                color = GlassTokens.Ink3
            )
        }
        if (!isLast) {
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(GlassTokens.Divider)
            )
        }
    }
}

/**
 * 通用歌曲行（首页 / 榜单 / 平台歌单共用）。
 *
 * [onLongClick] 传值即开启长按多选：此时单击也不再"直接播放"，而是交给 [onClick] 由调用方
 * 决定是勾选还是播放 —— 长按抬手常会连带触发一次单击，若两件事都做就会"勾着勾着跳播放页"。
 * [selected] 为 true 时在最左侧显示勾选圈（与 [SelectionTick] 同一视觉）。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun SongRow(
    title: String,
    artist: String,
    duration: String,
    index: Int? = null,
    isLast: Boolean = false,
    cover: (@Composable () -> Unit)? = null,
    coverRectHolder: CoverRectHolder? = null,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 13.dp)
                .let { base ->
                    when {
                        onLongClick != null -> base.combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onClick?.invoke() },
                            onLongClick = onLongClick
                        )
                        onClick != null -> base.pressClick { onClick() }
                        else -> base
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                SelectionTick(checked = true)
                Spacer(Modifier.width(9.dp))
            }
            if (index != null) {
                Text(
                    text = index.toString(),
                    fontSize = GlassTokens.Type.Body.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(22.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            if (cover != null) {
                // ponytail: 行封面可注入真实封面；不传时保留默认渐变占位，避免破坏既有调用点
                Box(modifier = Modifier.coverRectReport(coverRectHolder)) { cover() }
            } else {
                GradientCover(
                    modifier = Modifier.coverRectReport(coverRectHolder).size(36.dp),
                    corner = 12.dp,
                    colors = listOf(GlassTokens.AvatarFrom, GlassTokens.AvatarTo)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = artist,
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = duration,
                fontSize = GlassTokens.Type.Caption.fontSize,
                color = GlassTokens.Ink3
            )
        }
        if (!isLast) {
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(GlassTokens.Divider)
            )
        }
    }
}

// ==================================================================
// 底部浮层：MiniPlayer + 三 Tab（磨砂玻璃）
// ==================================================================

@Composable
internal fun MiniPlayerBar(
    song: Song? = null,
    isPlaying: Boolean = true,
    onClick: (() -> Unit)? = null,
    onTogglePlay: () -> Unit = {},
    onLayoutRect: (Rect) -> Unit = {}
) {
    val defaultOnClick = LocalOpenMiniPlayer.current
    // ponytail: 浮动层统一改走 KTGlassSurface(内部按设备分级分流转 Haze / 平面)
        KTGlassSurface(
            onClick = { (onClick ?: defaultOnClick)() },
            modifier = Modifier
                .size(width = GlassTokens.MiniPlayerWidth, height = GlassTokens.MiniPlayerHeight)
                .onGloballyPositioned { c ->
                    val tl = c.localToWindow(Offset.Zero)
                    val br = c.localToWindow(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
                    onLayoutRect(Rect(tl.x, tl.y, br.x, br.y))
                }
        ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 6.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 圆形真实封面：有 URL 用 Glide，无则回退纯色
            NetCover(
                url = song?.getCoverUrl(),
                colors = GlassTokens.BrandGradient,
                modifier = Modifier.size(42.dp),
                cornerShape = CircleShape
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = song?.name ?: "夜空中最亮的星",
                    fontSize = GlassTokens.Type.Label.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = song?.artist ?: "逃跑计划",
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            EqualizerBars(isPlaying = isPlaying)
            Spacer(Modifier.width(9.dp))
            GradientCircleButton(
                size = 28.dp,
                glyph = if (isPlaying) Glyph.PAUSE else Glyph.PLAY,
                iconSize = 12.dp,
                onClick = onTogglePlay
            )
        }
    }
}

/**
 * 播放中频谱条（Phase 6：**真实 FFT 驱动**）。
 *
 * 旧实现是 `InfiniteTransition` 的**假摆动**——三根按固定相位起伏，与正在播放的音乐毫无关系。
 * 现改为读取 [com.melodyflow.app.musicintelligence.MusicFeature] 的实时频带能量（bass / mid / treble → 左中右三根），
 * 数据来自 ExoPlayer 解码后的真实 PCM，无需 RECORD_AUDIO，也不受 MIUI 音频 offload 旁路影响。
 *
 * 性能与踩坑规避：
 *  - [MusicFeature] 只在 Canvas 的**绘制 lambda** 内读取 → 每帧只失效绘制，**零重组**；
 *  - 帧时钟 `withFrameNanos` **只在播放时创建**——暂停后即停驱动，窗口可以正常 idle
 *    （守住 BUG-02：播放中窗口永不 idle 会让 `uiautomator dump` 报 `could not get idle state`）；
 *  - 尊重系统「减弱动效」：此时退化为静止短条，不建任何帧循环。
 */
@Composable
internal fun EqualizerBars(isPlaying: Boolean = true) {
    val ctx = LocalContext.current
    val loopOn = remember(ctx) { !LgaMotion.loopMotionOff(ctx) }
    val live = isPlaying && loopOn

    val frameMs = remember { mutableLongStateOf(0L) }
    if (live) {
        LaunchedEffect(Unit) {
            while (true) {
                withFrameNanos { frameMs.value = it / 1_000_000L }
            }
        }
    }

    val barW = 2.dp
    val gap = 2.dp
    val onA = GlassTokens.Brand2
    val onB = GlassTokens.Brand
    val off = GlassTokens.InkSub.copy(alpha = 0.45f)

    Canvas(
        Modifier
            .height(MfMotion.EQ_BAR_MAX_DP.dp)
            .width(barW * 3 + gap * 2)
    ) {
        frameMs.value   // 绘制相位读取：驱动本帧重绘，不触发重组
        val w = barW.toPx()
        val g = gap.toPx()
        val maxH = size.height
        val idleH = MfMotion.EQ_BAR_IDLE_DP.dp.toPx()
        val span = (maxH - idleH).coerceAtLeast(0f)
        val r = CornerRadius(w / 2f)

        fun h(v: Float): Float =
            if (live) idleH + span * (v * MfMotion.EQ_BAR_GAIN).coerceIn(0f, 1f) else idleH

        val f = MusicIntelligenceEngine.feature.value
        val h0 = h(f.bass)
        val h1 = h(f.mid)
        val h2 = h(f.treble)

        drawRoundRect(
            color = if (live) onA else off,
            topLeft = Offset(0f, maxH - h0),
            size = Size(w, h0), cornerRadius = r
        )
        drawRoundRect(
            color = if (live) onB else off,
            topLeft = Offset(w + g, maxH - h1),
            size = Size(w, h1), cornerRadius = r
        )
        drawRoundRect(
            color = if (live) onA else off,
            topLeft = Offset((w + g) * 2f, maxH - h2),
            size = Size(w, h2), cornerRadius = r
        )
    }
}

@Composable
internal fun BottomTabBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    KTGlassSurface(
        modifier = Modifier.size(width = GlassTokens.TabWidth, height = GlassTokens.TabHeight)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(4.dp)) {
            // ponytail: 滑动指示器——随选中 Tab 横向滑动的高亮胶囊，切 Tab 时有明显动画
            val barW = maxWidth - 8.dp
            val cellW = barW / 3
            val indX by animateDpAsState(
                targetValue = cellW * selectedTab,
                animationSpec = MfSprings.PressDp,
                label = "tabIndX"
            )
            Box(
                Modifier
                    .offset(x = indX)
                    .width(cellW)
                    .height(maxHeight - 8.dp)
                    .padding(horizontal = 6.dp)
                    .background(GlassTokens.Brand.copy(alpha = 0.17f), RoundedCornerShape(GlassTokens.Radius.Panel))
            )
            Row(
                modifier = Modifier.fillMaxSize()
            ) {
                TabItem("主页", Glyph.HOME, selectedTab == 0, Modifier.weight(1f)) { onTabSelected(0) }
                TabItem("搜索", Glyph.SEARCH, selectedTab == 1, Modifier.weight(1f)) { onTabSelected(1) }
                TabItem("资料库", Glyph.LIBRARY, selectedTab == 2, Modifier.weight(1f)) { onTabSelected(2) }
            }
        }
    }
}

@Composable
internal fun TabItem(
    label: String,
    glyph: Glyph,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 切换动画：前景色(图标/文字)为**色彩状态渐变**——色彩没有弹道语义，
    // 过冲会让颜色来回闪，故仍用短 tween；时长统一从 MfMotion 取。
    val fg by animateColorAsState(
        targetValue = if (selected) GlassTokens.Brand else GlassTokens.Ink3,
        animationSpec = tween(MfMotion.D_FAST),
        label = "tabFg"
    )
    // 选中态：轻微放大 + 未选中降透明度（MD §NAVIGATION：subtle scale / subtle opacity，calm 不跳）
    val selScale by animateFloatAsState(
        targetValue = if (selected) MfMotion.SCALE_TAB_SELECTED else 1f,
        animationSpec = tween(MfMotion.D_FAST),
        label = "tabSelScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (selected) 1f else MfMotion.ALPHA_TAB_IDLE,
        animationSpec = tween(MfMotion.D_FAST),
        label = "tabAlpha"
    )
    // 按压反馈：缩放/位移属**弹道**，统一走物理弹簧（图标档，0.94 + 回弹）
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) MfMotion.SCALE_PRESS_ICON else 1f,
        animationSpec = MfSprings.PressIcon,
        label = "tabPress"
    )
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = selScale * pressScale
                scaleY = selScale * pressScale
                translationY = if (pressed) 1.5.dp.toPx() else 0f
                this.alpha = alpha
            }
            .fillMaxSize()
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { onClick() }
            .heightIn(min = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        GlyphCanvas(
            glyph = glyph,
            tint = fg,
            modifier = Modifier.size(17.dp),
            strokeWidth = 2f
        )
        Text(text = label, fontSize = GlassTokens.Type.Micro.fontSize, fontWeight = FontWeight.W700, color = fg)
    }
}

// ==================================================================
// 基础件
// ==================================================================

/** 胶囊标签（此刻心情 / 今日推荐的情绪 tag） */
@Composable
internal fun PillChip(text: String) {
    Box(
        modifier = Modifier
            .background(GlassTokens.OnBrandVeil, RoundedCornerShape(GlassTokens.Radius.Chip))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(text = text, fontSize = GlassTokens.Type.Micro.fontSize, fontWeight = FontWeight.W600, color = GlassTokens.Ink)
    }
}

/** 主行动按钮：品牌紫渐变 */
@Composable
internal fun PrimaryButton(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(
                Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                RoundedCornerShape(GlassTokens.Radius.Field)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.OnBrand)
    }
}

/** 渐变圆角封面 */
@Composable
internal fun GradientCover(
    modifier: Modifier,
    corner: Dp,
    colors: List<Color>
) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(colors),
            RoundedCornerShape(corner)
        )
    )
}

/** 标题卡的圆形渐变头像 */
@Composable
internal fun GradientOrb(
    modifier: Modifier,
    colors: List<Color>
) {
    Box(
        modifier = modifier.background(
            Brush.radialGradient(colors),
            RoundedCornerShape(percent = 50)
        )
    )
}

/** 带底色圆角的图标底 */
@Composable
internal fun GlyphIcon(
    glyph: Glyph,
    tint: Color,
    size: Dp,
    corner: Dp,
    iconSize: Dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .background(tint.copy(alpha = 0.14f), RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center
    ) {
        GlyphCanvas(glyph = glyph, tint = tint, modifier = Modifier.size(iconSize), strokeWidth = 2f)
    }
}

/** 渐变圆形按钮（播放键） */
@Composable
internal fun GradientCircleButton(
    size: Dp,
    glyph: Glyph,
    iconSize: Dp,
    onClick: () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .size(size)
            .background(
                Brush.linearGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                RoundedCornerShape(percent = 50)
            )
            .pressClick { onClick() },
        contentAlignment = Alignment.Center
    ) {
        GlyphCanvas(
            glyph = glyph,
            tint = GlassTokens.OnBrand,
            modifier = Modifier.size(iconSize),
            strokeWidth = 0f
        )
    }
}

/** 右箭头（原型 .arw） */
@Composable
internal fun ArrowRight() {
    Canvas(modifier = Modifier.size(8.dp)) {
        val s = size.width
        drawLine(
            color = GlassTokens.Ink3,
            start = Offset(s * 0.25f, s * 0.2f),
            end = Offset(s * 0.75f, s * 0.5f),
            strokeWidth = 1.8f.dp.toPx()
        )
        drawLine(
            color = GlassTokens.Ink3,
            start = Offset(s * 0.75f, s * 0.5f),
            end = Offset(s * 0.25f, s * 0.8f),
            strokeWidth = 1.8f.dp.toPx()
        )
    }
}

// ==================================================================
// 自绘图标（无图标字体依赖，minSdk 21 全可用；不使用 emoji 字形）
// ==================================================================

internal enum class Glyph {
    MIC, SPARK, STAR, REPORT, CLOCK, CHART, WAVE, HOME, SEARCH, LIBRARY, PLAY,
    HEART, LIST, IMPORT, PHONE, DOWNLOAD, CLOUD, DISK, SOURCE, BACK, PLUS, CACHED, LOCK, PAUSE, CHECK, DELETE, CLOSE
}

/**
 * @param strokeWidth 0 表示填充式绘制（三角形等），>0 为描边线条图标
 */
@Composable
internal fun GlyphCanvas(
    glyph: Glyph,
    tint: Color,
    modifier: Modifier,
    strokeWidth: Float
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = strokeWidth.dp.toPx()
        val style = if (strokeWidth > 0f) Stroke(width = sw) else androidx.compose.ui.graphics.drawscope.Fill

        when (glyph) {
            Glyph.MIC -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.36f, h * 0.12f),
                    size = Size(w * 0.28f, h * 0.44f),
                    cornerRadius = CornerRadius(w * 0.14f),
                    style = style
                )
                drawArc(
                    color = tint,
                    startAngle = 20f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(w * 0.14f, h * 0.30f),
                    size = Size(w * 0.72f, h * 0.52f),
                    style = style
                )
                drawLine(tint, Offset(w * 0.5f, h * 0.82f), Offset(w * 0.5f, h * 0.96f), sw)
            }
            Glyph.SPARK -> {
                val p = Path().apply {
                    moveTo(w * 0.5f, 0f)
                    lineTo(w * 0.62f, h * 0.38f)
                    lineTo(w, h * 0.5f)
                    lineTo(w * 0.62f, h * 0.62f)
                    lineTo(w * 0.5f, h)
                    lineTo(w * 0.38f, h * 0.62f)
                    lineTo(0f, h * 0.5f)
                    lineTo(w * 0.38f, h * 0.38f)
                    close()
                }
                drawPath(p, tint, style = style)
            }
            Glyph.STAR -> {
                val p = Path()
                val cx = w / 2f
                val cy = h / 2f
                val r = w / 2f
                for (i in 0 until 10) {
                    val rad = Math.toRadians((-90 + i * 36).toDouble())
                    val rr = if (i % 2 == 0) r else r * 0.45f
                    val x = cx + (rr * Math.cos(rad)).toFloat()
                    val y = cy + (rr * Math.sin(rad)).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                drawPath(p, tint, style = style)
            }
            Glyph.REPORT, Glyph.CHART -> {
                val heights = if (glyph == Glyph.CHART) {
                    floatArrayOf(0.40f, 0.72f, 1.0f, 0.58f)
                } else {
                    floatArrayOf(0.55f, 1.0f, 0.72f, 0.9f)
                }
                val bw = w * 0.16f
                val gap = (w - bw * heights.size) / (heights.size - 1)
                for (i in heights.indices) {
                    val bh = h * heights[i]
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(i * (bw + gap), h - bh),
                        size = Size(bw, bh),
                        cornerRadius = CornerRadius(bw / 2f),
                        style = style
                    )
                }
            }
            Glyph.CLOCK -> {
                drawCircle(color = tint, radius = w * 0.42f, center = Offset(w / 2f, h / 2f), style = style)
                drawLine(tint, Offset(w / 2f, h / 2f), Offset(w / 2f, h * 0.26f), sw)
                drawLine(tint, Offset(w / 2f, h / 2f), Offset(w * 0.72f, h * 0.62f), sw)
            }
            Glyph.WAVE -> {
                val p = Path()
                val n = 24
                for (i in 0..n) {
                    val x = w * i / n
                    val y = h / 2f + (h * 0.34f) * Math.sin(i * Math.PI * 2 / n).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                drawPath(p, tint, style = Stroke(width = sw))
            }
            Glyph.HOME -> {
                val p = Path().apply {
                    moveTo(w * 0.12f, h * 0.5f)
                    lineTo(w * 0.5f, h * 0.14f)
                    lineTo(w * 0.88f, h * 0.5f)
                }
                drawPath(p, tint, style = Stroke(width = sw))
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.24f, h * 0.5f),
                    size = Size(w * 0.52f, h * 0.36f),
                    cornerRadius = CornerRadius(w * 0.06f),
                    style = Stroke(width = sw)
                )
            }
            Glyph.SEARCH -> {
                drawCircle(
                    color = tint, radius = w * 0.34f,
                    center = Offset(w * 0.42f, h * 0.42f), style = Stroke(width = sw)
                )
                drawLine(tint, Offset(w * 0.68f, h * 0.68f), Offset(w * 0.94f, h * 0.94f), sw)
            }
            Glyph.LIBRARY -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.18f),
                    size = Size(w * 0.34f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.06f),
                    style = Stroke(width = sw)
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.54f, h * 0.18f),
                    size = Size(w * 0.34f, h * 0.64f),
                    cornerRadius = CornerRadius(w * 0.06f),
                    style = Stroke(width = sw)
                )
            }
            Glyph.HEART -> {
                val p = Path().apply {
                    moveTo(w * 0.5f, h * 0.22f)
                    cubicTo(w * 0.12f, h * -0.04f, -0.12f, h * 0.48f, w * 0.5f, h * 0.92f)
                    cubicTo(w * 1.12f, h * 0.48f, w * 0.88f, h * -0.04f, w * 0.5f, h * 0.22f)
                    close()
                }
                drawPath(p, tint)
            }
            Glyph.LIST -> {
                for (i in 0 until 3) {
                    val y = h * (0.22f + i * 0.28f)
                    drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.12f, y), style = Stroke(width = sw))
                    drawRoundRect(
                        tint, topLeft = Offset(w * 0.30f, y - h * 0.06f),
                        size = Size(w * 0.60f, h * 0.12f),
                        cornerRadius = CornerRadius(h * 0.06f),
                        style = Stroke(width = sw)
                    )
                }
            }
            Glyph.IMPORT -> {
                val p = Path().apply {
                    moveTo(w * 0.5f, h * 0.18f)
                    lineTo(w * 0.5f, h * 0.62f)
                    moveTo(w * 0.28f, h * 0.38f)
                    lineTo(w * 0.5f, h * 0.18f)
                    lineTo(w * 0.72f, h * 0.38f)
                }
                drawPath(p, tint, style = Stroke(width = sw))
                drawRoundRect(
                    tint, topLeft = Offset(w * 0.12f, h * 0.60f),
                    size = Size(w * 0.76f, h * 0.28f),
                    cornerRadius = CornerRadius(w * 0.08f),
                    style = Stroke(width = sw)
                )
            }
            Glyph.PHONE -> {
                drawRoundRect(
                    tint, topLeft = Offset(w * 0.28f, h * 0.08f),
                    size = Size(w * 0.44f, h * 0.84f),
                    cornerRadius = CornerRadius(w * 0.08f),
                    style = Stroke(width = sw)
                )
                drawLine(tint, Offset(w * 0.40f, h * 0.18f), Offset(w * 0.60f, h * 0.18f), sw)
            }
            Glyph.DOWNLOAD -> {
                val p = Path().apply {
                    moveTo(w * 0.5f, h * 0.18f)
                    lineTo(w * 0.5f, h * 0.64f)
                    moveTo(w * 0.28f, h * 0.44f)
                    lineTo(w * 0.5f, h * 0.64f)
                    lineTo(w * 0.72f, h * 0.44f)
                }
                drawPath(p, tint, style = Stroke(width = sw))
                drawLine(tint, Offset(w * 0.16f, h * 0.80f), Offset(w * 0.84f, h * 0.80f), sw)
            }
            Glyph.CLOUD -> {
                val p = Path().apply {
                    moveTo(w * 0.74f, h * 0.62f)
                    cubicTo(w * 0.88f, h * 0.60f, w * 0.92f, h * 0.42f, w * 0.78f, h * 0.34f)
                    cubicTo(w * 0.74f, h * 0.18f, w * 0.46f, h * 0.14f, w * 0.36f, h * 0.28f)
                    cubicTo(w * 0.16f, h * 0.24f, w * 0.08f, h * 0.50f, w * 0.22f, h * 0.62f)
                    cubicTo(w * 0.20f, h * 0.78f, w * 0.42f, h * 0.84f, w * 0.74f, h * 0.80f)
                    close()
                }
                drawPath(p, tint, style = Stroke(width = sw))
            }
            Glyph.DISK -> {
                drawRoundRect(
                    tint, topLeft = Offset(w * 0.14f, h * 0.22f),
                    size = Size(w * 0.72f, h * 0.56f),
                    cornerRadius = CornerRadius(w * 0.08f),
                    style = Stroke(width = sw)
                )
                drawLine(tint, Offset(w * 0.14f, h * 0.42f), Offset(w * 0.86f, h * 0.42f), sw)
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.50f, h * 0.50f), style = Stroke(width = sw))
            }
            Glyph.SOURCE -> {
                drawCircle(tint, radius = w * 0.30f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = sw))
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.5f, h * 0.5f))
                drawLine(tint, Offset(w * 0.5f, h * 0.20f), Offset(w * 0.5f, 0f), sw)
                drawLine(tint, Offset(w * 0.5f, h * 0.80f), Offset(w * 0.5f, h), sw)
                drawLine(tint, Offset(w * 0.22f, h * 0.5f), Offset(0f, h * 0.5f), sw)
                drawLine(tint, Offset(w * 0.78f, h * 0.5f), Offset(w, h * 0.5f), sw)
            }
            Glyph.BACK -> {
                drawLine(tint, Offset(w * 0.72f, h * 0.22f), Offset(w * 0.28f, h * 0.50f), sw)
                drawLine(tint, Offset(w * 0.28f, h * 0.50f), Offset(w * 0.72f, h * 0.78f), sw)
            }
            Glyph.PLUS -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.18f), Offset(w * 0.5f, h * 0.82f), sw)
                drawLine(tint, Offset(w * 0.18f, h * 0.5f), Offset(w * 0.82f, h * 0.5f), sw)
            }
            Glyph.CACHED -> {
                val p = Path().apply {
                    moveTo(w * 0.78f, h * 0.30f)
                    cubicTo(w * 0.92f, h * 0.42f, w * 0.92f, h * 0.62f, w * 0.76f, h * 0.74f)
                    moveTo(w * 0.70f, h * 0.68f)
                    lineTo(w * 0.80f, h * 0.74f)
                    lineTo(w * 0.72f, h * 0.84f)
                }
                drawPath(p, tint, style = Stroke(width = sw))
                val q = Path().apply {
                    moveTo(w * 0.22f, h * 0.74f)
                    cubicTo(w * 0.08f, h * 0.62f, w * 0.08f, h * 0.42f, w * 0.24f, h * 0.30f)
                    moveTo(w * 0.30f, h * 0.36f)
                    lineTo(w * 0.20f, h * 0.30f)
                    lineTo(w * 0.28f, h * 0.20f)
                }
                drawPath(q, tint, style = Stroke(width = sw))
            }
            Glyph.PLAY -> {
                val p = Path().apply {
                    moveTo(w * 0.36f, h * 0.2f)
                    lineTo(w * 0.36f, h * 0.8f)
                    lineTo(w * 0.82f, h * 0.5f)
                    close()
                }
                drawPath(p, tint)
            }
            Glyph.PAUSE -> {
                // 两条竖杠（暂停）
                drawRoundRect(
                    color = tint, topLeft = Offset(w * 0.28f, h * 0.2f),
                    size = Size(w * 0.2f, h * 0.6f), cornerRadius = CornerRadius(w * 0.06f)
                )
                drawRoundRect(
                    color = tint, topLeft = Offset(w * 0.6f, h * 0.2f),
                    size = Size(w * 0.2f, h * 0.6f), cornerRadius = CornerRadius(w * 0.06f)
                )
            }
            Glyph.CHECK -> {
                // 勾（多选选中态）
                drawLine(tint, Offset(w * 0.16f, h * 0.52f), Offset(w * 0.40f, h * 0.76f), sw)
                drawLine(tint, Offset(w * 0.40f, h * 0.76f), Offset(w * 0.86f, h * 0.24f), sw)
            }
            Glyph.CLOSE -> {
                val cap = androidx.compose.ui.graphics.StrokeCap.Round
                drawLine(tint, Offset(w * 0.32f, h * 0.32f), Offset(w * 0.68f, h * 0.68f), sw, cap = cap)
                drawLine(tint, Offset(w * 0.68f, h * 0.32f), Offset(w * 0.32f, h * 0.68f), sw, cap = cap)
            }
            Glyph.DELETE -> {
                // 垃圾桶（删除旧备份）：盖 + 桶身 + 划痕，描边风格与其他线标一致
                // 桶盖
                drawLine(tint, Offset(w * 0.16f, h * 0.26f), Offset(w * 0.84f, h * 0.26f), sw)
                // 桶身（两斜边 + 底）
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.28f, h * 0.30f),
                    size = Size(w * 0.44f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.06f),
                    style = style
                )
                // 提手
                drawArc(
                    color = tint, startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = Offset(w * 0.34f, h * 0.18f), size = Size(w * 0.32f, h * 0.16f), style = style
                )
                // 桶身划痕（突出"删除"）
                drawLine(tint, Offset(w * 0.42f, h * 0.44f), Offset(w * 0.42f, h * 0.68f), sw)
                drawLine(tint, Offset(w * 0.58f, h * 0.44f), Offset(w * 0.58f, h * 0.68f), sw)
            }
            Glyph.LOCK -> {
                // 锁体 + 锁梁（未登录占位图标）
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.22f, h * 0.42f),
                    size = Size(w * 0.56f, h * 0.4f),
                    cornerRadius = CornerRadius(w * 0.08f),
                    style = style
                )
                drawArc(
                    color = tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.3f, h * 0.2f),
                    size = Size(w * 0.4f, h * 0.42f),
                    style = style
                )
            }
        }
    }
}

/**
 * ponytail: 玻璃版统一播放入口——设服务队列 + setPendingPlaylist + 跳转 PlayerActivity（动态背景播放页）。
 * 与原生 SongListActivity.playSong / HomeFragmentV3.playSongsFrom 同范式；进播放页后底部小播放器自然出现。
 */
internal fun playSongsAndOpenPlayer(context: android.content.Context, songs: List<com.melodyflow.app.model.Song>, index: Int) {
    android.util.Log.d("T1QA", "playSongsAndOpenPlayer called songs=${songs.size} index=$index")
    if (songs.isEmpty()) return
    val i = index.coerceIn(0, songs.lastIndex)
    val app = context.applicationContext as MelodyFlowApp
    app.repository.setPendingPlaylist(songs)
    val player = android.content.Intent(context, com.melodyflow.app.ui.PlayerActivity::class.java).apply {
        putExtra("song", songs[i])
        putExtra("clickIndex", i)
        addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // 若点击的那一行已把封面起点写进 SharedCoverBridge（reportCoverMorphStart），
        // 声明"本页自带上场动画" —— 否则平台会对进入窗口叠加默认交叉淡入，把封面 morph 冲淡。
        // 同 openPlayer 的 EXTRA_SHARED_ENTER 语义。
        if (com.melodyflow.app.anim.SharedCoverBridge.peek().first != null) {
            putExtra(MfPageTransitions.EXTRA_SHARED_ENTER, true)
        }
    }
    runCatching { context.startActivity(player) }
}

/**
 * ponytail: V23 私人电台专用播放入口——与 [playSongsAndOpenPlayer] 同路径，
 * 额外带 `radioSource="netease"` extra：PlayerActivity 收到后以电台模式启动队列
 * （服务端单次只回 1 首，靠 MusicService.maybeFetchMoreRadio 批量自动追加续播）。
 */
internal fun playPrivateFmViaPlayer(context: android.content.Context, songs: List<com.melodyflow.app.model.Song>) {
    if (songs.isEmpty()) return
    val app = context.applicationContext as MelodyFlowApp
    app.repository.setPendingPlaylist(songs)
    val player = android.content.Intent(context, com.melodyflow.app.ui.PlayerActivity::class.java).apply {
        putExtra("song", songs[0])
        putExtra("clickIndex", 0)
        putExtra("radioSource", "netease")
        addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (com.melodyflow.app.anim.SharedCoverBridge.peek().first != null) {
            putExtra(MfPageTransitions.EXTRA_SHARED_ENTER, true)
        }
    }
    runCatching { context.startActivity(player) }
}
