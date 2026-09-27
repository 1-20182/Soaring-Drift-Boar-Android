package com.melodyflow.app.glass

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.db.PlaylistEntity

/**
 * v19 我的歌单页（Compose 落地·批次 3）
 *
 * 真实数据：customPlaylistRepository.getPlaylistsOnce()，空态退化为无色块占位提示。
 */
@Composable
fun GlassPlaylistsScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenSongList: ((com.melodyflow.app.model.Chart) -> Unit)? = null,
    /** 点本地歌单 → 打开 Compose 版歌单详情（由宿主路由承载）。为空时回退老的 View 详情页。 */
    onOpenPlaylistRoute: ((com.melodyflow.app.db.PlaylistEntity) -> Unit)? = null
) {
    var playlists by remember { mutableStateOf<List<PlaylistEntity>>(emptyList()) }
    val ctx = LocalContext.current
    // V25：登录账号的云端歌单（网易云 getUserPlaylists），与本地自定义歌单并列展示
    // BUGFIX-1(2026-09-13)：补上 QQ 音乐歌单——QqAuthManager 已登录时拉取 getQqUserPlaylists，
    // 与网易云歌单合并展示，行尾标注来源平台；此前只查网易云，QQ 歌单永远不显示。
    var cloudPlaylists by remember { mutableStateOf<List<com.melodyflow.app.model.Chart>>(emptyList()) }
    // BUG-06：搜索框——点顶栏搜索键展开，按歌单名实时过滤
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        playlists = runCatching {
            (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository.getPlaylistsOnce()
        }.getOrDefault(emptyList())
    }
    LaunchedEffect(Unit) {
        val app = ctx.applicationContext as MelodyFlowApp
        val merged = mutableListOf<com.melodyflow.app.model.Chart>()
        // 网易云歌单
        val uid = com.melodyflow.app.data.NeteaseAuthManager.getUid()
        if (com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn() && uid > 0L) {
            val r = runCatching { app.repository.getUserPlaylists(uid) }.getOrNull()
            if (r is com.melodyflow.app.data.ApiResult.Success) merged += r.data
        }
        // QQ 音乐歌单
        if (com.melodyflow.app.data.QqAuthManager.isLoggedIn()) {
            val r = runCatching { app.repository.getQqUserPlaylists() }.getOrNull()
            if (r is com.melodyflow.app.data.ApiResult.Success) merged += r.data
        }
        cloudPlaylists = merged
    }
    val filtered = remember(playlists, query) {
        if (query.isBlank()) playlists
        else playlists.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }
    // 2026-09-13 用户反馈：本地歌单行占位色块 → 第一首歌曲真实封面（PlaylistCoverCache 持久缓存）
    var coverMap by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    LaunchedEffect(playlists) {
        com.melodyflow.app.util.PlaylistCoverCache.ensureLoaded(ctx)
        val initial = playlists.mapNotNull { pl ->
            com.melodyflow.app.util.PlaylistCoverCache.get("pl_${pl.id}")?.let { pl.id to it }
        }.toMap()
        coverMap = initial
        val repo = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
        val updated = initial.toMutableMap()
        playlists.forEach { pl ->
            val url = com.melodyflow.app.util.PlaylistCoverCache.refresh(ctx, "pl_${pl.id}") {
                repo.resolveCover(pl.id)
            }
            if (url != null && updated[pl.id] != url) updated[pl.id] = url
        }
        coverMap = updated
    }
    PageScaffold(
        title = "我的歌单",
        onBack = onBack,
        onSearch = { searchOpen = true },
        topBarExtra = {
            AnimatedVisibility(searchOpen) {
                GlassCard(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlyphCanvas(
                            glyph = Glyph.SEARCH,
                            tint = GlassTokens.Brand,
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2f
                        )
                        Spacer(Modifier.width(8.dp))
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(
                                fontSize = GlassTokens.Type.Title3.fontSize,
                                color = GlassTokens.Ink,
                                fontFamily = GlassGlobalFont.currentFamily() // V26 全局字体
                            ),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                Box(Modifier.fillMaxWidth()) {
                                    if (query.isEmpty()) {
                                        Text("搜索歌单", style = GlassTokens.Type.RowTitle, color = GlassTokens.InkSub)
                                    }
                                    inner()
                                }
                            }
                        )
                        if (query.isNotEmpty()) {
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .pressClick {
                                        query = ""
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("×", style = GlassTokens.Type.CardTitle, color = GlassTokens.InkSub)
                            }
                        }
                    }
                }
            }
        }
    ) {
        Text(
            text = "共 ${filtered.size} 个歌单，按最近更新排序，点击进入歌单",
            style = GlassTokens.Type.Caption,
            color = GlassTokens.InkSub,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        if (filtered.isEmpty() && cloudPlaylists.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 40.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (query.isBlank()) "暂无歌单 · 到资料库「＋新建」创建，或登录后同步账号歌单" else "未找到「${query.trim()}」",
                    style = GlassTokens.Type.Body, color = GlassTokens.Ink3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
        }
        // V25：登录账号的云端歌单（点歌单 → 打开歌曲列表）
        if (cloudPlaylists.isNotEmpty()) {
            Section(title = "账号歌单", more = "${cloudPlaylists.size} 个") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        cloudPlaylists.take(30).forEachIndexed { index, chart ->
                            val platform = if (chart.server.contains("tencent") || chart.server.contains("qq")) "QQ 音乐" else "网易云"
                            ListRow(
                                chart.name,
                                "$platform · 点按播放",
                                showDivider = index != cloudPlaylists.take(30).lastIndex,
                                onClick = { onOpenSongList?.invoke(chart) }
                            )
                        }
                    }
                }
            }
        }
        // 本地歌单分两区展示（用户 2026-09-25：自建歌单不要和平台导入的混在一起）
        val manual = filtered.filter { it.source != com.melodyflow.app.db.PlaylistEntity.SOURCE_IMPORT }
        val imported = filtered.filter { it.source == com.melodyflow.app.db.PlaylistEntity.SOURCE_IMPORT }
        if (manual.isNotEmpty()) {
            Section(title = "我创建的", more = "${manual.size} 个") {
                PlaylistGroup(
                    playlists = manual,
                    coverMap = coverMap,
                    onOpenPlaylist = { pl ->
                        val route = onOpenPlaylistRoute
                        if (route != null) route(pl) else openCustomPlaylistDetail(ctx, pl.id, pl.name)
                    }
                )
            }
        }
        if (imported.isNotEmpty()) {
            Section(title = "平台导入的", more = "${imported.size} 个") {
                PlaylistGroup(
                    playlists = imported,
                    coverMap = coverMap,
                    onOpenPlaylist = { pl ->
                        val route = onOpenPlaylistRoute
                        if (route != null) route(pl) else openCustomPlaylistDetail(ctx, pl.id, pl.name)
                    }
                )
            }
        }
    }
}

@Composable
private fun PlaylistGroup(
    playlists: List<PlaylistEntity>,
    coverMap: Map<Long, String> = emptyMap(),
    onOpenPlaylist: (PlaylistEntity) -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            playlists.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 此前这里没有点击 handler（上层传的 onOpenPlaylist 是空实现）→ 点歌单完全没反应。
                        .pressClick { onOpenPlaylist(item) }
                        .padding(
                            horizontal = GlassTokens.Layout.RowHPad,
                            vertical = GlassTokens.Layout.RowVPad
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val cover = coverMap[item.id]
                    if (cover.isNullOrBlank()) {
                        GradientCover(
                            modifier = Modifier.size(44.dp),
                            corner = GlassTokens.Radius.Small,
                            colors = coverColors(item.id.hashCode())
                        )
                    } else {
                        // 2026-09-13：第一首歌曲真实封面（缓存），无封面回落色块
                        NetCover(
                            url = cover,
                            colors = coverColors(item.id.hashCode()),
                            modifier = Modifier.size(44.dp),
                            cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            style = GlassTokens.Type.RowTitle,
                            color = GlassTokens.Ink,
                            maxLines = 1
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${item.songCount} 首",
                            style = GlassTokens.Type.Micro,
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