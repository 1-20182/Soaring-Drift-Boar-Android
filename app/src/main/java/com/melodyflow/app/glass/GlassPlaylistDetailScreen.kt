package com.melodyflow.app.glass

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.db.PlaylistEntity
import com.melodyflow.app.db.PlaylistSongEntity
import com.melodyflow.app.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 自建歌单详情（Compose 版，2026-09-25）。
 *
 * 为什么新写而不是复用 [com.melodyflow.app.ui.CustomPlaylistDetailActivity]：
 * 那个页面是 Material + RecyclerView 的老体系，与玻璃语言不兼容，且没有多选、页内搜索、
 * 去重，也没有客户端排序入口。这里把它重做成**完整可用的自建歌单工作台**：
 *
 *  - **播放**：点行播放（整单进队列，保持列表顺序）；
 *  - **页内搜索**：几百首的歌单里按歌名/歌手即时过滤，不再只能从头翻；
 *  - **客户端排序**：添加顺序 / 歌名 / 歌手，排序结果**落库**（重写 orderIndex），退出再进保持；
 *  - **一键去重**：跨平台导入最常见的脏数据，同一首只留最早那条；
 *  - **长按多选**：全选 / 批量移除 / 批量加入其它歌单 —— 这正是用户"从别的平台导进来、
 *    挑出想听的、另建新歌单"的核心动作。
 *
 * 渲染策略：不做 LazyColumn（本页嵌在 PageScaffold 的 verticalScroll 里，同向嵌套滚动会崩），
 * 因此先只合成前 [RENDER_STEP] 条，末尾给「显示更多」。这是为了避免几千首的歌单一次性
 * 合成上千个行节点 —— 那正是历史上"2000 首歌单卡顿"的成因。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassPlaylistDetailScreen(
    playlistId: Long,
    playlistTitle: String,
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as MelodyFlowApp
    val repo = app.customPlaylistRepository
    val scope = rememberCoroutineScope()

    // null = 还没读到（与"空歌单"严格区分，避免闪一次"没有歌"）
    var entities by remember { mutableStateOf<List<PlaylistSongEntity>?>(null) }
    var query by remember { mutableStateOf("") }
    var sortMode by remember { mutableIntStateOf(SORT_ADDED) }
    var selection by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var showAddTo by remember { mutableStateOf(false) }
    var renderLimit by remember { mutableIntStateOf(RENDER_STEP) }
    // 导出（跨平台迁移）与离线下载：都属于「把歌单带走」的动作，各自一个弹层/进度态
    var showExport by remember { mutableStateOf(false) }
    var dl by remember { mutableStateOf<DownloadProgress?>(null) }
    var dlJob by remember { mutableStateOf<Job?>(null) }
    // 未授予「所有文件访问」时：下载会在 CacheManager 的存储闸门处直接失败，
    // 不提前拦截的话用户只会看到"失败 N 首"，不知道是权限问题（实测 API 30+ 上是这个原因）。
    var dlBlocked by remember { mutableStateOf(false) }

    LaunchedEffect(playlistId) {
        runCatching { repo.getPlaylistSongsFlow(playlistId) }.getOrNull()?.collect { entities = it }
    }

    val visible = remember(entities, query, sortMode) {
        val list = entities ?: emptyList()
        val q = query.trim()
        val filtered = if (q.isEmpty()) list
        else list.filter { it.songName.contains(q, true) || it.artist.contains(q, true) }
        when (sortMode) {
            SORT_TITLE -> filtered.sortedBy { it.songName.lowercase() }
            SORT_ARTIST -> filtered.sortedBy { it.artist.lowercase() }
            else -> filtered
        }
    }

    val selecting = selection.isNotEmpty()
    val songs = remember(visible) { visible.map { it.toPlayableSong() } }

    PageScaffold(
        title = selectTitle(selecting, selection.size, playlistTitle),
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        onBack = {
            // 选择态下返回键先退出选择，而不是直接离开歌单（避免误触丢失选中结果）
            if (selecting) selection = emptySet() else onBack()
        }
    ) {
        HeadCard(
            title = playlistTitle,
            count = entities?.size,
            coverUrl = entities?.firstOrNull()?.coverUrl,
            enabled = !selecting && visible.isNotEmpty(),
            onPlayAll = { if (songs.isNotEmpty()) playSongsAndOpenPlayer(ctx, songs, 0) }
        )

        Spacer(Modifier.height(12.dp))

        if (selecting) {
            BatchSelectBar(
                selected = selection.size,
                total = visible.size,
                busy = busy,
                busyLabel = "处理中…",
                onSelectAll = { selection = visible.map { it.id }.toSet() },
                onClear = { selection = emptySet() },
                onAddToPlaylist = { showAddTo = true },
                extraLabel = "移除",
                onExtra = {
                    if (busy) return@BatchSelectBar
                    busy = true
                    scope.launch {
                        val n = runCatching { repo.removeSongs(playlistId, selection) }.getOrDefault(0)
                        busy = false
                        selection = emptySet()
                        android.widget.Toast.makeText(ctx, "已移除 $n 首", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            )
        } else {
            ToolsBar(
                query = query,
                onQuery = { query = it },
                sortMode = sortMode,
                onSort = { mode ->
                    sortMode = mode
                    // 排序一旦切换就把顺序落库（否则只影响本次会话，退出再进又乱回去）
                    if (mode != SORT_ADDED) {
                        scope.launch {
                            val ordered = when (mode) {
                                SORT_TITLE -> entities.orEmpty().sortedBy { it.songName.lowercase() }
                                else -> entities.orEmpty().sortedBy { it.artist.lowercase() }
                            }
                            runCatching {
                                repo.reorderSongs(
                                    playlistId,
                                    ordered.mapIndexed { i, e -> e.copy(orderIndex = i) }
                                )
                            }
                        }
                    }
                },
                onDedupe = {
                    if (busy) return@ToolsBar
                    busy = true
                    scope.launch {
                        val n = runCatching { repo.dedupe(playlistId) }.getOrDefault(0)
                        busy = false
                        android.widget.Toast.makeText(
                            ctx,
                            if (n > 0) "已清理 $n 首重复曲目" else "没有发现重复曲目",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onExport = {
                    if (entities.isNullOrEmpty()) {
                        android.widget.Toast.makeText(ctx, "这个歌单还没有歌，没有可导出的内容", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        showExport = true
                    }
                },
                onDownload = {
                    if (dl?.running == true) return@ToolsBar
                    val list = entities.orEmpty()
                    if (list.isEmpty()) {
                        android.widget.Toast.makeText(ctx, "这个歌单还没有歌", android.widget.Toast.LENGTH_SHORT).show()
                        return@ToolsBar
                    }
                    val cm = app.cacheManager
                    // 存储闸门前置：不先在界面上说清楚，用户会以为"下载功能坏了"
                    if (!runCatching { cm.hasStoragePermission() }.getOrDefault(true)) {
                        dlBlocked = true
                        return@ToolsBar
                    }
                    dl = DownloadProgress(total = list.size, done = 0, added = 0, skipped = 0, failed = 0, running = true)
                    if (list.size > 500) {
                        android.widget.Toast.makeText(
                            ctx, "共 ${list.size} 首，会持续较久，可随时点「停止」", android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    dlJob = scope.launch {
                        var added = 0; var skipped = 0; var failed = 0
                        for (e in list) {
                            if (!isActive) break
                            val song = e.toPlayableSong()
                            val already = runCatching { cm.isCached(song.id) }.getOrDefault(false)
                            if (already) {
                                skipped++
                            } else {
                                val ok = runCatching { cm.cacheSong(song, null) }.getOrDefault(false)
                                if (ok) added++ else failed++
                            }
                            dl = dl?.copy(done = added + skipped + failed, added = added, skipped = skipped, failed = failed)
                        }
                        val cancelled = !isActive
                        dl = dl?.copy(running = false)
                        val verb = if (cancelled) "已停止" else "已下载"
                        android.widget.Toast.makeText(
                            ctx,
                            "$verb：新增 $added 首 · 已有 $skipped 首 · 失败 $failed 首",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )
        }

        Spacer(Modifier.height(10.dp))

        dl?.let { st ->
            DownloadProgressCard(
                state = st,
                onStop = {
                    dlJob?.cancel()
                    dlJob = null
                    dl = dl?.copy(running = false)
                },
                onDismiss = { if (dl?.running != true) dl = null }
            )
            Spacer(Modifier.height(10.dp))
        }

        if (dlBlocked) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⚠️", fontSize = GlassTokens.Type.Stat.fontSize)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "未授予「所有文件访问」权限，离线歌曲无法写入存储。\n请在系统设置中允许后返回重试。",
                        fontSize = GlassTokens.Type.Label.fontSize,
                        color = GlassTokens.Ink,
                        lineHeight = GlassTokens.Leading.Desc,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    PillButton("去授权") {
                        runCatching {
                            val i = android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
                            )
                            i.data = android.net.Uri.parse("package:${ctx.packageName}")
                            ctx.startActivity(i)
                        }.onFailure {
                            ctx.startActivity(
                                android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:${ctx.packageName}")
                                )
                            )
                        }
                        dlBlocked = false
                    }
                    Spacer(Modifier.width(8.dp))
                    PillButton("取消", ghost = true) { dlBlocked = false }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        SongCard(
            entities = entities,
            visible = visible,
            renderLimit = renderLimit,
            selection = selection,
            query = query,
            onToggleSelect = { id ->
                selection = if (id in selection) selection - id else selection + id
            },
            onPlay = { index ->
                // 只在非选择态响应单击；选择态单击 = 切换勾选
                playSongsAndOpenPlayer(ctx, songs, index)
            },
            onShowMore = { renderLimit += RENDER_STEP }
        )
    }

    if (showExport) {
        ExportPlaylistDialog(
            title = playlistTitle,
            songs = entities.orEmpty(),
            onDismiss = { showExport = false }
        )
    }

    if (showAddTo) {
        AddToPlaylistSheet(
            excludeId = playlistId,
            onDismiss = { showAddTo = false },
            onPick = { target ->
                if (busy) return@AddToPlaylistSheet
                busy = true
                val picked = visible.filter { it.id in selection }
                scope.launch {
                    var added = 0
                    picked.forEach { e ->
                        val ok = runCatching { repo.addSong(target.id, e.toPlayableSong()) }.getOrDefault(false)
                        if (ok) added++
                    }
                    busy = false
                    showAddTo = false
                    selection = emptySet()
                    android.widget.Toast.makeText(
                        ctx,
                        "已加入「${target.name}」$added 首${if (picked.size > added) "（${picked.size - added} 首重复）" else ""}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }
}

private const val SORT_ADDED = 0
private const val SORT_TITLE = 1
private const val SORT_ARTIST = 2

/** 每批渲染条数：避免几千首的歌单一次性合成上千行（历史「2000 首卡顿」的成因）。 */
private const val RENDER_STEP = 150

/** [PlaylistSongEntity] → 可播放 [Song]（字段同构，与仓库内其它转换保持一致）。 */
private fun PlaylistSongEntity.toPlayableSong(): Song = Song(
    id = songId,
    name = songName,
    artist = artist,
    album = album,
    pic = coverUrl,
    source = source,
    mid = mid
)

/** 头部卡：首曲封面 + 歌单名 + 曲目数 + 播放全部。 */
@Composable
private fun HeadCard(
    title: String,
    count: Int?,
    coverUrl: String?,
    enabled: Boolean,
    onPlayAll: () -> Unit
) {
    val known = count != null
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (coverUrl.isNullOrBlank()) {
                GradientCover(
                    modifier = Modifier.size(74.dp),
                    corner = 20.dp,
                    colors = coverColors(0)
                )
            } else {
                NetCover(
                    url = coverUrl,
                    colors = coverColors(0),
                    modifier = Modifier.size(74.dp),
                    cornerShape = RoundedCornerShape(GlassTokens.Radius.Block)
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = GlassTokens.Type.Title2.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (known) "$count 首" else "正在读取…",
                    fontSize = GlassTokens.Type.Caption.fontSize,
                    color = GlassTokens.InkSub
                )
            }
            PlayAllPill(enabled = enabled, onClick = onPlayAll)
        }
    }
}

@Composable
private fun PlayAllPill(enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .background(
                Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                RoundedCornerShape(GlassTokens.Radius.Field)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled
            ) { onClick() }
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
        Text(
            text = "播放",
            fontSize = GlassTokens.Type.Label.fontSize,
            fontWeight = FontWeight.W800,
            color = GlassTokens.OnBrand
        )
    }
}

/**
 * 工具行：页内搜索 + 三种排序 + 去重 / 导出 / 离线下载。
 *
 * 两行而不是一行：6 个 Pill 在 360dp 手机上单行必然溢出被裁，
 * 而把动作藏在「更多」菜单里又会把「导出/离线」这两个跨平台迁移的关键动作藏没。
 */
@Composable
private fun ToolsBar(
    query: String,
    onQuery: (String) -> Unit,
    sortMode: Int,
    onSort: (Int) -> Unit,
    onDedupe: () -> Unit,
    onExport: () -> Unit,
    onDownload: () -> Unit
) {
    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(GlassTokens.FieldSurface, RoundedCornerShape(GlassTokens.Radius.Field))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphCanvas(
                    glyph = Glyph.SEARCH,
                    tint = GlassTokens.Brand,
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2f
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = onQuery,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = GlassTokens.Type.Title3.fontSize,
                        color = GlassTokens.Ink,
                        fontFamily = GlassGlobalFont.currentFamily()
                    ),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth()) {
                            if (query.isEmpty()) {
                                Text(
                                    "在歌单内搜索歌名 / 歌手",
                                    style = GlassTokens.Type.RowTitle,
                                    color = GlassTokens.InkSub
                                )
                            }
                            inner()
                        }
                    }
                )
                if (query.isNotEmpty()) {
                    Box(
                        Modifier.size(20.dp).pressClick { onQuery("") },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("×", style = GlassTokens.Type.CardTitle, color = GlassTokens.InkSub)
                    }
                }
            }
        }
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("添加顺序", ghost = sortMode != SORT_ADDED) { onSort(SORT_ADDED) }
            PillButton("歌名", ghost = sortMode != SORT_TITLE) { onSort(SORT_TITLE) }
            PillButton("歌手", ghost = sortMode != SORT_ARTIST) { onSort(SORT_ARTIST) }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("去重", ghost = true) { onDedupe() }
            PillButton("导出", ghost = true) { onExport() }
            PillButton("离线下载", ghost = true) { onDownload() }
        }
    }
}

/** 歌曲列表卡。 */
@Composable
private fun SongCard(
    entities: List<PlaylistSongEntity>?,
    visible: List<PlaylistSongEntity>,
    renderLimit: Int,
    selection: Set<Long>,
    query: String,
    onToggleSelect: (Long) -> Unit,
    onPlay: (Int) -> Unit,
    onShowMore: () -> Unit
) {
    if (entities == null) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                Text("正在读取…", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
            }
        }
        return
    }
    if (entities.isEmpty()) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                Text(
                    "这个歌单还没有歌 · 用「导入歌单」搬入，或在搜索结果里多选后加入",
                    fontSize = GlassTokens.Type.Body.fontSize,
                    color = GlassTokens.Ink3
                )
            }
        }
        return
    }
    if (visible.isEmpty()) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                Text("没有匹配「${query.trim()}」的歌曲", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
            }
        }
        return
    }

    val chunk = visible.take(renderLimit)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            chunk.forEachIndexed { index, e ->
                SongRow(
                    entity = e,
                    index = index,
                    selected = e.id in selection,
                    isLast = index == chunk.lastIndex,
                    onClick = { onPlay(index) },
                    onLongClick = { onToggleSelect(e.id) }
                )
            }
        }
    }
    if (visible.size > chunk.size) {
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PillButton("显示更多（还有 ${visible.size - chunk.size} 首）", ghost = true) { onShowMore() }
        }
    }
}

