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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.model.Song

/**
 * v19 我的收藏页（Compose 落地·批次 3）
 *
 * 唯一真源：D:\UI\prototype-v19-all-pages.html 的 `#pg-favorites`。
 */
@Composable
fun GlassFavoritesScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 真实收藏：非 Flow 一次性读取，失败回退空态（不崩溃）
        var favorites by remember { mutableStateOf<List<FavoriteEntity>>(emptyList()) }
        val ctx = LocalContext.current
        LaunchedEffect(Unit) {
            favorites = runCatching {
                (ctx.applicationContext as MelodyFlowApp).repository.getAllFavoritesDirect()
            }.getOrDefault(emptyList())
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberPageScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 104.dp, bottom = 120.dp)
        ) {
            CountCard(
                count = favorites.size,
                lastAddedAt = favorites.maxOfOrNull { it.addedAt },
                coverUrl = favorites.firstOrNull()?.pic
            )
            Spacer(Modifier.height(4.dp))
            SongListCard(
                    favorites = favorites,
                    onPlay = { songs, index -> playSongsAndOpenPlayer(ctx, songs, index) }
                )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding() // V24：返回键移出状态栏范围
                .padding(top = 8.dp)
                .padding(horizontal = 16.dp)
        ) {
            SubTopBar(title = "我喜欢的音乐", onBack = onBack)
        }
    }
}

@Composable
private fun CountCard(count: Int, lastAddedAt: Long?, coverUrl: String?) {
    val cover = if (count > 0) coverColors(count)
        else listOf(Color(0xFFFFC2DC), Color(0xFFB9A3FF))
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (coverUrl.isNullOrBlank()) {
                GradientCover(
                    modifier = Modifier.size(74.dp),
                    corner = 20.dp,
                    colors = cover
                )
            } else {
                // 2026-09-13 用户反馈：占位色块影响美感 → 用第一首收藏的真实封面
                NetCover(
                    url = coverUrl,
                    colors = cover,
                    modifier = Modifier.size(74.dp),
                    cornerShape = RoundedCornerShape(20.dp)
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$count 首",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = lastAddedAt?.let { "上次更新 ${relTime(it)}" } ?: "还没有喜欢的歌",
                    fontSize = 11.sp,
                    color = GlassTokens.InkSub
                )
            }
            PlayPill()
        }
    }
}

/** 距 now 的相对时间文案（分钟/小时/天） */
private fun relTime(ts: Long): String {
    val mins = (System.currentTimeMillis() - ts) / 60000
    return when {
        mins < 1 -> "刚刚"
        mins < 60 -> "$mins 分钟前"
        mins < 1440 -> "${mins / 60} 小时前"
        else -> "${mins / 1440} 天前"
    }
}

@Composable
private fun PlayPill() {
    Row(
        modifier = Modifier
            .background(
                Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                RoundedCornerShape(14.dp)
            )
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
        Text(text = "播放", fontSize = 11.5.sp, fontWeight = FontWeight.W800, color = Color.White)
    }
}

@Composable
private fun SongListCard(favorites: List<FavoriteEntity>, onPlay: (List<Song>, Int) -> Unit = { _, _ -> }) {
    if (favorites.isEmpty()) {
        // 空态：无收藏时占位，避免空白塌陷
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                Text("还没有喜欢的歌", fontSize = 12.sp, color = GlassTokens.Ink3)
            }
        }
        return
    }
    // ponytail: 收藏可通过 FavoriteEntity 直接构造可播放 Song（字段同构），整列表进播放页
    val songs = favorites.map { f ->
        Song(
            id = f.id, name = f.name, artist = f.artist, album = f.album, pic = f.pic,
            url = f.url, source = f.source, vid = f.vid, mid = f.mid
        )
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            favorites.forEachIndexed { index, f ->
                FavoriteRow(
                    f = f,
                    isLast = index == favorites.lastIndex,
                    onPlay = { onPlay(songs, index) }
                )
            }
        }
    }
}

/** 收藏单行：真实封面 + 序号 + 曲名/歌手 */
@Composable
private fun FavoriteRow(f: FavoriteEntity, isLast: Boolean, onPlay: () -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressClick(onPlay)
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NetCover(
                url = f.pic,
                colors = coverColors(f.id.hashCode().mod(8)),
                modifier = Modifier.size(38.dp),
                cornerShape = RoundedCornerShape(12.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = f.name,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = f.artist,
                    fontSize = 10.5.sp,
                    color = GlassTokens.InkSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            GlyphCanvas(
                glyph = Glyph.PLAY,
                tint = GlassTokens.Brand,
                modifier = Modifier.size(13.dp),
                strokeWidth = 0f
            )
        }
        if (!isLast) {
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0xFF7A63C4).copy(alpha = 0.09f))
            )
        }
    }
}
