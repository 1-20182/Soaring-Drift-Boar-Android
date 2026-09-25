package com.melodyflow.app.glass

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.LibraryStatsCache
import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.model.Song
import kotlinx.coroutines.launch

/**
 * v19 我的收藏页（Compose 落地·批次 3）
 *
 * 唯一真源：D:\UI\prototype-v19-all-pages.html 的 `#pg-favorites`。
 *
 * 2026-09-25 补齐三件事（用户「多选逻辑要补全」+「便民服务」指令）：
 *  - **多选**：长按进选择态，可批量「加入歌单 / 新建歌单并加入」，也可批量取消喜欢；
 *  - **修 bug**：右上角「播放」胶囊此前**没有任何点击处理**（纯装饰），现已接通整单播放；
 *  - **分批渲染**：原先 `forEachIndexed` 把整表一次性合成 —— 收藏上千首时正是历史
 *    「2000 首卡顿」的同款成因，改为先渲染 [RENDER_STEP] 条 + 「显示更多」。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassFavoritesScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // 真实收藏：非 Flow 一次性读取，失败回退空态（不崩溃）。
    // 用 null 表示"还没读到"，**不能**用 emptyList() —— 那会让 CountCard 先显示「0 首」，
    // 查完再跳成「55 首」（用户反馈的"先 0 首、过一会儿才 55 首"）。
    var favorites by remember { mutableStateOf<List<FavoriteEntity>?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var showAddTo by remember { mutableStateOf(false) }
    var renderLimit by remember { mutableIntStateOf(RENDER_STEP) }

    LaunchedEffect(Unit) {
        val list = runCatching {
            (ctx.applicationContext as MelodyFlowApp).repository.getAllFavoritesDirect()
        }.getOrNull()
        if (list != null) {
            favorites = list
            // 整表已在手，顺手把计数写回进程级缓存 —— 下次进本页 / 资料库页首帧即有正确数字
            LibraryStatsCache.setFavoriteCount(list.size)
        }
    }
    // 计数优先用已加载的列表长度；列表未到时回落到缓存（冷启动已由 MelodyFlowApp 预热）
    val favoriteCount = favorites?.size ?: LibraryStatsCache.favoriteOrNull
    val all = favorites.orEmpty()
    val playable = remember(favorites) { all.map { it.toSong() } }

    fun exitSelection() {
        selecting = false
        selection = emptySet()
    }

    PageScaffold(
        title = selectTitle(selecting, selection.size, "我喜欢的音乐"),
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        onBack = { if (selecting) exitSelection() else onBack() }
    ) {
        CountCard(
            count = favoriteCount,
            lastAddedAt = favorites?.maxOfOrNull { it.addedAt },
            coverUrl = favorites?.firstOrNull()?.pic,
            onPlayAll = {
                if (playable.isNotEmpty()) playSongsAndOpenPlayer(ctx, playable, 0)
            }
        )
        Spacer(Modifier.height(10.dp))

        if (selecting) {
            BatchSelectBar(
                selected = selection.size,
                total = all.size,
                busy = busy,
                onSelectAll = { selection = all.map { it.id }.toSet() },
                onClear = { exitSelection() },
                onAddToPlaylist = { if (selection.isNotEmpty()) showAddTo = true },
                extraLabel = "取消喜欢",
                onExtra = {
                    if (busy || selection.isEmpty()) return@BatchSelectBar
                    busy = true
                    scope.launch {
                        val repo = (ctx.applicationContext as MelodyFlowApp).repository
                        var n = 0
                        selection.forEach { id -> if (runCatching { repo.removeFavorite(id) }.isSuccess) n++ }
                        busy = false
                        exitSelection()
                        // 重新读取而不是本地删：收藏的增删可能带副作用（计数缓存 / 关联表），以库为准
                        favorites = runCatching { repo.getAllFavoritesDirect() }.getOrDefault(emptyList())
                        LibraryStatsCache.setFavoriteCount(favorites?.size ?: 0)
                        android.widget.Toast.makeText(ctx, "已取消喜欢 $n 首", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            )
        } else if (all.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 显式入口：长按虽然能用，但没有任何提示的话大部分用户发现不了多选
                PillButton("多选", ghost = true) { selecting = true }
            }
        }
        Spacer(Modifier.height(10.dp))

        SongListCard(
            favorites = favorites,
            selecting = selecting,
            selection = selection,
            renderLimit = renderLimit,
            onPlay = { index -> if (playable.isNotEmpty()) playSongsAndOpenPlayer(ctx, playable, index) },
            onToggle = { id ->
                selecting = true
                selection = if (id in selection) selection - id else selection + id
            },
            onShowMore = { renderLimit += RENDER_STEP }
        )
    }

    if (showAddTo) {
        val repo = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
        val picked = all.filter { it.id in selection }.map { it.toSong() }
        AddToPlaylistSheet(
            subtitle = "将加入 ${picked.size} 首 · 已存在的歌曲会自动跳过",
            onDismiss = { showAddTo = false },
            onPick = { target ->
                if (busy) return@AddToPlaylistSheet
                busy = true
                scope.launch {
                    val n = addSongsToPlaylist(repo, target, picked)
                    busy = false
                    showAddTo = false
                    exitSelection()
                    android.widget.Toast.makeText(
                        ctx,
                        "已加入「${target.name}」$n 首${dupSuffix(picked.size, n)}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            },
            onCreateNew = { raw ->
                scope.launch {
                    val res = createPlaylistAndAdd(repo, raw, picked)
                    if (res == null) {
                        android.widget.Toast.makeText(ctx, "创建失败，请换个名字", android.widget.Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    showAddTo = false
                    exitSelection()
                    android.widget.Toast.makeText(
                        ctx,
                        "已创建「${res.first}」并加入 ${res.second} 首",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }
}

/** 每批渲染条数：与歌单详情页同一口径，避免上千首一次性合成上千个行节点。 */
private const val RENDER_STEP = 150

