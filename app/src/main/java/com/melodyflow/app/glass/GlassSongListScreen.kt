package com.melodyflow.app.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.launch
import com.melodyflow.app.anim.MfLoading
import com.melodyflow.app.anim.MfLoadingVariant
import com.melodyflow.app.anim.MfPageTransitions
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
    val svc = rememberMusicService()

    // 多选（2026-09-25 补全）：榜单 / 平台歌单是"从别的平台搬歌过来"最常落地的页面，
    // 缺了多选，用户只能一首一首点着听。selection 存**下标**而不是 song.id ——
    // 同一首歌在榜单里可能出现多次（不同版本同 id），用下标才不会一起被勾上。
    val scope = rememberCoroutineScope()
    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var showAddTo by remember { mutableStateOf(false) }
    var addAllPending by remember { mutableStateOf(false) }

    fun exitSelection() {
        selecting = false
        selection = emptySet()
    }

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
            // 点击行已把封面起点写入 SharedCoverBridge → 声明"本页自带上场动画"，
            // 避免平台对进入窗口叠加默认交叉淡入把封面 morph 冲淡。
            if (SharedCoverBridge.peek().first != null) {
                putExtra(MfPageTransitions.EXTRA_SHARED_ENTER, true)
            }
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

    // 统一的页面内边距：背板与列表**必须用同一组 padding**，否则行会与背板错位。
    val hPad = GlassTokens.Layout.PageHPad
    val rowPad = GlassTokens.Layout.RowHPad
    val topPad = GlassTokens.Layout.PageTop
    val bottomPad = GlassTokens.Layout.PageBottom

    Box(modifier = Modifier.fillMaxSize()) {
        // 横屏：背板与列表按同一上限限宽居中——与走 PageScaffold 的二级页保持一致，
        // 否则大屏上"封面在左、操作在右"会被拉到相隔上千 px。竖屏行为完全不变。
        // ⚠️ 顺序同 PageScaffold：先 widthIn 再（仅竖屏）fillMaxWidth，反了会被 min 钳成满宽。
        val landscape = isLandscape()
        val contentMod = landscapeContentBox(landscape)

        // 玻璃背板：**固定一屏高**，不随歌单长度增长。
        // 性能根因（2026-09-25）：原结构是「一张 GlassCard 包住全部歌曲行」，千首歌单时这张卡
        // 高达 6 万 dp —— 玻璃的圆角裁剪（clip 会建离屏层）/ 边缘高光 / 廉价取样路径全部在这个
        // 尺寸上逐帧栅格化，滚动时 GPU 直接过载（用户反馈「歌单滑动掉帧特别严重」）。
        // 现在背板只占一屏，歌曲行改由**单层** LazyColumn 直接虚拟化（不再嵌套第二层 LazyColumn）。
        //
        // ⚠️⚠️ 2026-09-28 修复「二级歌单的玻璃框和其它页面不一样」（用户点名的问题）：
        //
        // ① **背板与列表必须共用同一份裁剪视口**。此前两者只是"padding 恰好相同"的两个兄弟节点，
        //    谁也没有裁剪约束 —— 滚动时行会从背板顶边**逃逸**出去、直接画在壁纸上：实测滚动后
        //    「郑润泽」那一行悬空出现在顶栏正下方，同一屏里同时存在「壁纸底」与「玻璃底」两种底色，
        //    中间一道断层。这正是"那个玻璃框怎么和其他页面不一样"的像素级来源。
        //    其余走 [PageScaffold] 的页面里，行永远被卡片包住、不可能出现在卡片之外。
        //    把 padding + 圆角裁剪收进同一个 [viewport] 修饰符给两侧复用，可视区即背板边界。
        // ② **去掉 cheap**。全项目 `cheap = true` 仅此一处，它走的是"零离屏"廉价路径：
        //    无折射环带、无边缘高光、无 lens —— 于是整个 App 里只有这一块玻璃材质是"哑"的。
        //    当初用它是因为那张卡高达 6 万 dp；现在背板只有**一屏高**，不存在那个离屏开销，
        //    直接走标准 [GlassCard] 即可与所有其它卡（顶栏 Hero / 分区卡 / 列表卡）材质一致。
        // ③ 背板**不再在底部内缩**：其余页面的列表卡都是一直铺到屏幕底、让底部浮条压在玻璃上，
        //    此前背板止于浮条之上会留一条裸壁纸缝，看着像列表被"截断"。
        //    「最后一行别被浮条挡住」改由列表自身的 [contentPadding] 承担 —— 滚到底时最后一行
        //    仍能完整露在浮条之上，而背板本身与屏幕底齐平。
        val viewport = contentMod
            .padding(horizontal = hPad)
            .padding(top = topPad)
            .clip(RoundedCornerShape(GlassTokens.RadiusCard))

        Box(modifier = viewport) {
            GlassCard(modifier = Modifier.fillMaxSize()) { }
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = bottomPad),
            modifier = viewport
        ) {
            item(key = "header") {
                HeaderCard(
                    chart = chart,
                    songCount = songs.size,
                    onPlayAll = { playFrom(0) },
                    // 「＋」此前是纯装饰（没有任何点击处理）。它的正确语义是
                    // "把这一整张榜单 / 平台歌单搬进我的歌单" —— 正是跨平台迁移的落点。
                    onAddAll = { if (songs.isNotEmpty()) { addAllPending = true } }
                )
                Spacer(Modifier.height(4.dp))
            }

            if (songs.isNotEmpty()) {
                item(key = "selectbar") {
                    Column(Modifier.padding(horizontal = rowPad)) {
                        if (selecting) {
                            BatchSelectBar(
                                selected = selection.size,
                                total = songs.size,
                                busy = busy,
                                onSelectAll = { selection = songs.indices.toSet() },
                                onClear = { exitSelection() },
                                onAddToPlaylist = { if (selection.isNotEmpty()) showAddTo = true }
                            )
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                // 长按也能进多选，但没有任何提示时用户发现不了 —— 给个显式入口
                                PillButton("多选", ghost = true) { selecting = true }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }

            if (songs.isEmpty()) {
                item(key = "empty") {
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = rowPad, vertical = 26.dp),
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
                                fontSize = GlassTokens.Type.Body.fontSize,
                                color = GlassTokens.Ink3
                            )
                        }
                    }
                }
            } else {
                items(
                    count = songs.size,
                    key = { songs[it].id + "@" + it }
                ) { index ->
                    val s = songs[index]
                    // Phase 3：缓存本行封面矩形，点击时交给 SharedCoverBridge 做飞入补间。
                    // 矩形缓存用 [CoverRectHolder]（非 State）：onGloballyPositioned 滚动期每帧回调，
                    // 写 State 会触发该行重组 + 二次布局，千首列表里放大成"滚动一卡一卡"（同 GlassSurface）。
                    val coverHolder = remember { CoverRectHolder() }
                    Box(Modifier.padding(horizontal = rowPad)) {
                        SongRow(
                            title = s.name,
                            artist = s.artist,
                            duration = fmtDuration(s.duration),
                            index = index + 1,
                            isLast = index == songs.lastIndex,
                            coverRectHolder = coverHolder,
                            selected = selecting && index in selection,
                            onClick = {
                                if (selecting) {
                                    // 选择态单击 = 勾选，不再播放（长按抬手容易连带触发单击）
                                    selection = if (index in selection) selection - index else selection + index
                                } else {
                                    reportCoverMorphStart(s.getCoverUrl(), coverHolder.rect)
                                    playFrom(index)
                                }
                            },
                            onLongClick = {
                                selecting = true
                                selection = selection + index
                            },
                            cover = {
                                NetCover(
                                    url = s.getCoverUrl(),
                                    colors = listOf(GlassTokens.AvatarFrom, GlassTokens.AvatarTo),
                                    modifier = Modifier.size(36.dp),
                                    cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
                                )
                            }
                        )
                    }
                }
            }

            item(key = "footer") {
                if (songs.isNotEmpty()) {
                    Text(
                        text = if (loading) "正在加载更多…" else "共 ${songs.size} 首 · 已全部加载",
                        fontSize = GlassTokens.Type.Micro.fontSize,
                        color = GlassTokens.Ink3,
                        modifier = Modifier.padding(horizontal = rowPad, vertical = 10.dp)
                    )
                }
            }
        }

        // 顶栏：统一走 PageTopBarLayer（带玻璃背板、17sp 标题，与其余二级页一致）
        PageTopBarLayer(
            title = selectTitle(selecting, selection.size, chart?.name ?: "歌曲列表"),
            onBack = { if (selecting) exitSelection() else onBack() }
        )
    }

    // 多选 → 加入歌单
    if (showAddTo) {
        val repo = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
        val picked = selection.sorted().mapNotNull { songs.getOrNull(it) }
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

    // 「＋」= 整单搬入我的歌单（含新建）
    if (addAllPending) {
        val repo = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
        val all = songs.toList()
        AddToPlaylistSheet(
            subtitle = "把「${chart?.name ?: "本页"}」整单 ${all.size} 首加入",
            onDismiss = { addAllPending = false },
            onPick = { target ->
                if (busy) return@AddToPlaylistSheet
                busy = true
                scope.launch {
                    val n = addSongsToPlaylist(repo, target, all)
                    busy = false
                    addAllPending = false
                    android.widget.Toast.makeText(
                        ctx,
                        "已加入「${target.name}」$n 首${dupSuffix(all.size, n)}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            },
            onCreateNew = { raw ->
                scope.launch {
                    val res = createPlaylistAndAdd(repo, raw, all)
                    if (res == null) {
                        android.widget.Toast.makeText(ctx, "创建失败，请换个名字", android.widget.Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    addAllPending = false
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

@Composable
private fun HeaderCard(chart: Chart?, songCount: Int, onPlayAll: () -> Unit, onAddAll: () -> Unit) {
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
                    colors = GlassTokens.CoverGradient,
                    modifier = Modifier.size(96.dp),
                    corner = 22.dp
                )
            } else {
                GradientCover(
                    modifier = Modifier.size(96.dp),
                    corner = 22.dp,
                    colors = GlassTokens.CoverGradient
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = chart?.name ?: "歌曲列表",
                    fontSize = GlassTokens.Type.Title1.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (songCount > 0) "共 $songCount 首" else "加载中…",
                    fontSize = GlassTokens.Type.Caption.fontSize,
                    color = GlassTokens.InkSub
                )
                Spacer(Modifier.height(11.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayAllPill(onClick = onPlayAll)
                    PlusGhostPill(onClick = onAddAll)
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
                RoundedCornerShape(GlassTokens.Radius.Field)
            )
            .pressClick(onClick)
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
        Text(text = "播放全部", fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.OnBrand)
    }
}

@Composable
private fun PlusGhostPill(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(GlassTokens.OnBrandVeil, RoundedCornerShape(GlassTokens.Radius.Field))
            .pressClick { onClick() }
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
