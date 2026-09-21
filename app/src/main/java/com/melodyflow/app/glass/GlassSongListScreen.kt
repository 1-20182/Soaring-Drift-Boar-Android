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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.anim.MfLoading
import com.melodyflow.app.anim.MfLoadingVariant
import android.graphics.Rect
import com.melodyflow.app.anim.SharedCoverBridge

/**
 * v19 歌曲列表页（榜单/歌单通用）（Compose 落地·批次 2）
 *
 * 唯一真源：D:\UI\prototype-v19-all-pages.html 的 `#pg-songlist`。
 * 真实数据：接收选中的 Chart，拉取榜单/歌单内歌曲并渲染；未选中或拉取失败回退空态。
 *
 * PERF-03/04/05（2026-09-16 重写）：大歌单（千首级）渲染彻底虚拟化——
 * ① 渐进加载：仓库层分批回调（网易云 ~100 首/批、QQ 每页 100 首），首批秒开，后台继续补齐；
 * ② 真正的列表虚拟化：外层 LazyColumn 只组合「头部卡 + 一个固定高度歌单卡 + 尾部注释」，
 *    歌单卡内部再嵌一层 LazyColumn 并固定高度，使 2000 首只组合可视区 + 少量缓冲行的 SongRow，
 *    此前 verticalScroll+Column 会把 windowing 后的最多 500 行一次性组合进 Composition，
 *    且 500 个 NetCover 同时发起图片请求 → 解码/GC 风暴 → 掉帧发热被杀重启；
 * ③ 封面仅在可视行组合时才发起加载（LazyColumn 回收机制天然保证），滚动到底自动续载。
 */