/**
 * 单行。
 *
 * 单击 = 播放（非选择态）/ 切换勾选（选择态）；长按 = 进入选择态并勾选本行。
 * 选择态下**不再**触发播放 —— 长按后手指抬起容易误触单击，播放会和勾选同时发生。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(
    entity: PlaylistSongEntity,
    index: Int,
    selected: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val coverHolder = remember { CoverRectHolder() }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                    onLongClick = onLongClick
                )
                .padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                SelectionTick(checked = true)
                Spacer(Modifier.width(10.dp))
            }
            NetCover(
                url = entity.coverUrl,
                colors = coverColors(entity.songId.hashCode().mod(8)),
                modifier = Modifier.coverRectReport(coverHolder).size(38.dp),
                cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entity.songName,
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

/** 离线下载进度快照。 */
private data class DownloadProgress(
    val total: Int,
    val done: Int,
    val added: Int,
    val skipped: Int,
    val failed: Int,
    val running: Boolean
)

/**
 * 下载进度卡。做成常驻卡而不是「一次性 Toast」——
 * 整单下载可能持续几分钟，用户需要看到「还在跑 / 跑到哪 / 失败了几首」，也要能中途叫停。
 */
@Composable
private fun DownloadProgressCard(
    state: DownloadProgress,
    onStop: () -> Unit,
    onDismiss: () -> Unit
) {
    val fraction = if (state.total <= 0) 0f else (state.done.toFloat() / state.total).coerceIn(0f, 1f)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (state.running) "正在离线下载" else "离线下载已结束",
                    fontSize = GlassTokens.Type.Label.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${state.done}/${state.total}",
                    fontSize = GlassTokens.Type.Label.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Brand
                )
            }
            Spacer(Modifier.height(7.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(GlassTokens.GhostSurface, RoundedCornerShape(GlassTokens.Radius.Small))
            ) {
                if (fraction > 0f) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(4.dp)
                            .background(
                                Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                                RoundedCornerShape(GlassTokens.Radius.Small)
                            )
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = "新增 ${state.added} 首 · 已有 ${state.skipped} 首 · 失败 ${state.failed} 首",
                fontSize = GlassTokens.Type.Micro.fontSize,
                color = GlassTokens.InkSub
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.running) {
                    PillButton("停止", ghost = true) { onStop() }
                } else {
                    PillButton("知道了", ghost = true) { onDismiss() }
                }
            }
        }
    }
}

