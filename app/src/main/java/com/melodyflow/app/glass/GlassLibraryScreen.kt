package com.melodyflow.app.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.LibraryStatsCache
import com.melodyflow.app.db.PlaylistEntity

/**
 * v19 资料库页（Compose 落地·批次 2）
 *
 * 唯一真源：D:\UI\prototype-v19-all-pages.html 的 `#pg-library`。
 */
@Composable
fun GlassLibraryScreen(
    selectedTab: Int = 2,
    onTabSelected: (Int) -> Unit = {},
    onOpenSongList: () -> Unit = {},
    onOpenSub: (String) -> Unit = {},
    onOpenDrawer: () -> Unit = {}
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 真实计数：收藏 / 历史。走进程级缓存 LibraryStatsCache，而**不是** `mutableStateOf(0)`：
        //  ① 同会话内切 Tab 重建页面时能同步读到上次的值 → 不再重演「0 首 → 55 首」的闪现；
        //  ② 冷启动已由 MelodyFlowApp 预热，通常进页即有值；
        //  ③ UNKNOWN 与 0 严格分开：还不知道就不显示数字（0 是合法计数，当占位会误导）。
        var favCount by remember { mutableStateOf(LibraryStatsCache.favoriteOrNull) }
        var histCount by remember { mutableStateOf(LibraryStatsCache.historyOrNull) }
        val ctx = LocalContext.current
        LaunchedEffect(Unit) {
            // 查询在 LibraryStatsCache 内部 withContext(IO)，不占主线程、不阻塞首帧
            LibraryStatsCache.refresh(ctx.applicationContext)
            favCount = LibraryStatsCache.favoriteOrNull
            histCount = LibraryStatsCache.historyOrNull
        }
        // 横屏批次：横屏双列排布（左列登录卡+我的音乐，右列自建歌库），消除大屏横向留白
        val landscape = isLandscape()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberPageScrollState())
                .padding(horizontal = GlassTokens.Layout.PageHPad)
                // Tab 根页起始 = 基础 60dp + 汉堡键让位。原先只留 8+52=60dp 且汉堡键用硬编码
                // top=50，两者叠加会让汉堡键压进首卡约 12dp。横屏汉堡键隐藏 → 不加让位。
                .padding(
                    top = GlassTokens.Layout.PageTopTab +
                        (if (landscape) 0.dp else GlassTokens.Layout.HamburgerClearance),
                    bottom = GlassTokens.Layout.PageBottom
                )
        ) {
            if (landscape) {
                LandscapeTwoPane(
                    left = {
                        LoginCard(onOpenSub = onOpenSub)
                        Section(title = "我的音乐") {
                            LibraryGrid(favCount = favCount, histCount = histCount, onOpenSongList = onOpenSongList, onOpenSub = onOpenSub)
                        }
                    },
                    right = {
                        Section(title = "自建歌库", more = "管理", onMore = { onOpenSub("playlists") }) {
                            CustomPlaylists(onOpenSongList = onOpenSongList, onOpenSub = onOpenSub)
                        }
                    }
                )
            } else {
                LoginCard(onOpenSub = onOpenSub)
                Section(title = "我的音乐") {
                    LibraryGrid(favCount = favCount, histCount = histCount, onOpenSongList = onOpenSongList, onOpenSub = onOpenSub)
                }
                Section(title = "自建歌库", more = "管理", onMore = { onOpenSub("playlists") }) {
                    CustomPlaylists(onOpenSongList = onOpenSongList, onOpenSub = onOpenSub)
                }
            }
        }

        // 左上角圆形玻璃汉堡键：滑出左侧抽屉（横屏由右缘把手接管，不再显示）
        if (!isLandscape()) Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                // 与主页同一套定位：顶到可见状态栏下方。原先硬编码 top=50，状态栏高度一变就错位。
                .statusBarsPadding()
                .padding(
                    start = GlassTokens.Layout.HamburgerStart,
                    top = GlassTokens.Layout.HamburgerTop
                )
        ) {
            HamburgerButton(onClick = onOpenDrawer)
        }

        }
}

