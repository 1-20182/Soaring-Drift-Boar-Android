package com.melodyflow.app.glass

import androidx.compose.foundation.background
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.model.Song
import kotlinx.coroutines.launch

/**
 * v19 电台详情页（Compose 落地·批次 3）
 *
 * 唯一真源：D:\UI\prototype-v19-all-pages.html 的 `#pg-radio`。
 * 真实数据：私人电台推荐（getPersonalFmWeapi）——首曲为"正在播放"，其余为"稍后播放"。
 *
 * 2026-09-13 用户反馈：漫游电台的「进详情页再播放」体验好，私人电台也应先进详情页——
 * 新增 [mode]："roam"=QQ 漫游电台（原有行为），"private"=网易云私人FM（getPersonalFmBatch，
 * radioSource="netease" 电台模式自动续播）。
 */
@Composable
fun GlassRadioDetailScreen(
    mode: String = "roam",
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    var fm by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val svc = rememberMusicService()
    val isPrivate = mode == "private"
    // PERF-04(2026-09-13)：原 runBlocking(Dispatchers.IO) 会在主线程同步等网络——进详情页/换一批
    // 时整页冻结数秒（用户反馈「有点卡」）。改为协程异步加载，加载中显示占位态。
    fun loadFmAsync() {
        loading = true
        scope.launch {
            val repo = (ctx.applicationContext as MelodyFlowApp).repository
            fm = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    if (isPrivate) {
                        (repo.getPersonalFmBatch() as? ApiResult.Success<List<Song>>)?.data ?: emptyList()
                    } else {
                        (repo.getQqRadio() as? ApiResult.Success<List<Song>>)?.data ?: emptyList()
                    }
                }.getOrDefault(emptyList())
            }
            loading = false
        }
    }
    LaunchedEffect(Unit) { loadFmAsync() }
    // ponytail: 点击播放统一入口——设电台队列并从头播；
    // private→"netease" / roam→"tencent" 开启电台模式，
    // 曲末/列表剩余<5 时 MusicService.maybeFetchMoreRadio 自动拉下一批实时续播，避免播完即断
    fun playFrom(index: Int) {
        val songs = fm
        if (songs.isEmpty()) return
        val service = svc ?: return
        service.setPlaylist(songs, index.coerceIn(0, songs.lastIndex), radioSourceStr = if (isPrivate) "netease" else "tencent")
        service.playCurrent()
    }
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberPageScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 104.dp, bottom = 120.dp)
        ) {
            HeroRadioCard(
                current = fm.firstOrNull(),
                loading = loading,
                onStart = { playFrom(0) },
                onRefresh = { loadFmAsync() } // BUG-03：换一批 重新拉取私人电台（异步不冻结）
            )
            Spacer(Modifier.height(4.dp))
            Section(title = "正在播放") {
                NowPlayingCard(song = fm.firstOrNull(), onClick = { playFrom(0) })
            }
            Section(title = "稍后播放") {
                // ponytail: 只展示3首(用户要求)，播放队列仍用全量 fm，索引不变
                UpNextCard(songs = fm.drop(1).take(3), onSongClick = { i -> playFrom(i + 1) })
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding() // V24：返回键移出状态栏范围
                .padding(top = 8.dp)
                .padding(horizontal = 16.dp)
        ) {
            SubTopBar(title = if (isPrivate) "私人电台" else "电台", onBack = onBack)
        }
    }
}

@Composable
private fun HeroRadioCard(current: Song?, loading: Boolean = false, onStart: () -> Unit, onRefresh: () -> Unit) {
    val colors = listOf(Color(0xFF9B8CFF), Color(0xFFFF8FB1), Color(0xFFFFB27A))
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            NetCover(
                url = current?.getCoverUrl(),
                colors = colors,
                modifier = Modifier.size(170.dp),
                cornerShape = RoundedCornerShape(26.dp)
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = when {
                    current != null -> current.name
                    loading -> "正在挑歌…"
                    else -> "音乐电台"
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.W800,
                color = GlassTokens.Ink,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = current?.artist ?: "按你的口味生成",
                fontSize = 11.5.sp,
                color = GlassTokens.InkSub,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StartListenPill(onClick = onStart)
                GhostPill(text = "换一批", onClick = onRefresh)
            }
        }
    }
}

@Composable
private fun StartListenPill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .background(
                Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                RoundedCornerShape(14.dp)
            )
            .pressClick(onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        GlyphCanvas(
            glyph = Glyph.PLAY,
            tint = Color.White,
            modifier = Modifier.size(11.dp),
            strokeWidth = 0f
        )
        Text(text = "开始收听", fontSize = 11.5.sp, fontWeight = FontWeight.W800, color = Color.White)
    }
}

@Composable
private fun GhostPill(text: String, onClick: () -> Unit = {}) {
    Box(
        modifier = Modifier
            .background(Color.White.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
            .pressClick(onClick) // BUG-03：换一批此前无点击响应，补上 pressClick
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text = text, fontSize = 11.5.sp, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
    }
}

@Composable
private fun NowPlayingCard(song: Song?, onClick: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        if (song == null) {
            Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                Text("暂无推荐", fontSize = 12.sp, color = GlassTokens.Ink3)
            }
        } else {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                SongRow(
                    title = song.name,
                    artist = song.artist,
                    duration = fmtMs(song.duration),
                    isLast = true,
                    onClick = onClick,
                    cover = {
                        NetCover(
                            url = song.getCoverUrl(),
                            colors = listOf(Color(0xFFB9A3FF), Color(0xFFFFC2DC)),
                            modifier = Modifier.size(36.dp),
                            cornerShape = RoundedCornerShape(12.dp)
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun UpNextCard(songs: List<Song>, onSongClick: (Int) -> Unit) {
    if (songs.isEmpty()) return
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            songs.take(5).forEachIndexed { index, s ->
                SongRow(
                    title = s.name,
                    artist = s.artist,
                    duration = fmtMs(s.duration),
                    index = index + 1,
                    isLast = index == minOf(songs.size, 5) - 1,
                    onClick = { onSongClick(index) },
                    cover = {
                        NetCover(
                            url = s.getCoverUrl(),
                            colors = listOf(Color(0xFFB9A3FF), Color(0xFFFFC2DC)),
                            modifier = Modifier.size(36.dp),
                            cornerShape = RoundedCornerShape(12.dp)
                        )
                    }
                )
            }
        }
    }
}

/** 毫秒 → m:ss */
private fun fmtMs(ms: Long): String {
    if (ms <= 0) return "--:--"
    val s = (ms / 1000).toInt()
    return "%d:%02d".format(s / 60, s % 60)
}