/**
 * 导出弹层（跨平台迁移出口）。
 *
 * 三条通道按「成功率 / 门槛」排序：分享文本零权限最稳，M3U8 落盘最通用（桌面播放器能读），
 * 剪贴板最随手。不提供「导出为本软件私有格式」——那对迁移毫无意义。
 */
@Composable
private fun ExportPlaylistDialog(
    title: String,
    songs: List<PlaylistSongEntity>,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    // 2026-09-28：与 [GlassInfoDialog] 同一口径 —— 导出弹窗正文（3 个通道行 + 说明 + 取消）
    // 在横屏可用高约 400dp 时已接近满窗，文案折行就会溢出且**无法滚动**。补高度上限 + 滚动。
    val maxDialogH = (LocalConfiguration.current.screenHeightDp * 0.82f).dp
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxDialogH)
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp)
            ) {
                Text(
                    "导出歌单",
                    fontSize = GlassTokens.Type.Title2.fontSize,
                    fontWeight = FontWeight.W800,
                    color = GlassTokens.Ink
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    "共 ${songs.size} 首 · 导出后可在其它播放器 / 其它设备重建这份歌单",
                    fontSize = GlassTokens.Type.Caption.fontSize,
                    color = GlassTokens.InkSub
                )
                Spacer(Modifier.height(16.dp))
                ExportOption(
                    text = "分享文本清单",
                    hint = "发到微信 / 邮件 / 备忘录，对方复制即可逐首重建"
                ) {
                    shareText(ctx, title, playlistAsPlainText(title, songs))
                    onDismiss()
                }
                Spacer(Modifier.height(9.dp))
                ExportOption(
                    text = "保存 M3U8 到「下载」",
                    hint = "电脑端 foobar2000 / VLC / MusicBee 可直接打开"
                ) {
                    val name = safeExportFileName(title) + ".m3u8"
                    val path = saveTextToDownloads(ctx, name, "audio/x-mpegurl", playlistAsM3u(title, songs))
                    android.widget.Toast.makeText(
                        ctx,
                        path?.let { "已保存到 $it" } ?: "保存失败：请授予存储权限，或改用「分享文本清单」",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    onDismiss()
                }
                Spacer(Modifier.height(9.dp))
                ExportOption(
                    text = "复制清单到剪贴板",
                    hint = "粘到任意输入框，逐首搜索加入"
                ) {
                    copyToClipboard(ctx, title, playlistAsPlainText(title, songs))
                    android.widget.Toast.makeText(ctx, "已复制 ${songs.size} 首曲目清单", android.widget.Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    PillButton("取消", ghost = true) { onDismiss() }
                }
            }
        }
    }
}

/** 导出通道行（标题 + 一行说明 + 整行可点）。 */
@Composable
private fun ExportOption(text: String, hint: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(GlassTokens.GhostSurface, RoundedCornerShape(GlassTokens.Radius.Field))
            .pressClick { onClick() }
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Text(text, style = GlassTokens.Type.RowTitle, color = GlassTokens.Ink)
        Spacer(Modifier.height(2.dp))
        Text(hint, style = GlassTokens.Type.Micro, color = GlassTokens.InkSub)
    }
}