@Composable
private fun LoginCard(onOpenSub: (String) -> Unit) {
    val ctx = LocalContext.current
    // V26：真实登录态（原为硬编码「登录以同步收藏」假卡，且整卡不可点）。
    // ON_RESUME 时重读——从登录页返回后卡片即时反映登录结果。
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var loginTick by remember { mutableStateOf(0) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) loginTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    data class LoginInfo(val logged: Boolean, val name: String, val platform: String)
    val info = remember(loginTick) {
        val i = com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn()
        val q = com.melodyflow.app.data.QqAuthManager.isLoggedIn()
        when {
            i -> LoginInfo(true, com.melodyflow.app.data.NeteaseAuthManager.getNickname(), "网易云")
            q -> LoginInfo(true, com.melodyflow.app.data.QqAuthManager.getNickname(), "QQ 音乐")
            else -> LoginInfo(false, "", "")
        }
    }
    val title = if (info.logged) info.name.ifBlank { "已登录" } else "登录以同步收藏"
    val sub = if (info.logged) "已登录 · ${info.platform}账号 · 歌单收藏已同步" else "登录后歌单、收藏跨设备同步"
    val actionLabel = if (info.logged) "管理" else "登录"
    // V27-3：未登录时点卡弹平台选择（QQ 音乐登录入口曾在玻璃 UI 重写时丢失）
    var showPicker by remember { mutableStateOf(false) }
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .pressClick {
                if (info.logged) {
                    // 已登录 → 设置页管理账号/退出
                    onOpenSub("settings")
                } else {
                    showPicker = true
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(
                        Brush.linearGradient(listOf(GlassTokens.AvatarFrom, GlassTokens.AvatarTo)),
                        RoundedCornerShape(percent = 50)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (info.logged) {
                    Text(
                        text = info.name.take(1).ifBlank { "悠" },
                        fontSize = GlassTokens.Type.Title1.fontSize,
                        fontWeight = FontWeight.W800,
                        color = GlassTokens.OnBrand
                    )
                } else {
                    // ponytail: 用现成 CLOUD 云图标表达"跨设备同步"，替代原"悠"文字头像
                    GlyphCanvas(
                        glyph = Glyph.CLOUD,
                        tint = GlassTokens.OnBrand,
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2f
                    )
                }
            }
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = GlassTokens.Type.Title2.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink
                )
                Text(
                    text = sub,
                    fontSize = GlassTokens.Type.Caption.fontSize,
                    color = GlassTokens.InkSub
                )
            }
            Box(
                modifier = Modifier
                    .background(GlassTokens.OnBrandVeil, RoundedCornerShape(GlassTokens.Radius.Chip))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(text = actionLabel, fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Brand)
            }
        }
    }
    // V27-3：登录平台选择弹窗（0=网易云 1=QQ 音乐）
    if (showPicker) {
        LoginPlatformPicker(
            onPick = { platform ->
                showPicker = false
                val target = if (platform == 0) com.melodyflow.app.ui.NeteaseLoginActivity::class.java
                else com.melodyflow.app.ui.QqLoginActivity::class.java
                runCatching {
                    ctx.startActivity(android.content.Intent(ctx, target))
                }.onFailure {
                    android.widget.Toast.makeText(ctx, "登录页打开失败: ${it.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showPicker = false }
        )
    }
}

@Composable
private fun LibraryGrid(
    favCount: Int?,
    histCount: Int?,
    onOpenSongList: () -> Unit,
    onOpenSub: (String) -> Unit
) {
    // 计数未知（null）时**不显示数字**，只留描述文案 —— 比先摆一个「0 首」再跳成 55 更诚实。
    // 数字一旦拿到就不会再变回未知（缓存不会被打回 UNKNOWN），故不存在"数字闪一下又消失"。
    val rows = listOf(
        Triple("收藏", favCount?.let { "$it 首 · 我喜欢的音乐" } ?: "我喜欢的音乐", Glyph.HEART),
        Triple("歌单", "含导入与平台歌单", Glyph.LIST),
        Triple("历史", histCount?.let { "$it 次 · 最近播放记录" } ?: "最近播放记录", Glyph.CLOCK),
        Triple("导入", "从其他平台导入歌单", Glyph.IMPORT),
        Triple("已缓存", "可离线播放", Glyph.CACHED),
        Triple("本地音乐", "扫描手机中的音频文件", Glyph.PHONE),
        Triple("下载管理", "下载任务管理", Glyph.DOWNLOAD),
        Triple("网盘", "本地备份 · 悠音流", Glyph.CLOUD),
        Triple("存储", "磁盘占用统计", Glyph.DISK),
        Triple("音源", "平台音源配置", Glyph.SOURCE)
    )
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            rows.forEachIndexed { index, (title, desc, glyph) ->
                val action: () -> Unit = when (title) {
                    "收藏" -> ({ onOpenSub("favorites") })
                    "歌单" -> ({ onOpenSub("playlists") })
                    "历史" -> ({ onOpenSub("history") })
                    "导入" -> ({ onOpenSub("import") })
                    "已缓存" -> ({ onOpenSub("cached") })
                    "本地音乐" -> ({ onOpenSub("localsongs") })
                    "下载管理" -> ({ onOpenSub("downloads") })
                    "网盘" -> ({ onOpenSub("clouddrive") })
                    "存储" -> ({ onOpenSub("storage") })
                    "音源" -> ({ onOpenSub("sources") })
                    else -> onOpenSongList
                }
                LibraryRow(
                    title = title,
                    desc = desc,
                    glyph = glyph,
                    isLast = index == rows.lastIndex,
                    onClick = action
                )
            }
        }
    }
}