/** [FavoriteEntity] → 可播放 [Song]（字段同构，无需再查库）。 */
private fun FavoriteEntity.toSong(): Song = Song(
    id = id, name = name, artist = artist, album = album, pic = pic,
    url = url, source = source, vid = vid, mid = mid
)

@Composable
private fun CountCard(count: Int?, lastAddedAt: Long?, coverUrl: String?, onPlayAll: () -> Unit) {
    // count == null = 数据未到：显示「…」而不是 0。0 是合法值（真的没有收藏），不能当占位，
    // 否则"空库"与"还没读完"在界面上无法区分 —— 这正是「先 0 首后 55 首」的观感来源。
    val known = count != null
    val cover = if ((count ?: 0) > 0) coverColors(count!!)
        else listOf(GlassTokens.AvatarTo, GlassTokens.AvatarFrom)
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
                    cornerShape = RoundedCornerShape(GlassTokens.Radius.Block)
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (known) "$count 首" else "… 首",
                    fontSize = GlassTokens.Type.Title2.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (!known) "正在读取…"
                        else lastAddedAt?.let { "上次更新 ${relTime(it)}" } ?: "还没有喜欢的歌",
                    fontSize = GlassTokens.Type.Caption.fontSize,
                    color = GlassTokens.InkSub
                )
            }
            PlayPill(enabled = !known || (count ?: 0) > 0, onClick = onPlayAll)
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
private fun PlayPill(enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .background(
                Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                RoundedCornerShape(GlassTokens.Radius.Field)
            )
            .pressClick { if (enabled) onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        GlyphCanvas(
            glyph = Glyph.PLAY,
            tint = GlassTokens.OnBrand,
            modifier = Modifier.size(11.dp),
            strokeWidth = 0f
        )
        Text(text = "播放", fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.OnBrand)
    }
}

@Composable
private fun SongListCard(
    favorites: List<FavoriteEntity>?,
    selecting: Boolean,
    selection: Set<String>,
    renderLimit: Int,
    onPlay: (Int) -> Unit,
    onToggle: (String) -> Unit,
    onShowMore: () -> Unit
) {
    if (favorites == null) {
        // 读取中：给一张同尺寸的占位卡，既不说"没有歌"也不塌陷（避免 0 首那种错误信息）
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                Text("正在读取…", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
            }
        }
        return
    }
    if (favorites.isEmpty()) {
        // 空态：无收藏时占位，避免空白塌陷
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                Text("还没有喜欢的歌", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
            }
        }
        return
    }
    // ponytail: 收藏可通过 FavoriteEntity 直接构造可播放 Song（字段同构），整列表进播放页
    val chunk = favorites.take(renderLimit)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            chunk.forEachIndexed { index, f ->
                FavoriteRow(
                    f = f,
                    isLast = index == chunk.lastIndex,
                    selecting = selecting,
                    selected = f.id in selection,
                    onPlay = { onPlay(index) },
                    onToggle = { onToggle(f.id) }
                )
            }
        }
    }
    if (favorites.size > chunk.size) {
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PillButton("显示更多（还有 ${favorites.size - chunk.size} 首）", ghost = true) { onShowMore() }
        }
    }
}

/**
 * 收藏单行：真实封面 + 曲名/歌手。
 *
 * 单击 = 播放（普通态）/ 切换勾选（选择态）；长按 = 进选择态并勾选本行。
 * 选择态下单击**不再播放** —— 长按抬起时容易连带触发单击，会导致"勾着勾着就跳播放页"。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavoriteRow(
    f: FavoriteEntity,
    isLast: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onPlay: () -> Unit,
    onToggle: () -> Unit
) {
    // 行封面矩形（非 State，滚动期零重组）：点击时交给播放页做"同一张封面"飞入补间
    val coverHolder = remember { CoverRectHolder() }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        if (selecting) onToggle()
                        else {
                            reportCoverMorphStart(f.pic, coverHolder.rect)
                            onPlay()
                        }
                    },
                    onLongClick = onToggle
                )
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                SelectionTick(checked = true)
                Spacer(Modifier.width(10.dp))
            }
            NetCover(
                url = f.pic,
                colors = coverColors(f.id.hashCode().mod(8)),
                modifier = Modifier.coverRectReport(coverHolder).size(38.dp),
                cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = f.name,
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = f.artist,
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!selected) {
                GlyphCanvas(
                    glyph = Glyph.PLAY,
                    tint = GlassTokens.Brand,
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 0f
                )
            }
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