@Composable
fun GlassSongListScreen(
    chart: Chart? = null,
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val songs = remember { androidx.compose.runtime.mutableStateListOf<Song>() }
    var loading by remember { mutableStateOf(true) }
    val ctx = LocalContext.current
    val listState = rememberLazyListState()
    // ponytail: 内层歌单卡固定高度（每行约 60dp），让外层只需组合一个固定高度 item，
    // 内层 LazyColumn 自行虚拟化——这是「千首不卡」的关键。
    val rowHeightDp = 60
    val svc = rememberMusicService()

    fun playFrom(index: Int) {
        if (songs.isEmpty()) return
        val service = svc
        if (service != null) {
            service.setPlaylist(songs, index.coerceIn(0, songs.lastIndex))
            service.isRadioMode = false
        }
        val app = ctx.applicationContext as MelodyFlowApp
        app.repository.setPendingPlaylist(songs)
        val player = android.content.Intent(ctx, com.melodyflow.app.ui.PlayerActivity::class.java).apply {
            putExtra("song", songs[index.coerceIn(0, songs.lastIndex)])
            putExtra("clickIndex", index.coerceIn(0, songs.lastIndex))
            addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { ctx.startActivity(player) }
    }

    LaunchedEffect(chart?.id) {
        val c = chart
        if (c == null) { loading = false; return@LaunchedEffect }
        val repo = (ctx.applicationContext as MelodyFlowApp).repository
        songs.clear()
        loading = true
        runCatching {
            if (c.isPlaylist) {
                repo.getPlaylistTracksWithAuthProgressive(c.server, c.id) { batch ->
                    songs.addAll(batch)
                }
            } else {
                songs.addAll(repo.getChart(c.server, c.id))
            }
        }
        loading = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .padding(top = 104.dp, bottom = 120.dp)
        ) {
            item(key = "header") {
                HeaderCard(chart = chart, songCount = songs.size, onPlayAll = { playFrom(0) })
                Spacer(Modifier.height(4.dp))
            }

            if (songs.isEmpty()) {
                item(key = "empty") {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 26.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (loading) {
                                MfLoading(
                                    variant = MfLoadingVariant.VINYL,
                                    size = 34.dp,
                                    modifier = Modifier.padding(vertical = 6.dp)
                                )
                            } else {
                                Text(
                                    "暂无歌曲",
                                    fontSize = 12.sp,
                                    color = GlassTokens.Ink3
                                )
                            }
                        }
                    }
                }
            } else {
                item(key = "songlist") {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        // 固定高度歌单卡：内层 LazyColumn 自行虚拟化，外层只组合一个 item
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((songs.size * rowHeightDp).dp)
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            items(
                                count = songs.size,
                                key = { songs[it].id + "@" + it }
                            )                             { index ->
                                val s = songs[index]
                                // Phase 3：缓存本行封面在屏幕坐标系中的矩形，点击时交给 SharedCoverBridge 做飞入补间
                                var coverRect by remember { mutableStateOf<Rect?>(null) }
                                SongRow(
                                    title = s.name,
                                    artist = s.artist,
                                    duration = fmtDuration(s.duration),
                                    index = index + 1,
                                    isLast = index == songs.lastIndex,
                                    onClick = {
                                        SharedCoverBridge.set(s.getCoverUrl(), coverRect)
                                        playFrom(index)
                                    },
                                    cover = {
                                        NetCover(
                                            url = s.getCoverUrl(),
                                            colors = listOf(Color(0xFFB9A3FF), Color(0xFFFFC2DC)),
                                            modifier = Modifier
                                                .size(36.dp)
                                                .onGloballyPositioned { c ->
                                                    val tl = c.localToWindow(Offset.Zero)
                                                    val br = c.localToWindow(
                                                        Offset(c.size.width.toFloat(), c.size.height.toFloat())
                                                    )
                                                    coverRect = Rect(
                                                        tl.x.toInt(), tl.y.toInt(), br.x.toInt(), br.y.toInt()
                                                    )
                                                },
                                            cornerShape = RoundedCornerShape(12.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            item(key = "footer") {
                if (loading && songs.isNotEmpty()) {
                    Text(
                        text = "正在加载更多…",
                        fontSize = 10.5.sp,
                        color = GlassTokens.Ink3,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                } else if (songs.isNotEmpty()) {
                    Text(
                        text = "共 ${songs.size} 首 · 已全部加载",
                        fontSize = 10.5.sp,
                        color = GlassTokens.Ink3,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 8.dp)
                .padding(horizontal = 16.dp)
        ) {
            TopBar(title = chart?.name ?: "歌曲列表", onBack = onBack)
        }
    }
}

@Composable
private fun TopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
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
            fontSize = 15.sp,
            fontWeight = FontWeight.W800,
            color = GlassTokens.Ink,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(Color.White.copy(alpha = 0.32f), RoundedCornerShape(50)),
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

@Composable
private fun HeaderCard(chart: Chart?, songCount: Int, onPlayAll: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (chart != null) {
                ChartCover(
                    chart = chart,
                    colors = listOf(Color(0xFFFFB27A), Color(0xFFFF8FB1), Color(0xFF9B8CFF)),
                    modifier = Modifier.size(96.dp),
                    corner = 22.dp
                )
            } else {
                GradientCover(
                    modifier = Modifier.size(96.dp),
                    corner = 22.dp,
                    colors = listOf(Color(0xFFFFB27A), Color(0xFFFF8FB1), Color(0xFF9B8CFF))
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = chart?.name ?: "歌曲列表",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (songCount > 0) "共 $songCount 首" else "加载中…",
                    fontSize = 11.sp,
                    color = GlassTokens.InkSub
                )
                Spacer(Modifier.height(11.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayAllPill(onClick = onPlayAll)
                    PlusGhostPill()
                }
            }
        }
    }
}

/** 毫秒 → m:ss */
private fun fmtDuration(ms: Long): String {
    if (ms <= 0) return "--:--"
    val s = (ms / 1000).toInt()
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun PlayAllPill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .background(
                Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                RoundedCornerShape(14.dp)
            )
            .pressClick(onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        GlyphCanvas(
            glyph = Glyph.PLAY,
            tint = Color.White,
            modifier = Modifier.size(11.dp),
            strokeWidth = 0f
        )
        Text(text = "播放全部", fontSize = 11.5.sp, fontWeight = FontWeight.W800, color = Color.White)
    }
}

@Composable
private fun PlusGhostPill() {
    Box(
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        GlyphCanvas(
            glyph = Glyph.PLUS,
            tint = GlassTokens.Brand,
            modifier = Modifier.size(15.dp),
            strokeWidth = 2f
        )
    }
}