@Composable
private fun LibraryRow(
    title: String,
    desc: String,
    glyph: Glyph,
    isLast: Boolean,
    onClick: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClick() }
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlyphIcon(
                glyph = glyph,
                tint = GlassTokens.Brand,
                size = 34.dp,
                corner = 10.dp,
                iconSize = 18.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink
                )
                Text(
                    text = desc,
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub
                )
            }
            ArrowRight()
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

@Composable
private fun CustomPlaylists(
    onOpenSongList: () -> Unit,
    onOpenSub: (String) -> Unit
) {
    // ponytail: 自建歌库 = 真实自定义歌单（playlists 表），空库退化为提示，不造假歌单
    var playlists by remember { mutableStateOf<List<PlaylistEntity>>(emptyList()) }
    // 2026-09-13 用户反馈：占位色块 → 第一首歌曲真实封面（PlaylistCoverCache 持久缓存，即时显示后台刷新）
    var coverMap by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        playlists = runCatching {
            (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository.getPlaylistsOnce()
        }.getOrDefault(emptyList())
    }
    LaunchedEffect(playlists) {
        com.melodyflow.app.util.PlaylistCoverCache.ensureLoaded(ctx)
        coverMap = playlists.mapNotNull { pl ->
            com.melodyflow.app.util.PlaylistCoverCache.get("pl_${pl.id}")?.let { pl.id to it }
        }.toMap()
        val repo = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
        val updated = coverMap.toMutableMap()
        playlists.forEach { pl ->
            val url = com.melodyflow.app.util.PlaylistCoverCache.refresh(ctx, "pl_${pl.id}") {
                repo.resolveCover(pl.id)
            }
            if (url != null && updated[pl.id] != url) updated[pl.id] = url
        }
        coverMap = updated
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        if (playlists.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                Text("暂无歌单 · 点击管理创建", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
            }
        } else {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                playlists.take(3).forEachIndexed { index, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressClick { onOpenSub("playlists") }
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val plCover = coverMap[item.id]
                        if (plCover.isNullOrBlank()) {
                            GradientCover(
                                modifier = Modifier.size(40.dp),
                                corner = 12.dp,
                                colors = coverColors(item.id.hashCode())
                            )
                        } else {
                            // 2026-09-13：第一首歌曲真实封面（缓存），无封面回落色块
                            NetCover(
                                url = plCover,
                                colors = coverColors(item.id.hashCode()),
                                modifier = Modifier.size(40.dp),
                                cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                fontSize = GlassTokens.Type.Title3.fontSize,
                                fontWeight = FontWeight.W700,
                                color = GlassTokens.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${item.songCount} 首",
                                fontSize = GlassTokens.Type.Micro.fontSize,
                                color = GlassTokens.InkSub
                            )
                        }
                        ArrowRight()
                    }
                    if (index != playlists.lastIndex) {
                        Spacer(
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(GlassTokens.Divider)
                        )
                    }
                }
            }
        }
    }
}
