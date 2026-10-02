package com.melodyflow.app.glass

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import com.melodyflow.app.anim.MfMotion
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.sync.LanSyncManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import org.json.JSONObject
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.data.ActiveDownload
import com.melodyflow.app.data.SourceStatus
import com.melodyflow.app.model.Song
import com.melodyflow.app.db.CacheEntity
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.db.LocalSongEntity
import com.melodyflow.app.db.PlaylistEntity
import com.melodyflow.app.util.WebDavClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider

/**
 * 批次 4 全量二级页（Compose 落地）
 *
 * 唯一真源：D:\UI\prototype-v19-all-pages.html 的对应 `pg-*` 区块。
 * 全部复用 PageScaffold / Section / GlassCard / ListRow / SwitchRow / SongRow / CoveredCover，
 * 与首页、电台详情视觉与导航完全一致；封面使用 CoveredCover（带细白边）确保清晰。
 */

// ============================================================
// 歌曲列表（最近播放）
// ============================================================
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GlassHistoryScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // ponytail: 接真实播放历史（iOS 同源表），失败回退空态不崩溃
    // null = 还没读到（与"暂无记录"严格区分，避免首帧闪一次空态）
    var history by remember { mutableStateOf<List<HistoryEntity>?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var showAddTo by remember { mutableStateOf(false) }
    var renderLimit by remember { mutableIntStateOf(LIST_RENDER_STEP) }

    LaunchedEffect(Unit) {
        history = runCatching {
            (ctx.applicationContext as MelodyFlowApp).repository.getHistoryOnce()
        }.getOrNull()
    }
    val all = history.orEmpty()
    val playable = remember(history) { all.map { it.toSong() } }

    fun exitSelection() {
        selecting = false
        selection = emptySet()
    }

    PageScaffold(
        title = selectTitle(selecting, selection.size, "最近播放"),
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        onBack = { if (selecting) exitSelection() else onBack() }
    ) {
        Section(title = "最近播放", more = if (all.isNotEmpty()) "共 ${all.size} 首" else "") {
            when {
                history == null -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                        Text("正在读取…", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                    }
                }
                all.isEmpty() -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                        Text("暂无播放记录", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                    }
                }
                else -> {
                    if (selecting) {
                        BatchSelectBar(
                            selected = selection.size,
                            total = all.size,
                            busy = busy,
                            onSelectAll = { selection = all.map { it.id }.toSet() },
                            onClear = { exitSelection() },
                            onAddToPlaylist = { if (selection.isNotEmpty()) showAddTo = true }
                        )
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("多选", ghost = true) { selecting = true }
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    // ponytail: 整个历史列表进播放页，点哪首从哪首播（构造真实 Song）。
                    // 分批渲染：历史表已由 DAO 截到 200 条，但一次性合成 200 行仍会拖慢首次进入。
                    val chunk = all.take(renderLimit)
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                            chunk.forEachIndexed { index, h ->
                                HistoryRow(
                                    h = h,
                                    isLast = index == chunk.lastIndex,
                                    selecting = selecting,
                                    selected = h.id in selection,
                                    onPlay = { if (playable.isNotEmpty()) playSongsAndOpenPlayer(ctx, playable, index) },
                                    onToggle = {
                                        selecting = true
                                        selection = if (h.id in selection) selection - h.id else selection + h.id
                                    }
                                )
                            }
                        }
                    }
                    if (all.size > chunk.size) {
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            PillButton("显示更多（还有 ${all.size - chunk.size} 首）", ghost = true) {
                                renderLimit += LIST_RENDER_STEP
                            }
                        }
                    }
                }
            }
        }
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

/** [HistoryEntity] → 可播放 [Song]（字段同构）。 */
private fun HistoryEntity.toSong(): Song = Song(
    id = id, name = name, artist = artist, album = album,
    pic = pic, url = url, source = source, vid = vid, mid = mid
)

/**
 * 历史单行：真实封面 + 曲名/歌手 + 播放次数。
 *
 * 单击 = 播放（普通态）/ 切换勾选（选择态）；长按 = 进选择态并勾选本行。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    h: HistoryEntity,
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
                            reportCoverMorphStart(h.pic, coverHolder.rect)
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
                url = h.pic,
                colors = coverColors(h.dbId.hashCode().mod(8)),
                modifier = Modifier.coverRectReport(coverHolder).size(38.dp),
                cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = h.name,
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = h.artist,
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (h.playCount > 1) "${h.playCount} 次" else "最近",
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

/** 列表分批渲染步长（收藏 / 历史 / 本地音乐共用口径）。 */
private const val LIST_RENDER_STEP = 150

// ============================================================
// 导入歌单
// ============================================================
@Composable
fun GlassImportScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // ponytail: 已导入列表 = 真实自定义歌单（导入/手动创建都会落库 playlists 表），空态退化为提示
    var playlists by remember { mutableStateOf<List<PlaylistEntity>>(emptyList()) }
    val ctx = LocalContext.current
    // V25：链接导入 / 文字导入直接内嵌本页（2 级页足够，不再跳老版 PlaylistImportActivity）
    var importTab by remember { mutableStateOf(0) }          // 0=链接导入 1=文字导入
    var linkInput by remember { mutableStateOf("") }
    var textInput by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun reloadPlaylists() {
        scope.launch {
            playlists = runCatching {
                (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository.getPlaylistsOnce()
            }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(Unit) { reloadPlaylists() }
    fun uniqueName(base: String): String {
        val repo2 = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
        var name = base
        var n = 2
        // isNameTaken 是 suspend，阻塞式轮询在协程内执行（调用方保证在协程中）
        while (runCatching { kotlinx.coroutines.runBlocking { repo2.isNameTaken(name) } }.getOrDefault(false)) {
            name = "$base ($n)"; n++
            if (n > 20) break
        }
        return name
    }
    fun doImportLink() {
        val app = ctx.applicationContext as MelodyFlowApp
        val raw = linkInput.trim()
        if (raw.isEmpty()) {
            android.widget.Toast.makeText(ctx, "请粘贴歌单分享链接", android.widget.Toast.LENGTH_SHORT).show(); return
        }
        importing = true; progressText = "解析链接…"
        scope.launch {
            try {
                val parsed = app.repository.parsePlaylistUrlWithSource(raw)
                if (parsed == null) {
                    progressText = ""
                    android.widget.Toast.makeText(ctx, "无法识别该链接，请检查后重试", android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }
                progressText = "获取歌曲列表…"
                val songs = app.repository.getPlaylist(parsed.id, parsed.source)
                if (songs.isEmpty()) {
                    progressText = ""
                    android.widget.Toast.makeText(ctx, "歌单为空或获取失败", android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val name = uniqueName("导入歌单 ${songs.size}首")
                val pid = app.customPlaylistRepository.createPlaylist(name, com.melodyflow.app.db.PlaylistEntity.SOURCE_IMPORT)
                var ok = 0
                songs.forEach { s -> if (runCatching { kotlinx.coroutines.runBlocking { app.customPlaylistRepository.addSong(pid, s) } }.getOrDefault(false)) ok++ }
                linkInput = ""; progressText = ""
                android.widget.Toast.makeText(ctx, "已导入「$name」（$ok/${songs.size} 首）", android.widget.Toast.LENGTH_LONG).show()
                reloadPlaylists()
            } catch (e: Exception) {
                progressText = ""
                android.widget.Toast.makeText(ctx, "导入失败: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            } finally { importing = false }
        }
    }
    fun doImportText() {
        val app = ctx.applicationContext as MelodyFlowApp
        val lines = textInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            android.widget.Toast.makeText(ctx, "请输入歌名（每行一首）", android.widget.Toast.LENGTH_SHORT).show(); return
        }
        importing = true; progressText = "搜索中 0/${lines.size}"
        scope.launch {
            try {
                // 逐行搜索取首个命中（跨源），搜不到的跳过并计数
                val found = mutableListOf<Song>()
                var miss = 0
                lines.forEachIndexed { i, line ->
                    progressText = "搜索中 ${i + 1}/${lines.size}"
                    val s = runCatching {
                        kotlinx.coroutines.runBlocking { app.repository.batchSearchAndFavorite(listOf(line)) { _, _ -> } }
                    }.getOrNull()?.firstOrNull()?.second
                    if (s != null) found.add(s) else miss++
                }
                if (found.isEmpty()) {
                    progressText = ""
                    android.widget.Toast.makeText(ctx, "没有找到任何歌曲", android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val name = uniqueName("文字导入 ${found.size}首")
                val pid = app.customPlaylistRepository.createPlaylist(name, com.melodyflow.app.db.PlaylistEntity.SOURCE_IMPORT)
                found.forEach { runCatching { kotlinx.coroutines.runBlocking { app.customPlaylistRepository.addSong(pid, it) } } }
                textInput = ""; progressText = ""
                val tip = "已导入「$name」（${found.size} 首${if (miss > 0) "，$miss 首未找到" else ""}）"
                android.widget.Toast.makeText(ctx, tip, android.widget.Toast.LENGTH_LONG).show()
                reloadPlaylists()
            } catch (e: Exception) {
                progressText = ""
                android.widget.Toast.makeText(ctx, "导入失败: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            } finally { importing = false }
        }
    }
    PageScaffold(title = "导入歌单", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                // 二级 tab：链接导入 / 文字导入（同一张玻璃卡内切换，不跳页）
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    PillButton("链接导入", ghost = importTab != 0) { if (!importing) importTab = 0 }
                    PillButton("文字导入", ghost = importTab != 1) { if (!importing) importTab = 1 }
                }
                Spacer(Modifier.height(13.dp))
                if (importTab == 0) {
                    // 链接导入：粘贴分享链接 → 解析 → 落库
                    GlassInputField(
                        value = linkInput,
                        onValueChange = { linkInput = it },
                        placeholder = "粘贴歌单分享链接或口令…"
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        PillButton("粘贴", ghost = true) {
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            val t = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                            if (t.isNotBlank()) { linkInput = t; android.widget.Toast.makeText(ctx, "已粘贴", android.widget.Toast.LENGTH_SHORT).show() }
                        }
                        PillButton(if (importing) "导入中…" else "开始导入") { if (!importing) doImportLink() }
                    }
                } else {
                    // 文字导入：每行一首"歌名 歌手"，批量搜索后落库
                    GlassInputField(
                        value = textInput,
                        onValueChange = { textInput = it },
                        placeholder = "每行一首，如：晴天 周杰伦",
                        singleLine = false,
                        minLines = 4
                    )
                    Spacer(Modifier.height(10.dp))
                    PillButton(if (importing) "导入中…" else "批量搜索并导入") { if (!importing) doImportText() }
                }
                if (progressText.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(progressText, fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Brand, fontWeight = FontWeight.W700)
                }
                Spacer(Modifier.height(4.dp))
                Text("支持网易云 / QQ 歌单分享链接；m3u、json、csv 文件请用文本方式粘贴到「文字导入」", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.Ink3)
            }
        }
        Section(title = "已导入", more = "${playlists.size} 个") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                if (playlists.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text("暂无歌单", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                    }
                } else {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        playlists.take(50).forEachIndexed { index, p ->
                            ListRow(
                                p.name,
                                "${p.songCount} 首",
                                glyph = Glyph.LIST,
                                showDivider = index != playlists.lastIndex
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================
// 本地音乐
// ============================================================
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassLocalSongsScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // ponytail: 接真实本地库（local_songs 表），空态/未扫描时退化为提示，不造假列表
    var local by remember { mutableStateOf<List<LocalSongEntity>>(emptyList()) }
    var count by remember { mutableStateOf(-1) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val db by remember {
        mutableStateOf(runCatching {
            com.melodyflow.app.db.MusicDatabase.getInstance(ctx.applicationContext)
        }.getOrNull())
    }
    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }  // key = filePath（表内唯一）
    var busy by remember { mutableStateOf(false) }
    var showAddTo by remember { mutableStateOf(false) }
    var renderLimit by remember { mutableIntStateOf(LIST_RENDER_STEP) }

    fun reload() {
        val d = db ?: return
        // ponytail: Room suspend 查询在本地 fun 里用 runBlocking(IO) 包一层，
        // 使 reload 可同时被 LaunchedEffect 和扫描回调调用，避免非 suspend 上下文报错。
        val (list, cnt) = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            val l = runCatching { d.localSongDao().getAll().first() }.getOrDefault(emptyList())
            val c = runCatching { d.localSongDao().getCount() }.getOrDefault(l.size)
            l to c
        }
        local = list
        count = cnt
    }
    LaunchedEffect(Unit) { reload() }
    // ponytail: 重新扫描——复用原生 LocalScanService.fullScan()（与 LocalSongsFragment 同源），
    // 无权限时先动态申请 READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE（BUG-09 修复）。
    val permResult = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) doLocalScan(ctx, db) { reload() } }

    val songs = remember(local) { local.map { it.toSong() } }
    fun exitSelection() {
        selecting = false
        selection = emptySet()
    }

    PageScaffold(
        title = selectTitle(selecting, selection.size, "本地音乐"),
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        onBack = { if (selecting) exitSelection() else onBack() }
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("扫描本地音乐", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                    Spacer(Modifier.height(3.dp))
                    val summary = if (count >= 0) "共收录 $count 首本地歌曲" else "尚未扫描 · 点击重新扫描"
                    Text(summary, fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub)
                }
                PillButton("重新扫描") {
                    val ctx0 = ctx
                    val permission = if (android.os.Build.VERSION.SDK_INT >= 33) {
                        android.Manifest.permission.READ_MEDIA_AUDIO
                    } else {
                        android.Manifest.permission.READ_EXTERNAL_STORAGE
                    }
                    if (androidx.core.content.ContextCompat.checkSelfPermission(ctx0, permission)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        doLocalScan(ctx0, db) { reload() }
                    } else {
                        permResult.launch(permission)
                    }
                }
            }
        }

        if (local.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            if (selecting) {
                BatchSelectBar(
                    selected = selection.size,
                    total = local.size,
                    busy = busy,
                    onSelectAll = { selection = local.map { it.filePath }.toSet() },
                    onClear = { exitSelection() },
                    onAddToPlaylist = { if (selection.isNotEmpty()) showAddTo = true }
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("多选", ghost = true) { selecting = true }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            if (local.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                    Text("暂无本地歌曲", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                }
            } else {
                val chunk = local.take(renderLimit)
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    chunk.forEachIndexed { index, s ->
                        LocalSongRow(
                            entity = s,
                            index = index,
                            isLast = index == chunk.lastIndex,
                            selecting = selecting,
                            selected = s.filePath in selection,
                            onClick = {
                                if (selecting) {
                                    selection = if (s.filePath in selection) selection - s.filePath else selection + s.filePath
                                } else if (songs.isNotEmpty()) {
                                    playSongsAndOpenPlayer(ctx, songs, index)
                                }
                            },
                            onLongClick = {
                                selecting = true
                                selection = selection + s.filePath
                            }
                        )
                    }
                }
            }
        }
        if (local.size > renderLimit) {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                PillButton("显示更多（还有 ${local.size - renderLimit} 首）", ghost = true) {
                    renderLimit += LIST_RENDER_STEP
                }
            }
        }
    }

    if (showAddTo) {
        val repo = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
        val picked = local.filter { it.filePath in selection }.map { it.toSong() }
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

/**
 * [LocalSongEntity] → 可播放 [Song]。
 *
 * 关键约定：`url` 直接放**本地文件路径**、`source = "local"`。
 * [com.melodyflow.app.service.MusicService] 的解析链里 `isLocalPlayablePath(song.url)`
 * 在任何网络分支之前命中（非 http 开头即本地），因此不会再走在线解析 —
 * 这也是「本地曲不该被误当成在线曲、再去搜一个官方版回来」的关键。
 * id 加 `local:` 前缀是为了与平台 ID 空间隔离，避免与网易云数字 ID 撞号。
 */
private fun LocalSongEntity.toSong(): Song = Song(
    id = "local:$filePath",
    name = title.ifBlank { File(filePath).nameWithoutExtension },
    artist = artist.ifBlank { "未知艺术家" },
    album = album,
    pic = "",
    url = filePath,
    source = "local"
)

/** 本地全量扫描 + 结果 Toast，完成后回调 reload 刷新列表。 */
private fun doLocalScan(
    ctx: android.content.Context,
    db: com.melodyflow.app.db.MusicDatabase?,
    reload: () -> Unit
) {
    val appCtx = ctx.applicationContext
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        val th = Thread {
            try {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(appCtx, "正在扫描本地音乐...", android.widget.Toast.LENGTH_SHORT).show()
                }
                val count = kotlinx.coroutines.runBlocking {
                    com.melodyflow.app.data.LocalScanService.getInstance(appCtx).fullScan()
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (count > 0) {
                        android.widget.Toast.makeText(appCtx, "发现 $count 首新歌曲", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        android.widget.Toast.makeText(appCtx, "未发现新的本地歌曲", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    reload()
                }
            } catch (e: Exception) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(appCtx, "扫描失败: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.apply { name = "local-scan"; start() }
    }
}

/** ms -> mm:ss；<=0 显示 --:-- */
private fun formatMs(ms: Long): String {
    if (ms <= 0) return "--:--"
    val totalSec = ms / 1000
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}

/**
 * 本地曲单行：真实内嵌封面 + 曲名/歌手 + 时长。
 *
 * 2026-09-25 重写：此前这一行**完全没有点击处理**（本地音乐页看得见、点不动），
 * 且封面一律用扁平色块（`local_songs` 表不存封面，但音频文件里有 ID3/APE 内嵌图）。
 * 现在封面走 [localArtOf]（IO 解码 + 进程级 LRU，含否定缓存，列表用 240px 小图），
 * 单击播放 / 选择态单击勾选 / 长按进多选。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocalSongRow(
    entity: LocalSongEntity,
    index: Int,
    isLast: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var art by remember(entity.filePath) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(entity.filePath) { art = localArtOf(entity.filePath, maxSide = 240) }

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
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                SelectionTick(checked = true)
                Spacer(Modifier.width(10.dp))
            }
            val a = art
            if (a != null) {
                Image(
                    bitmap = a,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(GlassTokens.Radius.Small))
                )
            } else {
                CoveredCover(modifier = Modifier.size(36.dp), corner = 12.dp, colors = coverColors(index))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entity.title.ifBlank { File(entity.filePath).nameWithoutExtension },
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    entity.artist.ifBlank { "未知艺术家" },
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(formatMs(entity.duration), fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink3)
        }
        if (!isLast) Divider()
    }
}

// ============================================================
// 已缓存
// ============================================================
@Composable
fun GlassCachedScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // ponytail: 接真实缓存库（cache 表 + 占用字节），空态退化为提示
    var cached by remember { mutableStateOf<Map<String, CacheEntity>?>(null) }
    var stats by remember { mutableStateOf(0L) }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        val cm = runCatching {
            (ctx.applicationContext as MelodyFlowApp).cacheManager
        }.getOrNull()
        if (cm != null) {
            cached = runCatching { cm.getCachedSongs().first() }
                .getOrDefault(emptyList()).associateBy { it.songId }
            stats = runCatching { cm.getCacheStats().totalBytes }
                .getOrDefault(0L)
        }
    }
    val list = cached?.values?.toList() ?: emptyList()
    PageScaffold(title = "已缓存", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(15.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("缓存占用", fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                    Text(fmtSize(stats), fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Brand)
                }
                Spacer(Modifier.height(9.dp))
                Text("${list.size} 首可离线播放", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            if (list.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                    Text("暂无缓存歌曲", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                }
            } else {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    list.take(50).forEachIndexed { index, c ->
                        CachedSongRow(
                            title = c.songName,
                            tag = "已缓存 · ${fmtSize(c.fileSize)}",
                            duration = "--:--",
                            ci = index % 5,
                            isLast = index == list.lastIndex,
                            coverUrl = c.pic,
                            onClick = {
                                // V25：不再跳老版 CachedSongsActivity（View 旧壳破坏玻璃一致性）；
                                // 缓存行保留展示，整页已接真实缓存库
                            }
                        )
                    }
                }
            }
        }
    }
}

/** 字节 -> 人性化大小（B/KB/MB/GB） */
private fun fmtSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var v = bytes.toDouble()
    var u = 0
    while (v >= 1024 && u < units.lastIndex) { v /= 1024; u++ }
    return "%.1f %s".format(v, units[u])
}

@Composable
private fun CachedSongRow(
    title: String,
    tag: String,
    duration: String,
    ci: Int,
    isLast: Boolean = false,
    coverUrl: String? = null,
    onClick: () -> Unit = {}
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClick() }
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // BUG-11：已缓存封面接真实缓存图（NetCover 已 override 防超大图），无图回退纯色
            // ponytail: 缓存页避免占位色块出现——已缓存封面大概率在 Glide 缓存中，加载极快；
            // 传 showPlaceholder=false 让加载期透明，图片一到便平滑淡入，彻底消掉色块闪现观感。
            if (!coverUrl.isNullOrBlank()) {
                NetCover(
                    url = coverUrl,
                    colors = coverColors(ci),
                    modifier = Modifier.size(36.dp),
                    cornerShape = RoundedCornerShape(GlassTokens.Radius.Small),
                    showPlaceholder = false
                )
            } else {
                CoveredCover(modifier = Modifier.size(36.dp), corner = 12.dp, colors = coverColors(ci))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                Spacer(Modifier.height(2.dp))
                Text(tag, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
            }
            Text(duration, fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink3)
        }
        if (!isLast) Divider()
    }
}

// ============================================================
// 下载管理
// ============================================================
@Composable
fun GlassDownloadsScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // ponytail: 进行中接 DownloadProgressBus，已完成接缓存库（与 DownloadManagerActivity 同源）
    var active by remember { mutableStateOf<List<ActiveDownload>>(emptyList()) }
    var done by remember { mutableStateOf<List<CacheEntity>>(emptyList()) }
    val ctx = LocalContext.current
    // V25 修复：原实现把 collect 和缓存查询放在同一个协程——collect 永不返回，
    // 缓存查询永远执行不到，"已完成"恒为空。拆成两个独立协程。
    LaunchedEffect(Unit) {
        val cm = runCatching { (ctx.applicationContext as MelodyFlowApp).cacheManager }.getOrNull()
        if (cm != null) {
            done = runCatching { cm.getCachedSongs().first() }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(Unit) {
        downloadBus().collect { map -> active = map.values.sortedBy { it.progress } }
    }
    PageScaffold(title = "下载管理", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        Section(title = "进行中", more = if (active.isEmpty()) "" else "${active.size} 项") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                if (active.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text("当前无下载任务", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                        active.forEachIndexed { index, d ->
                            DownloadRow(d.title, d.progress / 100f, speed = "", ci = index)
                            if (index != active.lastIndex) Spacer(Modifier.height(13.dp))
                        }
                    }
                }
            }
        }
        Section(title = "已完成") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                if (done.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text("暂无已下载歌曲", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                    }
                } else {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                        done.take(50).forEachIndexed { index, c ->
                            DoneRow(c.songName, "已完成 · ${fmtSize(c.fileSize)}", index % 5, isLast = index == done.lastIndex)
                        }
                    }
                }
            }
        }
    }
}

// ponytail: 下载总线收集复用（DownloadProgressBus 为全局单例 StateFlow）
private suspend fun downloadBus() = com.melodyflow.app.data.DownloadProgressBus.active

@Composable
private fun DownloadRow(title: String, percent: Float, speed: String, ci: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CoveredCover(modifier = Modifier.size(42.dp), corner = 12.dp, colors = coverColors(ci))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
            Spacer(Modifier.height(7.dp))
            LinearProgress(percent)
            Spacer(Modifier.height(5.dp))
            Text("${(percent * 100).toInt()}% · $speed", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
        }
    }
}

@Composable
private fun DoneRow(title: String, tag: String, ci: Int, isLast: Boolean = false) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CoveredCover(modifier = Modifier.size(36.dp), corner = 12.dp, colors = coverColors(ci))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                Spacer(Modifier.height(2.dp))
                Text(tag, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
            }
            GlyphIcon(glyph = Glyph.CACHED, tint = GlassTokens.SuccessSoft, size = 16.dp, corner = 6.dp, iconSize = 11.dp)
        }
        if (!isLast) Divider()
    }
}

// ============================================================
// 网盘
// ============================================================

/**
 * 启动自动备份状态文案（2026-09-27）：把「跑没跑、成没成、为什么没成」如实说清楚。
 * 背景：autoBackup 原先失败完全无痕（裸 catch 无日志），且 last_auto_backup 全项目无读取点，
 * 用户只能靠翻备份目录猜 —— 这正是「自动备份一次都没触发过」这一观感的另一半来源。
 */
/** 备份失败原因的人话翻译（自动 / 手动两条链路共用，避免口径分裂）。 */
private fun backupFailureText(reason: String): String = when (reason) {
    "missing_storage_permission" -> "缺少「所有文件访问」权限"
    "mkdir_failed" -> "备份目录创建失败"
    "" -> "未知原因"
    else -> reason
}

private fun autoBackupStateText(s: Triple<Long, Boolean, String>?): String {
    if (s == null) return "读取中…"
    val (at, ok, reason) = s
    if (at == 0L) return "本次启动尚未执行（备份在应用冷启动时进行）"
    val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(at))
    if (!ok) return "上次失败（$time）：${backupFailureText(reason)}"
    return if (reason == "unchanged") "上次成功（$time）：内容无变化，已跳过重写"
    else "上次成功（$time）"
}

/**
 * 手动备份状态文案（2026-09-27）。
 *
 * 与自动备份一样必须留下回声 —— 用户亲手按下按钮，就该知道成没成、为什么没成。
 * 从未手动备份过（时间戳 0）时返回空串，由调用方决定是否显示整行。
 */
private fun manualBackupStateText(s: Triple<Long, Boolean, String>?): String {
    if (s == null || s.first == 0L) return ""
    val (at, ok, reason) = s
    val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(at))
    if (!ok) return "上次失败（$time）：${backupFailureText(reason)}"
    return "已生成新备份（$time）"
}

@Composable
fun GlassCloudDriveScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // ponytail: 网盘无真实远程连接，改展示「悠音流备份目录」里的真实备份文件。
    // 文件名(含日期)+大小+修改时间，空目录则提示，不造假状态与载量。
    data class Bk(val name: String, val size: String, val date: String, val path: String)
    var backups by remember { mutableStateOf<List<Bk>>(emptyList()) }
    // V25：搜索过滤（顶栏搜索键展开本页过滤框）+ 备份内容查看器
    var filterOpen by remember { mutableStateOf(false) }
    var filterQuery by remember { mutableStateOf("") }
    var viewing by remember { mutableStateOf<Bk?>(null) }
    var viewError by remember { mutableStateOf<String?>(null) }
    // 网盘页「快速删除旧备份」：选中待删备份 → 确认弹窗 → 删文件 → 刷新列表
    var confirmDelete by remember { mutableStateOf<Bk?>(null) }
    val shownBackups = remember(backups, filterQuery) {
        if (filterQuery.isBlank()) backups
        else backups.filter { it.name.contains(filterQuery.trim(), ignoreCase = true) }
    }
    // V28b：权限探测 + ON_RESUME 重扫。原 LaunchedEffect(Unit) 只在首次组合扫一次：
    // 无「所有文件访问」时 listFiles()=null 被吞成「暂无备份」，且去授权返回后页面不重扫，
    // 用户看到的就是「本地明明有备份、网盘页扫不到」（V28 用户反馈）。
    val ctx = LocalContext.current
    var permTick by remember { mutableStateOf(0) }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) permTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    var storageGranted by remember { mutableStateOf(true) }
    // 启动自动备份的真实状态（2026-09-27）：时间 / 成败 / 原因，随 permTick 一并刷新
    var autoState by remember { mutableStateOf<Triple<Long, Boolean, String>?>(null) }
    // 手动备份（2026-09-27）：「程序再智能，最终决策还是用户」——
    // 自动备份负责保底，手动备份把「什么时候留档」的决定权交还用户。
    // 与自动备份分开记时：分得清「用户自己点的」和「冷启动自己跑的」。
    val bkManager = remember { com.melodyflow.app.data.BackupManager.getInstance(ctx.applicationContext) }
    val scope = rememberCoroutineScope()
    var manualBusy by remember { mutableStateOf(false) }
    var manualState by remember { mutableStateOf<Triple<Long, Boolean, String>?>(null) }
    // 备份目录扫描：首次加载与手动备份后刷新共用同一份逻辑，避免两处口径漂移
    val scanBackups: suspend () -> List<Bk> = {
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = java.io.File(android.os.Environment.getExternalStorageDirectory(), "悠音流/悠音流备份")
                (dir.listFiles() ?: emptyArray())
                    .filter { it.isFile && it.name.endsWith(".json") }
                    .sortedByDescending { it.lastModified() }
                    .map { file ->
                        val df = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                        Bk(file.name, fmtSize(file.length()), df.format(java.util.Date(file.lastModified())), file.absolutePath)
                    }
            }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(permTick) {
        val granted = withContext(Dispatchers.IO) {
            runCatching { (ctx.applicationContext as? MelodyFlowApp)?.cacheManager?.hasStoragePermission() == true }
                .getOrDefault(false)
        }
        storageGranted = granted
        // 无论有无权限都要读——权限缺失恰恰是最需要如实告知的失败态之一
        autoState = withContext(Dispatchers.IO) {
            runCatching { bkManager.lastAutoBackupState() }.getOrNull()
        }
        manualState = withContext(Dispatchers.IO) {
            runCatching { bkManager.lastManualBackupState() }.getOrNull()
        }
        if (granted) {
            backups = scanBackups()
        }
    }
    PageScaffold(title = "网盘", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack, onSearch = { filterOpen = !filterOpen }) {
        androidx.compose.animation.AnimatedVisibility(filterOpen) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    GlassInputField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        placeholder = "按文件名搜索备份…"
                    )
                }
            }
        }
        if (!storageGranted) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("⚠️", fontSize = GlassTokens.Type.Stat.fontSize)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "未授予「所有文件访问」权限，无法扫描本地备份。\n请在系统设置中允许后返回，本页会自动重新扫描。",
                        fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Ink, lineHeight = GlassTokens.Leading.Desc,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    PillButton("去授权") {
                        runCatching {
                            val i = android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                            i.data = android.net.Uri.parse("package:${ctx.packageName}")
                            ctx.startActivity(i)
                        }.onFailure {
                            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}")))
                        }
                    }
                }
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(glyph = Glyph.CLOUD, tint = GlassTokens.Brand, size = 40.dp, corner = 14.dp, iconSize = 22.dp)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("本地备份", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                        Spacer(Modifier.height(2.dp))
                        Text("悠音流/悠音流备份", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
                    }
                    // V29（2026-09-27）：手动备份按钮 —— 自动备份管保底，最终决定权交还用户。
                    // 刻意**不受**「自动备份」开关约束：用户既然亲手点了，就执行，不替用户否决自己。
                    // 每次生成带时间戳的独立文件（melodyflow_backup_yyyyMMdd_HHmmss_SSS.json），可回溯、可单删。
                    // 毫秒精度：连点两次也各留一份，不会被「同一秒」吃掉任何一次。
                    PillButton(if (manualBusy) "备份中…" else "立即备份") {
                        if (manualBusy) return@PillButton
                        manualBusy = true
                        scope.launch {
                            val created = withContext(Dispatchers.IO) {
                                runCatching { bkManager.manualBackup() }.getOrNull()
                            }
                            manualState = withContext(Dispatchers.IO) {
                                runCatching { bkManager.lastManualBackupState() }.getOrNull()
                            }
                            if (created != null) {
                                // 立刻重扫目录：新备份文件要马上出现在下方「已备份」列表里，
                                // 否则用户点了按钮却看不到任何新东西 = 又一次「无声的成功」。
                                backups = scanBackups()
                                android.widget.Toast.makeText(
                                    ctx, "已备份：${created.name}", android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                android.widget.Toast.makeText(
                                    ctx,
                                    "备份失败：${backupFailureText(manualState?.third ?: "")}",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                            manualBusy = false
                        }
                    }
                }
                if (backups.isNotEmpty()) {
                    Divider(Modifier.padding(vertical = 14.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("共 ${backups.size} 份备份", fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                        Text("最新：${backups.first().date}", fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Brand)
                    }
                }
                // 启动自动备份仪表盘（2026-09-27）：此前这条链路失败无痕、也无任何读取点，
                // 用户无法验证它是否真的跑过。现在时间 / 成败 / 原因一目了然。
                Divider(Modifier.padding(vertical = 14.dp))
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("启动自动备份", fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        autoBackupStateText(autoState),
                        fontSize = GlassTokens.Type.Micro.fontSize,
                        color = if (autoState?.first != 0L && autoState?.second == false) GlassTokens.DangerSoft else GlassTokens.InkSub,
                        lineHeight = GlassTokens.Type.Micro.lineHeight
                    )
                }
                // 手动备份的回声（2026-09-27）：用户亲手按下的按钮，必须能看到它落到了哪里。
                // 只在真手动备份过（时间戳非 0）时显示，避免空占位。
                val ms = manualState
                if (ms != null && ms.first != 0L) {
                    Spacer(Modifier.height(10.dp))
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("上次手动备份", fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            manualBackupStateText(ms),
                            fontSize = GlassTokens.Type.Micro.fontSize,
                            color = if (ms.second) GlassTokens.SuccessSoft else GlassTokens.DangerSoft,
                            lineHeight = GlassTokens.Type.Micro.lineHeight
                        )
                    }
                }
            }
        }
        Section(title = "已备份", more = if (shownBackups.isEmpty()) "" else "${shownBackups.size} 个") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                if (shownBackups.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            when {
                                !storageGranted -> "无法扫描备份目录 · 请先授予「所有文件访问」"
                                filterQuery.isBlank() -> "暂无备份 · 可在设置中手动备份"
                                else -> "没有匹配的备份"
                            },
                            fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink3)
                    }
                } else {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                        shownBackups.forEachIndexed { index, b ->
                            // V25：备份行可点击——打开内容查看器（文本预览 JSON）
                            // V25b：行尾垃圾桶——快速删除旧备份（delete 图标拦截自己的点击，不触发查看）
                            ListRow(
                                b.name,
                                "${b.size} · ${b.date} · 点击查看",
                                showDivider = index != shownBackups.lastIndex,
                                trailing = {
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(RoundedCornerShape(GlassTokens.Radius.Small))
                                            .clickable { confirmDelete = b }
                                            .padding(5.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        GlyphIcon(
                                            glyph = Glyph.DELETE,
                                            tint = GlassTokens.DangerSoft,
                                            size = 22.dp,
                                            corner = 7.dp,
                                            iconSize = 15.dp
                                        )
                                    }
                                }
                            ) { viewing = b }
                        }
                    }
                }
            }
        }
        // V27-2：WebDAV 网盘备份真实接入（坚果云/Nextcloud/Alist 通用）
        WebDavCard()
        // V25：专有网盘 OAuth 需各自开放平台注册 client_id，如实告知不支持
        Text(
            "百度网盘 / 阿里云盘 / 夸克为专有接口，需官方开放平台授权后接入；当前版本请使用上方 WebDAV（坚果云等均免费支持）",
            fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.Ink3, lineHeight = GlassTokens.Type.Micro.lineHeight,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        // V25：备份内容查看器（弹层滚动预览 JSON 文本）
        viewing?.let { bk ->
            BackupViewerDialog(
                name = bk.name, size = bk.size, date = bk.date, path = bk.path,
                onDismiss = { viewing = null; viewError = null },
                onError = { viewError = it; viewing = null }
            )
        }
        viewError?.let { err ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { viewError = null }) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("无法打开备份", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                        Spacer(Modifier.height(8.dp))
                        Text(err, fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(14.dp))
                        PillButton("知道了", ghost = true) { viewError = null }
                    }
                }
            }
        }
        // V25b：确认删除旧备份（删文件 → 更新本地备份列表）
        confirmDelete?.let { bk ->
            // 复用页面级 scope（生命周期覆盖弹窗：删除中途关掉弹窗也不会把协程掐断）
            androidx.compose.ui.window.Dialog(onDismissRequest = { confirmDelete = null }) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("删除备份", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                        Spacer(Modifier.height(6.dp))
                        Text(bk.name, fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.InkSub, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Text("此操作不可恢复，确定删除这份旧备份？",
                            fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Danger, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton("取消", ghost = true) { confirmDelete = null }
                            PillButton("删除") {
                                scope.launch {
                                    val removed = withContext(Dispatchers.IO) {
                                        runCatching { java.io.File(bk.path).delete() }.getOrDefault(false)
                                    }
                                    if (removed) backups = backups.filterNot { it.path == bk.path }
                                    confirmDelete = null
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** V25：备份内容查看器——读取备份 JSON 文本，弹层滚动预览 */
@Composable
private fun BackupViewerDialog(
    name: String,
    size: String,
    date: String,
    path: String,
    onDismiss: () -> Unit,
    onError: (String) -> Unit
) {
    var content by remember { mutableStateOf<String?>(null) }
    // V28：恢复到应用——本地备份此前只有「查看」没有「恢复」（数据层 importBackup 一直存在未接线）
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var confirmRestore by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    LaunchedEffect(path) {
        content = withContext(Dispatchers.IO) {
            runCatching<String> {
                val f = java.io.File(path)
                if (!f.exists() || !f.canRead()) throw IllegalStateException("文件不存在或不可读")
                val raw = f.readText(Charsets.UTF_8)
                // 超长备份截断预览（前 12000 字符），完整文件仍在磁盘
                if (raw.length > 12000) raw.take(12000) + "\n\n…（内容过长已截断，共 ${raw.length} 字符）" else raw
            }.onFailure { onError(it.message ?: "读取失败") }.getOrNull()
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = { if (!restoring) onDismiss() }) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                Text(name, fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text("$size · $date", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .background(GlassTokens.FieldSurface, RoundedCornerShape(GlassTokens.Radius.Small))
                ) {
                    if (content == null) {
                        Text(
                            "读取中…",
                            fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub,
                            modifier = Modifier.padding(14.dp)
                        )
                    } else {
                        Text(
                            text = content ?: "",
                            fontSize = GlassTokens.Type.Micro.fontSize,
                            color = GlassTokens.Ink,
                            modifier = Modifier
                                .padding(14.dp)
                                .verticalScroll(rememberScrollState())
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.align(Alignment.End)) {
                    PillButton("恢复到应用") { confirmRestore = true }
                    PillButton("关闭", ghost = true) { onDismiss() }
                }
            }
        }
    }
    if (confirmRestore) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { if (!restoring) confirmRestore = false }) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("恢复这份备份？", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                    Spacer(Modifier.height(6.dp))
                    Text("收藏、播放历史、音乐日历与日记将合并导入（已存在的不会重复）。",
                        fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub, textAlign = TextAlign.Center, lineHeight = GlassTokens.Leading.Desc)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        PillButton("开始恢复") {
                            scope.launch(Dispatchers.IO) {
                                restoring = true
                                val bm = com.melodyflow.app.data.BackupManager.getInstance(ctx)
                                val f = java.io.File(path)
                                val preview = runCatching { withContext(Dispatchers.IO) { bm.previewBackup(f) } }.getOrNull()
                                val ok = runCatching { bm.importBackup(f, com.melodyflow.app.data.BackupManager.ImportOptions()) }
                                    .getOrElse { false }
                                restoring = false; confirmRestore = false
                                withContext(Dispatchers.Main) {
                                    android.widget.Toast.makeText(
                                        ctx,
                                        if (ok) {
                                            val p = preview
                                            if (p != null) "已恢复：收藏 ${p.favoriteCount} · 历史 ${p.historyCount} · 日历 ${p.calendarEventCount} · 日记 ${p.diaryCount}"
                                            else "恢复完成"
                                        } else "恢复失败 · 备份文件可能已损坏",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                                if (ok) onDismiss()
                            }
                        }
                        PillButton("取消", ghost = true) { if (!restoring) confirmRestore = false }
                    }
                }
            }
        }
    }
}

// ============================================================
// 存储
// ============================================================
@Composable
fun GlassStorageScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // ponytail: 接真实缓存统计（music/pic/lrc）+ 缓存歌曲数
    var stats by remember { mutableStateOf(com.melodyflow.app.data.CacheManager.CacheStats(0, 0, 0)) }
    var cacheCount by remember { mutableStateOf(0) }
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // BUG-12：存储页清理——调 CacheManager 清理对应类型后刷新统计
    fun doClear(kind: String) {
        val cm = (ctx.applicationContext as? MelodyFlowApp)?.cacheManager ?: return
        scope.launch(Dispatchers.IO) {
            val (ok, newStats, newCount) = runCatching {
                when (kind) {
                    "music" -> cm.clearMusicOnly()
                    "pic" -> cm.clearPicOnly()
                    else -> cm.clearLrcOnly()
                }
                // 清理完成后在 IO 协程内读统计（均为 suspend）
                val s = runCatching { cm.getCacheStats() }
                    .getOrDefault(com.melodyflow.app.data.CacheManager.CacheStats(0, 0, 0))
                val c = runCatching { cm.getCacheCount() }.getOrDefault(0)
                Triple(true, s, c)
            }.getOrElse { Triple(false, com.melodyflow.app.data.CacheManager.CacheStats(0, 0, 0), 0) }
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(ctx, if (ok) "已清理" else "清理失败", android.widget.Toast.LENGTH_SHORT).show()
                stats = newStats
                cacheCount = newCount
            }
        }
    }
    val musicMb = stats.musicBytes / 1024f / 1024f
    val picMb = stats.picBytes / 1024f / 1024f
    val lrcMb = stats.lrcBytes / 1024f / 1024f
    val totalMb = stats.totalBytes / 1024f / 1024f
    // V25 修复：进入页面即加载真实统计（原版只在清理后刷新，导致首屏恒显 0.0 MB）
    // V28：无「所有文件访问」权限时缓存/备份写盘全部静默失败（缓存恒 0 的根因），页面顶部显式告警
    var permTick by remember { mutableStateOf(0) }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) permTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    var storageGranted by remember { mutableStateOf(true) }
    LaunchedEffect(permTick) {
        val cm = (ctx.applicationContext as? MelodyFlowApp)?.cacheManager ?: return@LaunchedEffect
        storageGranted = withContext(Dispatchers.IO) { cm.hasStoragePermission() }
        if (storageGranted) {
            val loaded = withContext(Dispatchers.IO) {
                val s = runCatching { cm.getCacheStats() }
                    .getOrDefault(com.melodyflow.app.data.CacheManager.CacheStats(0, 0, 0))
                val c = runCatching { cm.getCacheCount() }.getOrDefault(0)
                s to c
            }
            stats = loaded.first
            cacheCount = loaded.second
        }
    }
    PageScaffold(title = "存储", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        if (!storageGranted) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("⚠️", fontSize = GlassTokens.Type.Stat.fontSize)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "未授予「所有文件访问」权限，缓存与备份无法写入，占用恒为 0。\n请在系统设置中允许后返回。",
                        fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Ink, lineHeight = GlassTokens.Leading.Desc,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    PillButton("去授权") {
                        runCatching {
                            val i = android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                            i.data = android.net.Uri.parse("package:${ctx.packageName}")
                            ctx.startActivity(i)
                        }.onFailure {
                            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}")))
                        }
                    }
                }
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                Text("缓存占用", fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.1f ".format(totalMb), fontSize = GlassTokens.Type.Display.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                    Text("MB", fontSize = GlassTokens.Type.Title3.fontSize, color = GlassTokens.InkSub)
                }
                Spacer(Modifier.height(11.dp))
                SegmentedBar(
                    buildList {
                        if (stats.musicBytes > 0) add(stats.musicBytes.toFloat() to GlassTokens.Chart.Series1)
                        if (stats.picBytes > 0) add(stats.picBytes.toFloat() to GlassTokens.Chart.Series2)
                        if (stats.lrcBytes > 0) add(stats.lrcBytes.toFloat() to GlassTokens.Chart.Series3)
                    }
                )
                Spacer(Modifier.height(11.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LegendDot(GlassTokens.Chart.Series1, "音频 %.0f M".format(musicMb))
                    if (picMb > 0) LegendDot(GlassTokens.Chart.Series2, "图片 %.0f M".format(picMb))
                    if (lrcMb > 0) LegendDot(GlassTokens.Chart.Series3, "歌词 %.0f M".format(lrcMb))
                }
            }
        }
        Section(title = "清理") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    ListRow("音频缓存", "%.1f MB · 可安全清理".format(musicMb), glyph = Glyph.CACHED, showDivider = true, trailingText = "清理", onClick = { doClear("music") })
                    ListRow("歌词缓存", "%.1f MB".format(lrcMb), glyph = Glyph.DISK, showDivider = true, trailingText = "清理", onClick = { doClear("lrc") })
                    ListRow("已缓存歌曲", "%d 首 · 可离线播放".format(cacheCount), glyph = Glyph.DOWNLOAD, showDivider = false)
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .background(color, RoundedCornerShape(percent = 50))
        )
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
    }
}

// ============================================================
// 音源管理
// ============================================================
@Composable
fun GlassSourcesScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val sources = com.melodyflow.app.model.MusicSource.entries
    // ponytail: F-04 根因——原来用 getVisibleSources() 只列出"已启用"的源,
    // 导致未启用的封存源（自定义/AUDIUS/电台等）根本没出现在列表里，想启用也无开关可点，
    // 观感就是"自定义音源开关点了没反应"。改成枚举全部源，让每个源都有独立开关：
    // 封存源开关=启用插件，启用后才会进入 getVisibleSources() 的可见/可搜索集合。
    // 另：MusicSourceManager 只暴露同步回调，无 StateFlow；这里用计数器把开关变更转成
    // Compose 重组信号，让每行「已启用/未启用」与开关状态实时同步，不用离开页面重进。（F-04 残留）
    var srcTick by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val l: (com.melodyflow.app.model.MusicSource) -> Unit = { srcTick++ }
        com.melodyflow.app.model.MusicSourceManager.addListener(l)
        onDispose { com.melodyflow.app.model.MusicSourceManager.removeListener(l) }
    }
    // 在组合期读取，让通知回调对 state 的写入能触发本屏幕重组（仅回调内读写不会注册读取依赖）
    @Suppress("UNUSED_VARIABLE")
    val srcTickRead = srcTick
    val current = com.melodyflow.app.model.MusicSourceManager.getCurrentSource()
    PageScaffold(title = "音源管理", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        Text(
            "解析失败时自动回退到下一个可用音源 · 当前：${current.displayName}",
            fontSize = GlassTokens.Type.Caption.fontSize,
            color = GlassTokens.Brand,
            fontWeight = FontWeight.W600,
            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
        )
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                sources.forEachIndexed { index, src ->
                    // ponytail: 音源管理三种行：
                    // ① 非封存固定源（netease/qq/custom）→ 静态行 + 当前源标记；
                    // ② 插件源（汽水/酷狗/咪咕/B站，有真实解析实现，可被启用）→ SwitchRow 一键启用；
                    // ③ 占位封存源（audius/radio，空实现永不开放）→ 静态「未接入」，不给开关避免误导。
                    //    原实现用 getVisibleSources() 列出全部，导致未启用插件源根本没出现、想启用无开关可点（F-04）。
                    if (!src.isSealed) {
                        ListRow(
                            src.displayName,
                            if (src == current) "可用音源 · 当前" else "可用音源",
                            glyph = Glyph.SOURCE,
                            trailing = {
                                Text(
                                    if (src == current) "当前" else "",
                                    fontSize = GlassTokens.Type.Micro.fontSize,
                                    color = if (src == current) GlassTokens.Brand else GlassTokens.Ink3
                                )
                            },
                            showDivider = index != sources.lastIndex
                        )
                    } else if (src.isPluginCandidate) {
                        val enabled = com.melodyflow.app.model.MusicSourceManager.isPluginEnabled(src)
                        SwitchRow(
                            src.displayName,
                            if (enabled) "插件音源 · 已启用" else "插件音源 · 未启用",
                            glyph = Glyph.SOURCE,
                            initialOn = enabled,
                            showDivider = index != sources.lastIndex,
                            onChange = { on -> com.melodyflow.app.model.MusicSourceManager.setPluginEnabled(src, on) }
                        )
                    }
                    // 2026-09-28「实事求是」（用户口径）：**空实现占位源直接不显示**。
                    // 原先这里还有一支 else 分支，把 AUDIUS / RADIO 两个纯占位源（无任何解析实现）
                    // 以「未接入 · 暂不支持」列出来 —— 用户明确要求"软件做了哪些功能就显示哪些功能"，
                    // 列出永远点不动的死行只会让人以为有半成品。枚举本体保留（承载封存逻辑与回归测试）。
                    // 判据：封存 且 不是插件候选 ⇒ 一定是无实现占位源。
                }
            }
        }
    }
}

// ============================================================
// 音源连通性（阶段3）
// ============================================================
@Composable
fun GlassConnectivityScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // 已完成的探测结果（server → 状态）；testingSet 单独记录正在测试中的源（避免 null 哨兵歧义）
    var statuses by remember { mutableStateOf<Map<String, SourceStatus>>(emptyMap()) }
    var testing by remember { mutableStateOf(setOf<String>()) }
    val visible = remember {
        com.melodyflow.app.model.MusicSource.entries.filter {
            !it.isSealed || com.melodyflow.app.model.MusicSourceManager.isPluginEnabled(it)
        }
    }
    // 2026-09-25：进页面先读探测缓存（TTL 60s），重进不必从零转圈。
    // 「测试」按钮走 forceRefresh=true 绕开缓存 —— 想强制重测就点它。
    LaunchedEffect(Unit) {
        val prefill = visible.mapNotNull { src ->
            com.melodyflow.app.data.SourceConnectivityProbe.cached(src)?.let { src.server to it }
        }.toMap()
        if (prefill.isNotEmpty()) statuses = prefill
    }
    // 2026-09-26：省流量模式下测速类功能不可用（探测会为每个源真发一轮搜索+取址请求，很费流量）
    var saverOn by remember { mutableStateOf(com.melodyflow.app.util.DataSaver.isOn(ctx)) }
    fun blockedBySaver(): Boolean {
        if (!saverOn) return false
        android.widget.Toast.makeText(
            ctx,
            "测速不可用，请关闭省流量模式后再试",
            android.widget.Toast.LENGTH_SHORT
        ).show()
        return true
    }
    fun testOne(src: com.melodyflow.app.model.MusicSource) {
        if (blockedBySaver()) return
        if (src.server in testing) return // 防重入
        testing = testing + src.server
        scope.launch {
            val st = com.melodyflow.app.data.SourceConnectivityProbe.probe(ctx, src)
                ?: SourceStatus(src, false, 0, "暂无实现")
            statuses = statuses + (src.server to st)
            testing = testing - src.server
        }
    }
    fun testAll(list: List<com.melodyflow.app.model.MusicSource>) {
        if (blockedBySaver()) return
        list.forEach { testOne(it) }
    }
    PageScaffold(title = "音源连通性", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        if (saverOn) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(13.dp)) {
                    Text(
                        "⛔ 省流量模式下不可用",
                        fontSize = GlassTokens.Type.Title3.fontSize,
                        fontWeight = FontWeight.W800,
                        color = GlassTokens.Warning
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "测速会为每个音源真发一轮「探端点 → 搜索 → 取播放地址」的请求，很费流量。" +
                            "请到「设置 → 流量与网络」关闭省流量模式后再试。",
                        fontSize = GlassTokens.Type.Caption.fontSize,
                        color = GlassTokens.InkSub,
                        lineHeight = GlassTokens.Leading.Desc
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Text(
            "点击「测试」才发真实请求：先探端点可达，再搜索、再取播放地址。探测强制绕过缓存，" +
                "所以结果反映的是此刻网络实况（网易云会额外单列官方端点与齐杰镜像各自的可达性）。",
            fontSize = GlassTokens.Type.Caption.fontSize,
            color = GlassTokens.InkSub,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 2.dp)) {
                visible.forEachIndexed { index, src ->
                    val isTesting = src.server in testing
                    val st = statuses[src.server]
                    val statusColor = when {
                        isTesting -> GlassTokens.Brand
                        st == null -> GlassTokens.Ink3          // 未测
                        st.ok -> GlassTokens.Success               // 连通（绿）
                        else -> GlassTokens.Danger                // 失败（红）
                    }
                    val statusText = when {
                        isTesting -> "测试中…"
                        st == null -> "未测试"
                        st.ok -> "连通 · ${st.elapsedMs}ms"
                        else -> "失败 · ${st.elapsedMs}ms"
                    }
                    ListRow(
                        src.displayName,
                        when {
                            isTesting -> "正在搜索并取播放地址…"
                            st == null -> "点击「测试」发起探测"
                            else -> st.detail
                        },
                        glyph = Glyph.SOURCE,
                        trailing = {
                            if (isTesting) {
                                Text("测试中…", fontSize = GlassTokens.Type.Caption.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Brand)
                            } else {
                                PillButton(statusText, ghost = (st?.ok != true)) { testOne(src) }
                            }
                        },
                        tint = statusColor,
                        trailingText = null,
                        showDivider = index != visible.lastIndex,
                        onClick = { testOne(src) }
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        PillButton("全部测试") { testAll(visible) }
    }
}

// ============================================================
// 外观 / 背景
// ============================================================
@Composable
fun GlassBgScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    // BUG-04：预设改为真实生效——读取已持久化的选中预设、点击即切背景；第三位=是否当前选中
    val ctx = LocalContext.current
    var selectedPreset by remember { mutableStateOf(loadSelectedBgPreset(ctx)) }
    // BUG-02：背景模糊强度（px），由滑块调整并持久化
    var blurPx by remember { mutableStateOf(getBgBlurPx(ctx)) }
    var showBlurDialog by remember { mutableStateOf(false) }
    // 从 GlassTheme.BACKGROUND_PRESETS 读取全部渐变预设（含新增暮光/雾蓝/奶绿/藕粉），
    // 避免这里的硬编码列表与持久化/恢复逻辑不同步。
    val presets = BACKGROUND_PRESETS.toList()
    val openGallery = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        // BUG-03：用户从相册选的图 -> 先降采样解码（上限 1600px）再作为背景源，
        // 避免大图 BitmapFactory.decodeStream 全分辨率解码 OOM 导致「自定义背景无法保存」。
        val bmp = runCatching {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { ais ->
                android.graphics.BitmapFactory.decodeStream(ais, null, opts)
            }
            val maxDim = 1600
            var sample = 1
            while ((opts.outWidth / (sample * 2) >= maxDim) && (opts.outHeight / (sample * 2) >= maxDim)) {
                sample *= 2
            }
            ctx.contentResolver.openInputStream(uri)?.use { ais2 ->
                android.graphics.BitmapFactory.decodeStream(
                    ais2, null,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
        }.getOrNull() ?: return@rememberLauncherForActivityResult
        applyCustomBackgroundImage(ctx, bmp)
        selectedPreset = "自定义图片"
    }
    PageScaffold(title = "外观", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        Section(title = "渐变背景", more = "${presets.size} 个预设") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    val presetRows = (presets.size + 3) / 4
                    for (row in 0 until presetRows) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (col in 0 until 4) {
                                val idx = row * 4 + col
                                if (idx >= presets.size) break
                                val (name, colors) = presets[idx]
                                val selected = selectedPreset == name
                                Column(
                                    Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(60.dp)
                                            // BUG-04：点击预设即真正切换全局背景
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) {
                                                applyBackgroundPreset(ctx, name, colors)
                                                selectedPreset = name
                                            }
                                            .background(
                                                Brush.linearGradient(
                                                    colors,
                                                    start = androidx.compose.ui.geometry.Offset(0f, 0f),
                                                    end = androidx.compose.ui.geometry.Offset(60f, 60f)
                                                ),
                                                RoundedCornerShape(GlassTokens.Radius.Chip)
                                            )
                                            .clip(RoundedCornerShape(GlassTokens.Radius.Chip))
                                            .then(
                                                if (selected) Modifier
                                                    .border(2.5.dp, GlassTokens.OnBrand, RoundedCornerShape(GlassTokens.Radius.Chip))
                                                    .padding(2.5.dp) else Modifier
                                            )
                                    )
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        name,
                                        fontSize = GlassTokens.Type.Micro.fontSize,
                                        fontWeight = FontWeight.W700,
                                        color = if (selected) GlassTokens.Brand else GlassTokens.Ink
                                    )
                                }
                            }
                        }
                        if (row != presetRows - 1) Spacer(Modifier.height(10.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    // 恢复官方光斑背景
                    PillButton("恢复官方光斑", ghost = true) {
                        applyBackgroundPreset(ctx, null, null)
                        selectedPreset = null
                    }
                }
            }
        }
        Section(title = "自定义背景") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    ListRow("背景图片", "从相册选择 · 自动加模糊", glyph = Glyph.CACHED, showDivider = true,
                        onClick = {
                            // BUG-04：从相册导入背景图
                            runCatching {
                                openGallery.launch(
                                    android.content.Intent(android.content.Intent.ACTION_PICK).apply {
                                        type = "image/*"
                                    }
                                )
                            }
                        }
                    )
                    // BUG-02：背景模糊强度——点击打开滑块调节并即时生效
                    ListRow(
                        "背景模糊强度",
                        "当前 ${blurPx.toInt()}px",
                        glyph = Glyph.STAR,
                        showDivider = false,
                        onClick = { showBlurDialog = true }
                    )
                }
            }
        }
    }
    // BUG-02：背景模糊强度滑块弹层——拖动即写回 pref 并通知首页重建背景
    if (showBlurDialog) {
        var sliderValue by remember { mutableStateOf(blurPx) }
        AlertDialog(
            onDismissRequest = { showBlurDialog = false },
            confirmButton = {
                PillButton("完成", ghost = false) {
                    blurPx = sliderValue
                    setBgBlurPx(ctx, sliderValue)
                    com.melodyflow.app.glass.GlassHomeActivity.onBgBlurChanged?.invoke(sliderValue)
                    showBlurDialog = false
                }
            },
            title = { Text("背景模糊强度", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink) },
            text = {
                Column {
                    Text("${sliderValue.toInt()}px", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Brand, fontWeight = FontWeight.W700)
                    Slider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        valueRange = 0f..40f,
                        steps = 39,
                        onValueChangeFinished = {
                            setBgBlurPx(ctx, sliderValue)
                            com.melodyflow.app.glass.GlassHomeActivity.onBgBlurChanged?.invoke(sliderValue)
                        }
                    )
                }
            }
        )
    }
}

// ============================================================
// 设置
// ============================================================
@Composable
fun GlassSettingsScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenSub: (String) -> Unit = {}
) {
    // ponytail: 设置页「缓存管理」显示真实缓存占用（B），空态退化为宽口径估算不造假
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        cacheBytes = runCatching {
            (ctx.applicationContext as MelodyFlowApp).cacheManager.getCacheStats().totalBytes
        }.getOrNull()
    }
    val cacheLabel = cacheBytes?.let { fmtSize(it) } ?: "查看详情"
    // V24：支持开发者弹窗（微信收款码）
    var showSupportDev by remember { mutableStateOf(false) }
    // V25-补：死按钮接线——定时关闭 / 纪念日 / 扫描目录 / 歌词微调 / 下载线路 / 自定义图标 / 宣传频次
    val glassPrefs = remember { ctx.getSharedPreferences("glass_prefs", 0) }
    var sleepTimerDesc by remember { mutableStateOf(glassPrefs.getString("sleep_timer_desc", "未开启") ?: "未开启") }
    var showSleepTimer by remember { mutableStateOf(false) }
    // V27-3：登录平台选择弹窗 + 登录态刷新游标（退出/登录后卡片即时更新）
    var showLoginPicker by remember { mutableStateOf(false) }
    var loginTick by remember { mutableStateOf(0) }
    // 从登录页返回（ON_RESUME）时刷新登录卡状态
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) loginTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    var memorialCount by remember { mutableStateOf(com.melodyflow.app.data.SpecialDateManager.getMemorials().size) }
    var showMemorials by remember { mutableStateOf(false) }
    var scanDirCount by remember { mutableStateOf(0) }
    var showScanDirs by remember { mutableStateOf(false) }
    var lyricOffsetMs by remember { mutableStateOf(0L) }
    var showLyricOffset by remember { mutableStateOf(false) }
    var showDownloadRoute by remember { mutableStateOf(false) }
    var iconLabel by remember {
        mutableStateOf(
            when (glassPrefs.getString("custom_icon", "default")) {
                "calabiyau" -> "喵娘"
                "wuwa" -> "鸣潮"
                else -> "默认"
            }
        )
    }
    var showIconPicker by remember { mutableStateOf(false) }
    var showPromoFreq by remember { mutableStateOf(false) }
    // 2026-09-26 流量治理：省流量模式 + 聚合搜索源数量
    var showSrcCount by remember { mutableStateOf(false) }
    var searchSrcCount by remember { mutableStateOf(com.melodyflow.app.util.DataSaver.sourceCount(ctx)) }
    var dataSaverOn by remember { mutableStateOf(com.melodyflow.app.util.DataSaver.isOn(ctx)) }
    // 2026-09-26 字体拆分：全局字体 / 歌词字体 两个独立弹窗
    var showGlobalFont by remember { mutableStateOf(false) }
    var showLyricFont by remember { mutableStateOf(false) }
    var fontTick by remember { mutableStateOf(0) }
    // 扫描目录计数走 IO（File.exists 校验），且在弹窗增删后随 showScanDirs 关闭重算
    val scope = rememberCoroutineScope()
    LaunchedEffect(showScanDirs) {
        if (showScanDirs) return@LaunchedEffect
        scanDirCount = withContext(Dispatchers.IO) {
            runCatching {
                val svc = com.melodyflow.app.data.LocalScanService.getInstance(ctx)
                svc.getDefaultScanDirectories().size + svc.getCustomScanDirectories().size
            }.getOrDefault(0)
        }
    }
    // 歌词微调弹窗打开时读取当前歌曲的真实偏移
    LaunchedEffect(showLyricOffset) {
        if (!showLyricOffset) return@LaunchedEffect
        lyricOffsetMs = withContext(Dispatchers.IO) {
            val sid = com.melodyflow.app.util.LyricOffsetManager.getCurrentSongId(ctx)
            if (sid == null) 0L else com.melodyflow.app.util.LyricOffsetManager.getOffset(ctx, sid)
        }
    }
    PageScaffold(title = "设置", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        // V25：登录卡接真实登录态（原为写死"悠音流用户·已登录"假状态）
        val iLoggedIn = remember(loginTick) { com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn() }
        val qLoggedIn = remember(loginTick) { com.melodyflow.app.data.QqAuthManager.isLoggedIn() }
        val accountName = when {
            iLoggedIn && com.melodyflow.app.data.NeteaseAuthManager.getNickname().isNotBlank() -> com.melodyflow.app.data.NeteaseAuthManager.getNickname()
            qLoggedIn && com.melodyflow.app.data.QqAuthManager.getNickname().isNotBlank() -> com.melodyflow.app.data.QqAuthManager.getNickname()
            else -> ""
        }
        val accountSub = when {
            iLoggedIn && qLoggedIn -> "已登录 · 网易云 & QQ 音乐账号"
            iLoggedIn -> "已登录 · 网易云账号"
            qLoggedIn -> "已登录 · QQ 音乐账号"
            else -> "未登录 · 登录后同步歌单与收藏"
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(46.dp)
                        .background(
                            if (iLoggedIn || qLoggedIn) Brush.linearGradient(listOf(GlassTokens.AvatarFrom, GlassTokens.AvatarTo))
                            else Brush.linearGradient(listOf(GlassTokens.AvatarIdleFrom, GlassTokens.AvatarIdleTo)),
                            RoundedCornerShape(50)
                        )
                        .clip(RoundedCornerShape(50)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (accountName.isNotBlank()) accountName.take(1) else "悠",
                        fontSize = GlassTokens.Type.Title1.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.OnBrand
                    )
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        accountName.ifBlank { "悠音流用户" },
                        fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink
                    )
                    Text(accountSub, fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub)
                }
                if (iLoggedIn || qLoggedIn) {
                    // V27-3：已登录平台可退出；另一平台未登录时可直接补登（QQ 扫码登录完整可用）
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                        // 已登录部分平台：补登按钮直接跳对应登录页，不再绕平台选择弹窗
                        if (!iLoggedIn) PillButton("网易云登录", ghost = true) {
                            runCatching { ctx.startActivity(android.content.Intent(ctx, com.melodyflow.app.ui.NeteaseLoginActivity::class.java)) }
                                .onFailure { android.widget.Toast.makeText(ctx, "登录页打开失败: ${it.message}", android.widget.Toast.LENGTH_SHORT).show() }
                            loginTick++
                        }
                        if (!qLoggedIn) PillButton("QQ 登录", ghost = true) {
                            runCatching { ctx.startActivity(android.content.Intent(ctx, com.melodyflow.app.ui.QqLoginActivity::class.java)) }
                                .onFailure { android.widget.Toast.makeText(ctx, "登录页打开失败: ${it.message}", android.widget.Toast.LENGTH_SHORT).show() }
                            loginTick++
                        }
                        PillButton("退出登录", ghost = true) {
                            com.melodyflow.app.data.NeteaseAuthManager.clearLogin()
                            com.melodyflow.app.data.QqAuthManager.clearLogin()
                            loginTick++
                            android.widget.Toast.makeText(ctx, "已退出登录", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    // V27-3：恢复 QQ 音乐登录入口（玻璃 UI 重写时曾丢失，QqLoginActivity 完整可用）
                    PillButton("去登录") { showLoginPicker = true }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            ListRow(
                "支持开发者", "请开发者喝杯咖啡", glyph = Glyph.HEART,
                tint = GlassTokens.Warning, trailing = { ArrowRight() }
            ) {
                showSupportDev = true
            }
        }

        Section(title = "常用") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    // V25-补：接 MusicService 真实睡眠定时（AlarmManager + 渐弱），替代死按钮
                    ListRow("定时关闭", sleepTimerDesc, glyph = Glyph.CLOCK, showDivider = true) {
                        showSleepTimer = true
                    }
                    // V25-补：接 SpecialDateManager 真实纪念日（当天首页问候语专属祝福）
                    ListRow("个人纪念日", "$memorialCount 个纪念日", glyph = Glyph.STAR, showDivider = true) {
                        showMemorials = true
                    }
                    // F-03/V26 → 2026-09-26 拆分：全局字体 / 歌词字体两套独立配置，互不串味。
                    // desc 读状态（fontTick）实现切换即时重算，不等重启。
                    val gFamilyLabel = remember(fontTick) {
                        com.melodyflow.app.util.LyricStyleManager.getFontLabel(
                            com.melodyflow.app.util.LyricStyleManager.getGlobalFamily()
                        )
                    }
                    val gScaleLabel = remember(fontTick) {
                        ((com.melodyflow.app.util.LyricStyleManager.getGlobalScale() * 100).toInt()).toString() + "%"
                    }
                    val lFamilyLabel = remember(fontTick) {
                        com.melodyflow.app.util.LyricStyleManager.getFontLabel(
                            com.melodyflow.app.util.LyricStyleManager.getLyricFamily()
                        )
                    }
                    val lScaleLabel = remember(fontTick) {
                        ((com.melodyflow.app.util.LyricStyleManager.getScale() * 100).toInt()).toString() + "%"
                    }
                    val lColorLabel = remember(fontTick) {
                        val c = com.melodyflow.app.util.LyricStyleManager.getLyricColor()
                        com.melodyflow.app.util.LyricStyleManager.LYRIC_COLORS
                            .firstOrNull { it.second == c }?.first ?: "自定义色"
                    }
                    ListRow(
                        "全局字体",
                        "$gFamilyLabel · 字号 $gScaleLabel · 全 App 生效",
                        glyph = Glyph.REPORT,
                        showDivider = true
                    ) { showGlobalFont = true }
                    ListRow(
                        "歌词字体",
                        "$lFamilyLabel · 字号 $lScaleLabel · $lColorLabel · 仅播放页歌词",
                        glyph = Glyph.WAVE,
                        showDivider = false
                    ) { showLyricFont = true }
                }
            }
        }
        // ===== 2026-09-26 流量治理 =====
        // 背景：MusicService 读的 data_saver_enabled 全仓库只有「读」没有「写」（旧 SettingsActivity
        // 已被玻璃 UI 替换、开关一起消失），默认 true 长期生效，而它挂的行为是「进度 25% 就整曲
        // 落盘预缓存下一首」——名字叫省流量、干的却是最耗流量的事。这里把开关与语义重新落地。
        Section(title = "流量与网络") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    PrefSwitchRow(
                        "省流量模式",
                        if (dataSaverOn) "已开启 · 搜索只查所选渠道 · 不预缓存整曲 · 测速不可用"
                        else "开启后搜索只查所选渠道、不预缓存整曲、测速类功能不可用",
                        glyph = Glyph.WAVE,
                        prefsKey = "data_saver_mode",
                        defaultOn = false,
                        showDivider = true,
                        onChange = { on ->
                            dataSaverOn = on
                            android.widget.Toast.makeText(
                                ctx,
                                if (on) "已开启省流量模式：不再预缓存整曲，搜索只查所选渠道" else "已关闭省流量模式",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    ListRow(
                        "聚合搜索源数量",
                        "$searchSrcCount 个源" + if (dataSaverOn) " · 省流量模式下仅查所选渠道" else " · 同时并行请求",
                        glyph = Glyph.SOURCE,
                        showDivider = false
                    ) { showSrcCount = true }
                }
            }
        }
        Section(title = "数据与存储") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    // 多端同步（局域网）：打开玻璃风格同步页，扫描附近设备并互传本机数据
                    ListRow("多端同步", "在局域网内与桌面端互传数据", glyph = Glyph.PHONE, showDivider = true) {
                        onOpenSub("lansync")
                    }
                    ListRow("缓存管理", cacheLabel, glyph = Glyph.CACHED, showDivider = true, onClick = { onOpenSub("cached") })
                    // V26（2026-09-27）：此处原为「假开关」——desc 写着「每周日 02:00」，但既无定时任务、
                    // 也不落盘（见 GlassPageScaffold.kt 对「假开关」的说明）。用户因此以为存在周期备份，
                    // 而实际只有冷启动那一次、且那次还可能静默失败。现改用真·持久化开关 PrefSwitchRow：
                    // ① 不再承诺不存在的「每周日 02:00」，如实说明「每次启动应用时核对并备份」；
                    // ② 键位与 BackupManager.autoBackup() 读取的完全一致（melodyflow_settings /
                    //    auto_backup_enabled），切换即落盘、重进页面读回真实值。
                    PrefSwitchRow(
                        title = "自动备份",
                        desc = "每次启动应用时核对并备份",
                        glyph = Glyph.CLOUD,
                        prefsName = "melodyflow_settings",
                        prefsKey = "auto_backup_enabled",
                        defaultOn = true,
                        showDivider = true
                    )
                    // V25-补：接 LocalScanService 真实扫描目录（默认 + 自定义可增删）
                    ListRow("扫描目录管理", "$scanDirCount 个目录", glyph = Glyph.DISK, showDivider = true) {
                        showScanDirs = true
                    }
                    SwitchRow("收藏反向同步", "从音乐平台回拉收藏", glyph = Glyph.HEART, initialOn = false, showDivider = false)
                }
            }
        }
        Section(title = "外观") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    ListRow("渐变背景预设", "星河低语", glyph = Glyph.STAR, showDivider = true, onClick = { onOpenSub("bg") })
                    ListRow("自定义背景图片", "未设置", glyph = Glyph.CACHED, showDivider = false, onClick = { onOpenSub("bg") })
                }
            }
        }
        Section(title = "音质与歌词") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    SwitchRow("全景声音效", "需耳机支持", glyph = Glyph.WAVE, initialOn = false, showDivider = true)
                    SwitchRow("歌词增强", "逐字高亮 · 翻译", glyph = Glyph.CACHED, initialOn = true, showDivider = true)
                    // V25-补：接 LyricOffsetManager 逐曲偏移（播放页实时同步）
                    ListRow("歌词时间轴微调", "$lyricOffsetMs ms", glyph = Glyph.CLOCK, showDivider = false) {
                        showLyricOffset = true
                    }
                }
            }
        }
        Section(title = "高级") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    // V25-补：下载线路为诚实说明（自动测速已内置于每次解析），不再假死
                    ListRow("下载线路选择", "自动 · 测速", glyph = Glyph.DOWNLOAD, showDivider = true) {
                        showDownloadRoute = true
                    }
                    SwitchRow("强制最高背景质量", "可能增加耗电", glyph = Glyph.STAR, initialOn = false, showDivider = true)
                    SwitchRow("悬浮歌词", "桌面歌词浮窗", glyph = Glyph.CACHED, initialOn = true, showDivider = true)
                    PrefSwitchRow("脱机模式", "仅播放已缓存", glyph = Glyph.SOURCE, prefsKey = "offline_mode", defaultOn = false, showDivider = true)
                    // V25-补：接 EggModeManager.applyLauncherIcon 真实桌面图标三选一
                    ListRow("自定义图标", iconLabel, glyph = Glyph.CACHED, showDivider = true) {
                        showIconPicker = true
                    }
                    // V25-补：宣传频次为诚实说明（内置低打扰策略），不再假死
                    ListRow("宣传提示频次", "低", glyph = Glyph.REPORT, showDivider = false) {
                        showPromoFreq = true
                    }
                }
            }
        }
        Section(title = "开发者工具") {
            val devCtx = androidx.compose.ui.platform.LocalContext.current
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    ListRow(
                        "功耗监视器",
                        "实时电流 / CPU 占用 / 温度",
                        glyph = Glyph.CHART,
                        showDivider = false
                    ) {
                        runCatching {
                            devCtx.startActivity(android.content.Intent(devCtx, com.melodyflow.app.ui.DeveloperToolsActivity::class.java))
                        }.onFailure {
                            android.widget.Toast.makeText(devCtx, "打开失败: ${it.message}", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        Section(title = "关于") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    ListRow("关于悠音流", "版本 ${com.melodyflow.app.BuildConfig.VERSION_NAME}", glyph = Glyph.REPORT, showDivider = true, onClick = { onOpenSub("about") })
                    ListRow("反馈加群", "QQ 群 $FEEDBACK_GROUP_NO", glyph = Glyph.HEART, showDivider = false, onClick = { onOpenSub("feedback") })
                }
            }
        }
        // V24：支持开发者——弹出微信收款码
        if (showSupportDev) {
            SupportDevDialog(onDismiss = { showSupportDev = false })
        }
        // V25-补：设置页全部弹窗（真实功能接线 / 诚实降级说明）
        if (showLoginPicker) {
            // V27-3：双平台登录入口（0=网易云 1=QQ 音乐）
            LoginPlatformPicker(
                onPick = { platform ->
                    showLoginPicker = false
                    val target = if (platform == 0) com.melodyflow.app.ui.NeteaseLoginActivity::class.java
                    else com.melodyflow.app.ui.QqLoginActivity::class.java
                    runCatching {
                        ctx.startActivity(android.content.Intent(ctx, target))
                    }.onFailure {
                        android.widget.Toast.makeText(ctx, "登录页打开失败: ${it.message}", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    loginTick++
                },
                onDismiss = { showLoginPicker = false }
            )
        }
        if (showSleepTimer) {
            SleepTimerDialog(
                currentDesc = sleepTimerDesc,
                onDescChanged = { sleepTimerDesc = it },
                onDismiss = { showSleepTimer = false }
            )
        }
        if (showMemorials) {
            MemorialDialog(
                onCountChanged = { memorialCount = it },
                onDismiss = { showMemorials = false }
            )
        }
        if (showScanDirs) {
            ScanDirDialog(
                onDismiss = { showScanDirs = false }
            )
        }
        if (showLyricOffset) {
            LyricOffsetDialog(
                onOffsetChanged = { lyricOffsetMs = it },
                onDismiss = { showLyricOffset = false }
            )
        }
        if (showDownloadRoute) {
            DownloadRouteDialog(onDismiss = { showDownloadRoute = false })
        }
        if (showIconPicker) {
            IconPickerDialog(
                onSelected = { iconLabel = it },
                onDismiss = { showIconPicker = false }
            )
        }
        if (showPromoFreq) {
            PromoFreqDialog(onDismiss = { showPromoFreq = false })
        }
        if (showSrcCount) {
            SourceCountDialog(
                current = searchSrcCount,
                onPicked = { n ->
                    com.melodyflow.app.util.DataSaver.setSourceCount(ctx, n)
                    searchSrcCount = n
                },
                onDismiss = { showSrcCount = false }
            )
        }
        if (showGlobalFont) {
            GlobalFontDialog(
                onChanged = { fontTick++; GlassGlobalFont.refresh() },
                onDismiss = { showGlobalFont = false }
            )
        }
        if (showLyricFont) {
            LyricsFontDialog(
                onChanged = { fontTick++ },
                onDismiss = { showLyricFont = false }
            )
        }
    }
}

/** 支持开发者：居中弹窗展示微信收款码（drawable/img_support_paycode.jpg） */
@Composable
private fun SupportDevDialog(onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("请开发者喝杯咖啡", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                Spacer(Modifier.height(5.dp))
                Text("微信扫码 · 金额随意 · 心意最重要", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub)
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .size(220.dp)
                        .background(GlassTokens.SurfaceSolid, RoundedCornerShape(GlassTokens.Radius.Block))
                        .clip(RoundedCornerShape(GlassTokens.Radius.Block)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.img_support_paycode),
                        contentDescription = "微信收款码",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
                Spacer(Modifier.height(16.dp))
                PillButton("谢谢开发者 · 关闭", ghost = true) { onDismiss() }
            }
        }
    }
}

// ============================================================
// V25-补：设置/关于页弹窗族（全部接真实现或诚实说明，杜绝「功能开发中」死按钮）
// ============================================================

/** 通用玻璃信息弹窗骨架：标题 + 可选副标题 + 内容 */
@Composable
private fun GlassInfoDialog(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    // 2026-09-28 修复「弹窗内容滑不动」（用户点名要系统排查的"冷门功能也滑不动"）：
    //   本骨架此前**没有滚动容器**，内容一旦高于对话框窗口就会被直接裁掉且无法滚动 ——
    //   最典型的受害者是「全局字体 / 歌词字体」：11 个字体族按每行 3 个排 = 4 行，
    //   再加预览区 + 字号档 + 颜色/字重，横屏可用高度仅约 400dp，末尾的字体与
    //   「完成」按钮就永远够不着。定时关闭 / 纪念日 / 扫描目录 / 歌词微调 / 源数量
    //   等弹窗同样受影响。
    //   在**骨架层**一处加「高度上限 + 垂直滚动」，全族弹窗一并生效（一处修补、全链生效）。
    // ⚠️ heightIn 必须排在 verticalScroll **之前**：先用上限钉住约束，滚动容器才知道自己
    //   最多能有多高；反过来写滚动容器会拿到窗口约束、上限不生效。
    // ⚠️ 不用 weight：本骨架不在 weight 作用域内，且 weight 与滚动流互斥（见抽屉修复）。
    val maxDialogH = (LocalConfiguration.current.screenHeightDp * 0.82f).dp
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxDialogH)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Text(title, fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                if (subtitle != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(subtitle, fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub)
                }
                Spacer(Modifier.height(12.dp))
                content()
            }
        }
    }
}

/**
 * 定时关闭：接 MusicService 真实睡眠定时（AlarmManager 准点触发 + 音量渐弱）。
 * 支持固定分钟与「歌曲结束后」两种模式，取消走 ACTION_CANCEL_SLEEP_TIMER。
 */
@Composable
private fun SleepTimerDialog(
    currentDesc: String,
    onDescChanged: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val active = currentDesc != "未开启"
    fun sendTimer(action: String, minutes: Int? = null, mode: String? = null) {
        runCatching {
            ctx.startService(
                Intent(ctx, com.melodyflow.app.service.MusicService::class.java).apply {
                    this.action = action
                    if (minutes != null) putExtra(com.melodyflow.app.service.MusicService.EXTRA_TIMER_MINUTES, minutes)
                    if (mode != null) putExtra(com.melodyflow.app.service.MusicService.EXTRA_TIMER_MODE, mode)
                }
            )
        }.onSuccess {
            val desc = when {
                minutes != null -> "${minutes} 分钟后关闭"
                mode == "end_of_song" -> "歌曲结束后关闭"
                else -> "未开启"
            }
            ctx.getSharedPreferences("glass_prefs", 0).edit().putString("sleep_timer_desc", desc).apply()
            onDescChanged(desc)
            android.widget.Toast.makeText(ctx, if (desc == "未开启") "已取消定时" else "已设置：$desc", android.widget.Toast.LENGTH_SHORT).show()
            onDismiss()
        }.onFailure {
            android.widget.Toast.makeText(ctx, "设置失败：${it.message}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    GlassInfoDialog(title = "定时关闭", subtitle = "到点后音量渐弱并暂停播放，后台也能准点生效", onDismiss = onDismiss) {
        if (active) {
            Text("当前：$currentDesc", fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Brand)
            Spacer(Modifier.height(10.dp))
        }
        listOf(15, 30, 60, 90).forEach { minutes ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${minutes} 分钟后", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink, modifier = Modifier.weight(1f))
                PillButton("开启") { sendTimer(com.melodyflow.app.service.MusicService.ACTION_SET_SLEEP_TIMER, minutes = minutes) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("歌曲结束后", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                Text("播完当前这首就停", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
            }
            PillButton("开启") { sendTimer(com.melodyflow.app.service.MusicService.ACTION_SET_SLEEP_TIMER, mode = "end_of_song") }
        }
        if (active) {
            Spacer(Modifier.height(6.dp))
            PillButton("取消定时", ghost = true) {
                sendTimer(com.melodyflow.app.service.MusicService.ACTION_CANCEL_SLEEP_TIMER)
            }
        }
    }
}

/** 个人纪念日：接 SpecialDateManager（当天首页问候语展示专属祝福），支持增删 */
@Composable
private fun MemorialDialog(
    onCountChanged: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(com.melodyflow.app.data.SpecialDateManager.getMemorials()) }
    var name by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    fun refresh() {
        items = com.melodyflow.app.data.SpecialDateManager.getMemorials()
        onCountChanged(items.size)
    }
    fun tryAdd() {
        val n = name.trim()
        val d = date.trim()
        when {
            n.isEmpty() -> err = "请填写纪念日名称"
            !Regex("^\\d{2}-\\d{2}$").matches(d) -> err = "日期格式应为 09-01"
            d.substring(0, 2).toIntOrNull() !in 1..12 || d.substring(3, 5).toIntOrNull() !in 1..31 -> err = "月/日超出范围"
            else -> {
                com.melodyflow.app.data.SpecialDateManager.addMemorial(com.melodyflow.app.data.SpecialDateManager.Memorial(n, d))
                name = ""; date = ""; err = null
                refresh()
                android.widget.Toast.makeText(ctx, "已添加纪念日", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    GlassInfoDialog(title = "个人纪念日", subtitle = "纪念日当天首页问候语会展示专属祝福", onDismiss = onDismiss) {
        if (items.isEmpty()) {
            Text("暂无纪念日 · 添加一个值得记住的日子吧", fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub)
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp).verticalScroll(rememberScrollState())
            ) {
                items.forEachIndexed { i, m ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(m.name, fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                            Text(m.date, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
                        }
                        PillButton("删除", ghost = true) {
                            com.melodyflow.app.data.SpecialDateManager.removeMemorial(i)
                            refresh()
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        GlassInputField(value = name, onValueChange = { name = it }, placeholder = "纪念日名称（如：恋爱纪念日）")
        Spacer(Modifier.height(8.dp))
        GlassInputField(value = date, onValueChange = { date = it }, placeholder = "日期 · 格式 09-01")
        if (err != null) {
            Spacer(Modifier.height(6.dp))
            Text(err ?: "", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.DangerSoft)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("添加纪念日") { tryAdd() }
            PillButton("完成", ghost = true) { onDismiss() }
        }
    }
}

/** 扫描目录管理：接 LocalScanService（默认目录只读 + 自定义目录增删，与本地音乐扫描同源） */
@Composable
private fun ScanDirDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val svc = remember { com.melodyflow.app.data.LocalScanService.getInstance(ctx) }
    val scanPrefs = remember { ctx.getSharedPreferences("melodyflow_settings", 0) }
    var defaults by remember { mutableStateOf<List<File>>(emptyList()) }
    var customs by remember { mutableStateOf<List<File>>(emptyList()) }
    var newPath by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    fun refresh() {
        scope.launch {
            withContext(Dispatchers.IO) {
                defaults = svc.getDefaultScanDirectories()
                customs = svc.getCustomScanDirectories()
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { refresh(); onDispose { } }
    GlassInfoDialog(title = "扫描目录管理", subtitle = "默认目录自动扫描本地音乐，自定义目录可添加/移除", onDismiss = onDismiss) {
        Text("系统默认（不可移除）", fontSize = GlassTokens.Type.Caption.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.InkSub)
        Spacer(Modifier.height(6.dp))
        defaults.forEach { d ->
            Text("· ${d.absolutePath}", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
        }
        Spacer(Modifier.height(10.dp))
        Text("自定义目录", fontSize = GlassTokens.Type.Caption.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.InkSub)
        Spacer(Modifier.height(6.dp))
        if (customs.isEmpty()) {
            Text("暂无自定义目录", fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub)
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).verticalScroll(rememberScrollState())
            ) {
                customs.forEach { f ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            f.absolutePath,
                            fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        PillButton("移除", ghost = true) {
                            scanPrefs.edit().remove("scan_directories").putStringSet(
                                "scan_directories",
                                scanPrefs.getStringSet("scan_directories", emptySet())?.minus(f.absolutePath)
                            ).apply()
                            refresh()
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        GlassInputField(value = newPath, onValueChange = { newPath = it }, placeholder = "完整目录路径，如 /storage/emulated/0/Music")
        if (err != null) {
            Spacer(Modifier.height(6.dp))
            Text(err ?: "", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.DangerSoft)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("添加目录") {
                val p = newPath.trim()
                val dir = File(p)
                when {
                    p.isEmpty() -> err = "请填写目录路径"
                    !dir.exists() || !dir.isDirectory -> err = "该路径不存在或不是目录"
                    else -> {
                        err = null; newPath = ""
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                scanPrefs.edit().remove("scan_directories").putStringSet(
                                    "scan_directories",
                                    scanPrefs.getStringSet("scan_directories", emptySet())?.plus(p)
                                ).apply()
                            }
                            refresh()
                            android.widget.Toast.makeText(ctx, "已添加扫描目录", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            PillButton("完成", ghost = true) { onDismiss() }
        }
    }
}

/** 歌词时间轴微调：接 LyricOffsetManager 逐曲偏移，广播实时同步播放页 */
@Composable
private fun LyricOffsetDialog(
    onOffsetChanged: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val songId = remember { com.melodyflow.app.util.LyricOffsetManager.getCurrentSongId(ctx) }
    var offset by remember {
        mutableStateOf(if (songId == null) 0L else com.melodyflow.app.util.LyricOffsetManager.getOffset(ctx, songId))
    }
    fun apply(newOffset: Long) {
        val sid = songId ?: return
        offset = newOffset
        com.melodyflow.app.util.LyricOffsetManager.setOffset(ctx, sid, newOffset)
        onOffsetChanged(newOffset)
        runCatching {
            ctx.sendBroadcast(
                Intent(com.melodyflow.app.util.LyricOffsetManager.ACTION_LYRIC_OFFSET_CHANGED).apply {
                    putExtra(com.melodyflow.app.util.LyricOffsetManager.EXTRA_OFFSET_MS, newOffset)
                    putExtra(com.melodyflow.app.util.LyricOffsetManager.EXTRA_SONG_ID, sid)
                }
            )
        }
    }
    GlassInfoDialog(title = "歌词时间轴微调", subtitle = "针对当前播放的歌曲逐曲生效，播放页实时同步", onDismiss = onDismiss) {
        if (songId == null) {
            Text("暂无正在播放的歌曲 · 播放一首歌后再来微调", fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub)
        } else {
            Text("当前偏移：${offset} ms", fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Brand)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("-100ms", ghost = true) { apply(offset - 100) }
                PillButton("+100ms", ghost = true) { apply(offset + 100) }
                PillButton("重置") { apply(0L) }
            }
            Spacer(Modifier.height(10.dp))
            Text("歌词比音乐快就调负数，慢就调正数。", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.Ink3)
        }
        Spacer(Modifier.height(12.dp))
        PillButton("完成", ghost = true) { onDismiss() }
    }
}

/** 下载线路：诚实说明——自动测速已内置于每次解析链，不做假开关 */
@Composable
private fun DownloadRouteDialog(onDismiss: () -> Unit) {
    val dctx = LocalContext.current
    val saverOn = com.melodyflow.app.util.DataSaver.isOn(dctx)
    GlassInfoDialog(title = "下载线路选择", onDismiss = onDismiss) {
        if (saverOn) {
            Text(
                "⛔ 省流量模式下不可用",
                fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Warning
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "线路测速会为同一首歌的多个镜像各发一轮探测请求，省流量模式下已停用。" +
                    "请到「设置 → 流量与网络」关闭省流量模式后再试。",
                fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub, lineHeight = GlassTokens.Leading.Desc
            )
            Spacer(Modifier.height(12.dp))
            PillButton("知道了") { onDismiss() }
            return@GlassInfoDialog
        }
        Text(
            "当前为「自动」线路：每次播放或下载时，会按音源的多个镜像实时测速，自动选用最快的完整曲线路，无需手动指定。",
            fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink, lineHeight = GlassTokens.Leading.Body
        )
        Spacer(Modifier.height(8.dp))
        Text("手动选线功能将在后续版本提供。", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
        Spacer(Modifier.height(12.dp))
        PillButton("知道了") { onDismiss() }
    }
}

/** 宣传提示频次：诚实说明——内置低打扰策略，不做假开关 */
@Composable
private fun PromoFreqDialog(onDismiss: () -> Unit) {
    GlassInfoDialog(title = "宣传提示频次", onDismiss = onDismiss) {
        Text(
            "当前打扰级别为「低」：宣传横幅仅在版本重大更新时出现，日常使用不会频繁打扰。",
            fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink, lineHeight = GlassTokens.Leading.Body
        )
        Spacer(Modifier.height(8.dp))
        Text("自定义频次将在后续版本提供。", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
        Spacer(Modifier.height(12.dp))
        PillButton("知道了") { onDismiss() }
    }
}

// ==================================================================
// 2026-09-26 字体拆分：全局字体 / 歌词字体 两个独立设置弹窗
// ==================================================================

/** 以自身字体渲染的字体 chip —— 用户诉求里的「附上例子」，一眼看出字形差异。 */
@Composable
private fun FontChip(
    label: String,
    typeface: android.graphics.Typeface,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .padding(end = 8.dp, bottom = 8.dp)
            .background(
                if (selected) GlassTokens.Brand else GlassTokens.OnBrandVeil,
                RoundedCornerShape(GlassTokens.Radius.Chip)
            )
            .pressClick { onClick() }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            fontWeight = FontWeight.W600,
            color = if (selected) GlassTokens.OnBrand else GlassTokens.Ink,
            fontFamily = androidx.compose.ui.text.font.FontFamily(typeface)
        )
    }
}

/** 普通选项 chip（字号 / 颜色 / 字重）。[dotColor] 非 0 时在文字前画一个色点。 */
@Composable
private fun OptionChip(label: String, selected: Boolean, dotColor: Int = 0, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(end = 8.dp, bottom = 8.dp)
            .background(
                if (selected) GlassTokens.Brand else GlassTokens.OnBrandVeil,
                RoundedCornerShape(GlassTokens.Radius.Chip)
            )
            .pressClick { onClick() }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dotColor != 0) {
                Box(
                    Modifier
                        .size(12.dp)
                        .background(Color(dotColor), RoundedCornerShape(50))
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                label,
                fontSize = 14.sp,
                fontWeight = FontWeight.W600,
                color = if (selected) GlassTokens.OnBrand else GlassTokens.Ink
            )
        }
    }
}

/** 字体族选择区块（每行 3 枚，避免超宽溢出）。 */
@Composable
private fun FontFamilyPicker(selectedKey: String, onPick: (String) -> Unit) {
    com.melodyflow.app.util.LyricStyleManager.FONTS.chunked(3).forEach { rowFonts ->
        Row(Modifier.fillMaxWidth()) {
            rowFonts.forEach { font ->
                FontChip(
                    label = font.label,
                    typeface = runCatching { font.loader() }.getOrDefault(android.graphics.Typeface.DEFAULT),
                    selected = font.key == selectedKey
                ) { onPick(font.key) }
            }
        }
    }
}

/**
 * 全局字体弹窗：字体族 + 全局字号。
 * 预览区靠着色器外的 LocalDensity 缩放自动跟随——改字号后预览「立刻」变大变小，不用等确认。
 */
@Composable
private fun GlobalFontDialog(onChanged: () -> Unit, onDismiss: () -> Unit) {
    val lsm = com.melodyflow.app.util.LyricStyleManager
    var familyKey by remember { mutableStateOf(lsm.getGlobalFamily()) }
    var scale by remember { mutableStateOf(lsm.getGlobalScale()) }

    GlassInfoDialog(
        title = "全局字体",
        subtitle = "作用于整个 App 的文字（主页 / 搜索 / 设置 / 播放页）。歌词请到「歌词字体」单独设置",
        onDismiss = onDismiss
    ) {
        // ---- 预览示例：三档字号同屏，直观回答"最小的字显示有多大" ----
        Column(
            Modifier
                .fillMaxWidth()
                .background(GlassTokens.OnBrandVeil, RoundedCornerShape(GlassTokens.Radius.Card))
                .padding(12.dp)
        ) {
            Text("最小字号 · 11sp（最容易被忽略的一档）", fontSize = 11.sp, color = GlassTokens.InkSub)
            Spacer(Modifier.height(5.dp))
            Text("正文示例 · 15sp · 悠音流", fontSize = 15.sp, color = GlassTokens.Ink)
            Spacer(Modifier.height(5.dp))
            Text("标题示例 · 22sp", fontSize = 22.sp, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
            Spacer(Modifier.height(7.dp))
            Text("↑ 预览会随下方「全局字号」实时缩放", fontSize = 10.sp, color = GlassTokens.Ink3)
        }
        Spacer(Modifier.height(12.dp))

        Text("全局字号", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf(0.85f, 1.0f, 1.15f, 1.30f).forEach { v ->
                OptionChip("${(v * 100).toInt()}%", kotlin.math.abs(scale - v) < 0.001f) {
                    scale = v
                    lsm.setGlobalScale(v)
                    onChanged()
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        Text("字体族", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
        Spacer(Modifier.height(6.dp))
        FontFamilyPicker(familyKey) { key ->
            familyKey = key
            lsm.setGlobalFamily(key)
            onChanged()
        }
        Spacer(Modifier.height(6.dp))
        PillButton("完成") { onDismiss() }
    }
}

/** 歌词字体弹窗：字体族 + 字号 + 颜色 + 显示形式（字重），全部只作用于播放页歌词。 */
@Composable
private fun LyricsFontDialog(onChanged: () -> Unit, onDismiss: () -> Unit) {
    val lsm = com.melodyflow.app.util.LyricStyleManager
    var familyKey by remember { mutableStateOf(lsm.getLyricFamily()) }
    var scale by remember { mutableStateOf(lsm.getScale()) }
    var color by remember { mutableStateOf(lsm.getLyricColor()) }
    var weight by remember { mutableStateOf(lsm.getLyricWeight()) }
    val typeface = remember(familyKey) {
        lsm.FONTS.firstOrNull { it.key == familyKey }?.let { runCatching { it.loader() }.getOrNull() }
            ?: android.graphics.Typeface.DEFAULT
    }

    GlassInfoDialog(
        title = "歌词字体",
        subtitle = "只改播放页的歌词，不影响 App 其它文字",
        onDismiss = onDismiss
    ) {
        // ---- 歌词预览：深底 + 当前字体/字号/颜色/字重，所见即所得 ----
        Column(
            Modifier
                .fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color(0xFF12101A), RoundedCornerShape(GlassTokens.Radius.Card))
                .padding(14.dp)
        ) {
            Text(
                "上一句歌词",
                fontSize = (13 * scale).sp,
                color = if (color != 0) Color(color).copy(alpha = 0.35f) else GlassTokens.Ink3,
                fontFamily = androidx.compose.ui.text.font.FontFamily(typeface)
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "就算世界与我为敌",
                fontSize = (20 * scale).sp,
                fontWeight = if (weight == 1) FontWeight.W800 else FontWeight.W400,
                color = if (color != 0) Color(color) else GlassTokens.Ink,
                fontFamily = androidx.compose.ui.text.font.FontFamily(typeface)
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "下一句歌词",
                fontSize = (13 * scale).sp,
                color = if (color != 0) Color(color).copy(alpha = 0.35f) else GlassTokens.Ink3,
                fontFamily = androidx.compose.ui.text.font.FontFamily(typeface)
            )
        }
        Spacer(Modifier.height(12.dp))

        Text("字号", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf(0.8f, 1.0f, 1.3f, 1.6f, 2.0f).forEach { v ->
                OptionChip("${(v * 100).toInt()}%", kotlin.math.abs(scale - v) < 0.001f) {
                    scale = v
                    lsm.setScale(v)
                    onChanged()
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        Text("颜色", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
        Spacer(Modifier.height(2.dp))
        Text(
            "「跟随封面」= 按当前封面自动取色（原行为）；指定颜色可解决紫底紫字看不清",
            fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub
        )
        Spacer(Modifier.height(6.dp))
        lsm.LYRIC_COLORS.chunked(3).forEach { rowColors ->
            Row(Modifier.fillMaxWidth()) {
                rowColors.forEach { (label, value, dot) ->
                    OptionChip(label, color == value, dotColor = dot) {
                        color = value
                        lsm.setLyricColor(value)
                        onChanged()
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        Text("显示形式", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            lsm.LYRIC_WEIGHTS.forEach { (label, value) ->
                OptionChip(label, weight == value) {
                    weight = value
                    lsm.setLyricWeight(value)
                    onChanged()
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        Text("字体族", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
        Spacer(Modifier.height(6.dp))
        FontFamilyPicker(familyKey) { key ->
            familyKey = key
            lsm.setLyricFamily(key)
            onChanged()
        }
        Spacer(Modifier.height(6.dp))
        PillButton("完成") { onDismiss() }
    }
}

/** 聚合搜索：一次性并行请求几个源（2026-09-26）。原实现固定 6 源齐发，是流量的第二大头。 */
@Composable
private fun SourceCountDialog(
    current: Int,
    onPicked: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    GlassInfoDialog(
        title = "聚合搜索源数量",
        subtitle = "搜索「聚合全部」时同时并行请求的渠道数；越大越全、也越费流量",
        onDismiss = onDismiss
    ) {
        com.melodyflow.app.util.DataSaver.SOURCE_COUNT_OPTIONS.forEach { n ->
            val label = when (n) {
                1 -> "1 个源 · 最省流量"
                6 -> "6 个源 · 最全（网易云/QQ/酷狗/酷我/咪咕/B站）"
                else -> "$n 个源"
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        label,
                        fontSize = GlassTokens.Type.Title3.fontSize,
                        fontWeight = FontWeight.W700,
                        color = if (n == current) GlassTokens.Brand else GlassTokens.Ink
                    )
                }
                if (n == current) {
                    Text("当前", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.Brand)
                } else {
                    PillButton("使用") { onPicked(n) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "提示：开启「省流量模式」后，即使这里是 6 个源，也会退化为只查你点选的单个渠道。",
            fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub
        )
        Spacer(Modifier.height(12.dp))
        PillButton("完成") { onDismiss() }
    }
}

/** 自定义图标：接 EggModeManager.applyLauncherIcon 真实桌面图标三选一（activity-alias） */
@Composable
private fun IconPickerDialog(
    onSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val options = listOf(
        Triple("默认图标", "default", "悠音流标准桌面图标"),
        Triple("喵娘图标", "calabiyau", "卡拉彼丘彩蛋 · 猫娘配色"),
        Triple("鸣潮图标", "wuwa", "鸣潮彩蛋 · 今州配色")
    )
    GlassInfoDialog(title = "自定义图标", subtitle = "切换桌面启动器图标，桌面刷新可能需要几秒", onDismiss = onDismiss) {
        options.forEachIndexed { idx, (label, key, desc) ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
                    Text(desc, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
                }
                PillButton("使用") {
                    val mode = when (key) {
                        "calabiyau" -> com.melodyflow.app.util.EggModeManager.EggMode.CALABIYAU
                        "wuwa" -> com.melodyflow.app.util.EggModeManager.EggMode.WUWA
                        else -> com.melodyflow.app.util.EggModeManager.EggMode.NONE
                    }
                    runCatching {
                        com.melodyflow.app.util.EggModeManager.applyLauncherIcon(ctx, mode)
                        ctx.getSharedPreferences("glass_prefs", 0).edit().putString("custom_icon", key).apply()
                        android.widget.Toast.makeText(ctx, "已切换为$label", android.widget.Toast.LENGTH_SHORT).show()
                        onSelected(label)
                        onDismiss()
                    }.onFailure {
                        android.widget.Toast.makeText(ctx, "切换失败：${it.message}", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            if (idx != options.lastIndex) {
                Spacer(
                    Modifier.fillMaxWidth().height(1.dp)
                        .background(GlassTokens.Divider)
                )
            }
        }
    }
}

/** 更新日志：单一真源 Changelog.LATEST_RELEASE，可滚动查看（V26：加宽放大，不再窄条） */
@Composable
private fun ChangelogDialog(onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth(0.94f)) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text("更新日志", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())
                ) {
                    Text(
                        com.melodyflow.app.Changelog.LATEST_RELEASE,
                        fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink, lineHeight = GlassTokens.Leading.BodyLoose
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    PillButton("关闭", ghost = true) { onDismiss() }
                }
            }
        }
    }
}

/** 隐私政策：按应用真实数据行为撰写（本地优先、无自有统计 SDK） */
@Composable
private fun PrivacyPolicyDialog(onDismiss: () -> Unit) {
    GlassInfoDialog(title = "隐私政策", onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState())
        ) {
            Text(
                "生效日期：2026-09-12\n\n" +
                "一、我们收集什么\n" +
                "悠音流是一款本地优先的音乐播放器，不搭载任何自有统计或广告 SDK：\n" +
                "1. 播放数据（收藏、歌单、历史、缓存）仅保存在你的设备本地数据库与缓存目录中；\n" +
                "2. 账号登录（网易云 / QQ 音乐）使用对应平台官方授权，登录凭证仅保存在本机，不会上传到开发者的任何服务器；\n" +
                "3. 听歌识曲仅在你主动使用时上传约 10 秒音频指纹至 ACRCloud 官方接口用于匹配，识别完成即丢弃；\n" +
                "4. 播放与搜索请求直接发往对应音乐平台的公开接口，开发者不经手、不存储。\n\n" +
                "二、数据的使用\n" +
                "所有数据仅用于在本地提供播放、歌单、推荐与备份功能，不做用户画像，不做广告推送。\n\n" +
                "三、数据的删除\n" +
                "卸载应用即删除全部本地数据；你也可以在 设置 → 数据与存储 中手动清理缓存。\n\n" +
                "四、未成年人保护\n" +
                "本应用不面向未成年人收集任何信息。\n\n" +
                "五、联系方式\n" +
                "如对隐私政策有疑问，欢迎加入官方 QQ 群 $FEEDBACK_GROUP_NO 反馈。",
                fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Ink, lineHeight = GlassTokens.Leading.Desc
            )
        }
        Spacer(Modifier.height(12.dp))
        PillButton("知道了") { onDismiss() }
    }
}

/** 用户协议：按应用真实使用边界撰写 */
@Composable
private fun UserAgreementDialog(onDismiss: () -> Unit) {
    GlassInfoDialog(title = "用户协议", onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState())
        ) {
            Text(
                "生效日期：2026-09-12\n\n" +
                "一、授权范围\n" +
                "本应用按「现状」提供，供个人学习与音乐欣赏使用。你可以免费使用、转发安装包，但不得用于商业用途或二次收费。\n\n" +
                "二、内容版权\n" +
                "应用内歌曲内容均来自第三方音乐平台的公开接口，版权归原平台及权利人所有。请在支持正版的前提下使用本应用；如涉及版权问题，请联系对应平台或通过反馈群告知。\n\n" +
                "三、第三方服务\n" +
                "播放、登录、识别等功能依赖第三方平台的可用性，平台接口调整可能导致部分功能暂时不可用，开发者会尽力跟进修复，但不对此承担赔偿责任。\n\n" +
                "四、免责声明\n" +
                "因设备环境、系统限制或第三方服务变更导致的数据丢失、功能异常，开发者不承担由此产生的直接或间接损失。请重要歌单定期使用内置备份功能。\n\n" +
                "五、条款变更\n" +
                "条款如有重大变更，将随版本更新公告。继续使用即视为接受更新后的条款。",
                fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Ink, lineHeight = GlassTokens.Leading.Desc
            )
        }
        Spacer(Modifier.height(12.dp))
        PillButton("知道了") { onDismiss() }
    }
}

// ============================================================
// 关于
// ============================================================
@Composable
fun GlassAboutScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenSub: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    // V25-补：更新日志 / 隐私政策 / 用户协议弹窗（真实内容，替代死按钮）
    var showChangelog by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showAgreement by remember { mutableStateOf(false) }
    PageScaffold(title = "关于", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                GlyphIcon(glyph = Glyph.STAR, tint = GlassTokens.Brand, size = 62.dp, corner = 22.dp, iconSize = 34.dp)
                Spacer(Modifier.height(12.dp))
                Text("悠音流 MelodyFlow", fontSize = GlassTokens.Type.Title1.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                Spacer(Modifier.height(5.dp))
                Text("版本 ${com.melodyflow.app.BuildConfig.VERSION_NAME} · Build ${com.melodyflow.app.BuildConfig.VERSION_CODE}", fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub)
                Spacer(Modifier.height(3.dp))
                Text("2026 年 9 月 7 日", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.Ink3)
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                ListRow("检查更新", "已是最新版本", showDivider = true) {
                    android.widget.Toast.makeText(ctx, "已是最新版本", android.widget.Toast.LENGTH_SHORT).show()
                }
                ListRow("开源致谢", "24 个开源项目", showDivider = true, onClick = { onOpenSub("credits") })
                // V25-补：弹出真实更新日志（单一真源 Changelog.LATEST_RELEASE）
                ListRow("更新日志", "v${com.melodyflow.app.BuildConfig.VERSION_NAME} 新特性", showDivider = true) {
                    showChangelog = true
                }
                ListRow("隐私政策", showDivider = true) {
                    showPrivacy = true
                }
                ListRow("用户协议", showDivider = true) {
                    showAgreement = true
                }
                ListRow("反馈加群", showDivider = false, onClick = { onOpenSub("feedback") })
            }
        }
        // V25-补：关于页弹窗
        if (showChangelog) {
            ChangelogDialog(onDismiss = { showChangelog = false })
        }
        if (showPrivacy) {
            PrivacyPolicyDialog(onDismiss = { showPrivacy = false })
        }
        if (showAgreement) {
            UserAgreementDialog(onDismiss = { showAgreement = false })
        }
    }
}

// ============================================================
// 反馈加群
// ============================================================
@Composable
fun GlassFeedbackScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val ctx = LocalContext.current
    PageScaffold(title = "反馈加群", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("加入官方反馈群", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                Spacer(Modifier.height(5.dp))
                Text("提需求、报问题、抢先体验新版本", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub)
                Spacer(Modifier.height(16.dp))
                // V24：马赛克棋盘占位换成真实 QQ 群二维码（drawable/img_feedback_qrcode.jpg）
                Box(
                    Modifier
                        .size(150.dp)
                        .background(GlassTokens.SurfaceSolid, RoundedCornerShape(GlassTokens.Radius.Block))
                        .clip(RoundedCornerShape(GlassTokens.Radius.Block)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.img_feedback_qrcode),
                        contentDescription = "QQ 群二维码",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("1070171969", fontSize = GlassTokens.Type.Title1.fontSize, fontWeight = FontWeight.W800, letterSpacing = GlassTokens.Tracking.Display, color = GlassTokens.Ink)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    // V24：两个按钮原来都是无 onClick 的死区，接上真实行为
                    PillButton("复制群号") {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("qq_group", "1070171969"))
                        android.widget.Toast.makeText(ctx, "群号已复制：1070171969", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    PillButton("打开链接加入", ghost = true) {
                        runCatching {
                            ctx.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(FEEDBACK_JOIN_URL))
                            )
                        }.onFailure {
                            android.widget.Toast.makeText(ctx, "未找到可打开的浏览器", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        Text(
            "或截图后扫码加入",
            fontSize = GlassTokens.Type.Caption.fontSize,
            color = GlassTokens.InkSub,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        )
    }
}

/** 反馈群入群链接（与二维码同源；设置页「反馈加群」亦使用） */
internal const val FEEDBACK_JOIN_URL = "https://qm.qq.com/q/eDv9IMrsI2"
internal const val FEEDBACK_GROUP_NO = "1070171969"

// ============================================================
// 多端同步（局域网）：玻璃风格，替代旧 XML DeviceSyncActivity
// ============================================================
@Composable
fun GlassLansyncScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mgr = remember { LanSyncManager(ctx.applicationContext) }
    var devices by remember { mutableStateOf<List<LanSyncManager.Device>>(emptyList()) }
    var syncingId by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<LanSyncManager.Device?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }

    // 进入即请求局域网发现权限，授权后才开始扫描；离开停止接收服务
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) {
            mgr.startScan()
        } else {
            toast = "未授予局域网发现权限，无法搜索附近设备"
        }
    }
    DisposableEffect(Unit) {
        mgr.onDeviceFound = { d ->
            devices = devices.toMutableList().apply {
                val i = indexOfFirst { it.id == d.id }
                if (i >= 0) set(i, d) else add(d)
            }
        }
        // Android 13+ 用 NEARBY_WIFI_DEVICES；Android 10~12 用位置权限（系统把局域网发现与之绑定）
        val need = if (Build.VERSION.SDK_INT >= 33) {
            "android.permission.NEARBY_WIFI_DEVICES"
        } else {
            "android.permission.ACCESS_FINE_LOCATION"
        }
        val granted = ContextCompat.checkSelfPermission(ctx, need) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) mgr.startScan() else permLauncher.launch(arrayOf(need))
        onDispose {
            mgr.stopScan()
            mgr.destroy()
        }
    }

    // 每 2s 刷新列表（剔除过期设备），onDeviceFound 即时生效
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            devices = mgr.getDevices()
        }
    }

    // toast 主线程安全展示
    LaunchedEffect(toast) {
        toast?.let {
            android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show()
            toast = null
        }
    }

    // 发送到指定设备的确认框
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { pending = null },
            confirmButton = {
                PillButton("发送") {
                    val d = pending!!
                    pending = null
                    syncingId = d.id
                    scope.launch {
                        try {
                            val payload = mgr.buildPushPayload()
                            mgr.pushTo(d, payload) { res ->
                                scope.launch(Dispatchers.Main) {
                                    syncingId = null
                                    toast = if (res?.optBoolean("ok", false) == true) {
                                        "已发送给 ${d.name}"
                                    } else {
                                        "发送失败：${res?.optString("error") ?: "网络不可达"}"
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            syncingId = null
                            toast = "发送失败：${e.message}"
                        }
                    }
                }
            },
            dismissButton = { PillButton("取消", ghost = true) { pending = null } },
            title = { Text("发送到 ${pending!!.name}？", color = GlassTokens.Ink, fontWeight = FontWeight.W800) },
            text = {
                Text(
                    "将把本机的「我喜欢的歌曲 / 播放历史 / 网易云 Cookie / QQ音乐 Cookie」发送到 ${pending!!.name}（${pending!!.ip}）。",
                    color = GlassTokens.InkSub, fontSize = GlassTokens.Type.Body.fontSize, lineHeight = GlassTokens.Leading.Body
                )
            }
        )
    }

    PageScaffold(title = "多端同步", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("局域网内与桌面端互传数据", fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Brand)
                Spacer(Modifier.height(6.dp))
                Text(
                    "手机与电脑需连同一 Wi-Fi。进入本页即自动扫描附近设备；点设备即可把本机数据推送到对方。对方也可扫描本机并推送（接收服务随本页开启）。",
                    fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub, lineHeight = GlassTokens.Leading.Desc
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (devices.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("未发现设备", fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                    Spacer(Modifier.height(6.dp))
                    Text("确认桌面端已运行，且手机与电脑在同一局域网。", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.InkSub, lineHeight = GlassTokens.Leading.Desc)
                }
            }
        } else {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    devices.forEachIndexed { idx, d ->
                        val typeLabel = if (d.type == "desktop") "桌面端" else "手机"
                        ListRow(
                            title = d.name,
                            desc = "${d.ip} · $typeLabel",
                            glyph = Glyph.PHONE,
                            showDivider = idx != devices.lastIndex,
                            trailingText = if (syncingId == d.id) "发送中…" else "发送"
                        ) { if (syncingId == null) pending = d }
                    }
                }
            }
        }
    }
}

// ============================================================
// 鸣谢
// ============================================================
@Composable
fun GlassCreditsScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val items = listOf(
        "ExoPlayer / Media3" to "Apache 2.0 · 播放内核",
        "OkHttp" to "Apache 2.0 · 网络请求",
        "Glide" to "BSD · 图片加载",
        "Room" to "Apache 2.0 · 本地数据库",
        "Kotlin Coroutines" to "Apache 2.0 · 异步",
        "Gson" to "Apache 2.0 · 序列化",
        "lx-music-source" to "开源音源生态",
        "NASA SVS" to "公有领域 · 极光视频素材"
    )
    PageScaffold(title = "鸣谢", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        Text(
            "悠音流站在这些开源项目的肩膀上",
            fontSize = GlassTokens.Type.Caption.fontSize,
            color = GlassTokens.Brand,
            fontWeight = FontWeight.W600,
            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
        )
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                items.forEachIndexed { i, (name, desc) ->
                    ListRow(name, desc, showDivider = i != items.lastIndex) { }
                }
            }
        }
    }
}

// ============================================================
// 歌曲详情
// ============================================================
@Composable
fun GlassSongDetailScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    PageScaffold(title = "歌曲详情", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CoveredCover(modifier = Modifier.size(180.dp), corner = 26.dp, colors = coverColors(2))
                Spacer(Modifier.height(14.dp))
                Text("夜空中最亮的星", fontSize = GlassTokens.Type.Title1.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                Spacer(Modifier.height(5.dp))
                Text("逃跑计划 · 世界", fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.InkSub)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    PillButton("播放")
                    PillButton("收藏", ghost = true)
                    PillButton("更多", ghost = true)
                }
            }
        }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                ListRow("音质", "标准 320kbps", showDivider = true)
                ListRow("音源", "开放音源 A", showDivider = true)
                ListRow("添加到歌单", showDivider = true)
                ListRow("查看歌词", showDivider = true)
                ListRow("设为铃声", showDivider = false)
            }
        }
    }
}

// 小工具：1dp 分隔线
@Composable
private fun Divider(modifier: Modifier = Modifier) {
    Spacer(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(GlassTokens.Divider)
    )
}

// ============================================================
// 左侧玻璃抽屉（对应原型左侧导航）
// ============================================================
/**
 * 左侧玻璃抽屉。
 *
 * 三条硬性观感要求（真机验收反馈逐条对应）：
 * 1. **遮罩必须真的挡住主页**：alpha 0.38 且随开合淡入，不再是一层可有可无的薄纱。
 * 2. **面板不得与主页文字重叠**：面板走 [GlassPanel]（40px 模糊底 + 0.72 白体色），
 *    主页内容被压成柔和背景，面板内文字 100% 可读。
 * 3. **必须有过渡**：progress 统一驱动 遮罩淡入 / 面板滑入 / 条目 stagger 入场；
 *    关闭时反向播放，播完（progress→0）才真正移除，杜绝硬切。
 *
 * 2026-09-13 横屏批次：新增 [fromEnd] —— 横屏时抽屉从**右侧**滑入（用户口径
 * 「侧边栏放在右侧」，与左 Tab 竖栏异侧），条目 stagger 方向同步镜像。
 */
@Composable
fun GlassDrawer(
    open: Boolean,
    onClose: () -> Unit,
    onOpenSub: (String) -> Unit,
    fromEnd: Boolean = false
) {
    val progress by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(durationMillis = MfMotion.D_DRAWER, easing = FastOutSlowInEasing),
        label = "drawerProgress"
    )
    // 完全关闭后不再渲染：省一层合成，也避免残留透明层继续拦截主页点击
    if (progress <= 0.001f && !open) return
    android.util.Log.d("DrawerDBG", "GlassDrawer composes open=$open progress=$progress")

    val config = LocalConfiguration.current
    val density = LocalDensity.current
    // 【验收口径】面板宽度 = 屏幕宽度的 1/2。
    // 曾经是 0.82f，配合主页退让后几乎把主页整页推出屏幕，可读性极差。
    // 面板比可视宽度多出一份圆角尺寸，整体左移让左侧圆角落到屏幕外、只保留右侧圆角。
    val cornerDp = 24.dp
    // 横屏批次：竖屏取屏宽 1/2；横屏屏宽过大，改取固定 336dp（与定稿原型一致）且不超屏宽 40%
    val drawerWidthDp = if (fromEnd) {
        (config.screenWidthDp * 0.40f).dp.coerceAtMost(336.dp)
    } else {
        (config.screenWidthDp * 0.50f).dp
    }
    val drawerWidthPx: Float = remember(config, density) {
        with(density) { drawerWidthDp.toPx() }
    }
    val cornerPx: Float = remember(density) {
        with(density) { cornerDp.toPx() }
    }

    Box(Modifier.fillMaxSize()) {
        // ① 遮罩：随 progress 淡入；点击任意处关闭
        Box(
            Modifier
                .fillMaxSize()
                .background(GlassTokens.Scrim.copy(alpha = 0.38f * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClose() }
        )

        // ② 面板：progress 0→1 时从屏外滑入（fromEnd=false 左侧滑入 / fromEnd=true 右侧滑入）
        Box(
            Modifier
                .align(if (fromEnd) Alignment.CenterEnd else Alignment.CenterStart)
                .fillMaxHeight()
                .requiredWidth(drawerWidthDp + cornerDp)
                .offset {
                    // 关闭态整体移出屏外，打开态归零；再恒定偏移一个圆角量，
                    // 让"藏进屏幕外"那侧的圆角落到屏外、只露出靠屏内一侧的圆角。
                    val slidePx: Float = (1f - progress) * drawerWidthPx
                    val x = if (fromEnd) slidePx + cornerPx else -(slidePx + cornerPx)
                    IntOffset(x = x.roundToInt(), y = 0)
                }
                // 2026-09-28：**水平滑动关闭** —— 向屏外方向拖过阈值即关闭（用户口径「侧边栏要能滑」）。
                // 说明两个刻意的取舍：
                //  ① 手势只挂在**面板**上，不挂遮罩：遮罩已有"点任意处关闭"，再叠滑动手势会与
                //     面板边缘抢事件，且遮罩区域用户本来不会去滑。
                //  ② 只在**关闭方向**有效（竖屏左滑 / 横屏右滑）。反向滑（即"滑得更开"）没有意义，
                //     面板已贴满屏且主页已退让到位。
                // 用累积位移而非单帧位移判定：滑得慢也能被识别，不必依赖甩动速度。
                .pointerInput(fromEnd) {
                    var acc = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { acc = 0f },
                        onDragEnd = {
                            val threshold = 64.dp.toPx()
                            // fromEnd（面板在右）时，向右滑 = acc 为正 = 向屏外
                            val outward = if (fromEnd) acc > threshold else acc < -threshold
                            if (outward) onClose()
                        },
                        onHorizontalDrag = { _, delta -> acc += delta }
                    )
                }
        ) {
            // 2026-09-27（用户新口径，覆盖 V25 的"近实心白背板"）：
            //   原先这里是 SurfaceSolid（纯白）写死背板 —— 用户反馈"呼出侧边栏永远是白色，
            //   而主页背景是实时变化的（默认花底图 / 用户自定义图），侧边栏应该跟着变"。
            //   现改回上层设计早已预留的 [GlassPanel]：tintAlpha=PanelTint(0.72) + PanelFrostBlur(32dp)，
            //   内部走 kyant `drawBackdrop`，**GPU 每帧从根层背景实时采样并模糊** ——
            //   背景一换，侧边栏立刻跟着换，且不产生任何 Compose 重组。
            //   0.72 体色是为了让抽屉内深色条目文字 100% 可读（挡住后面主页内容）。
            GlassPanel(
                modifier = Modifier.fillMaxSize(),
                radius = cornerDp,
            ) {
                // 2026-09-28 修复「侧边栏滑不动」：
                // ① 条目区改为**可滚动**。原实现是固定 Column —— 9 个条目 + 用户卡在横屏
                //    （可用高度仅约 400dp）下会溢出屏底，而这里没有任何滚动容器，
                //    于是末尾的「反馈 / 关于」永远够不着。用户观感就是"滑不动"。
                // ② 原先用 `Spacer(weight(1f))` 把版本号顶到底部，但 **weight 与 verticalScroll
                //    互斥**（滚动容器给子项无限高约束，weight 无法解析）。故把版本号移出滚动流、
                //    改为固定贴在面板底部，滚动内容单独给它留出高度（见下方 bottom padding）。
                Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        // fromEnd 时内容贴右缘：内边距镜像（corner 让位在 end 侧）
                        .padding(
                            start = if (fromEnd) 16.dp else 18.dp + cornerDp,
                            end = if (fromEnd) 18.dp + cornerDp else 16.dp
                        )
                        .statusBarsPadding() // V24：抽屉内容避开状态栏，不再硬编码 top=54
                        // bottom 留白加大到 52dp：底部固定版本号（约 18dp + 28dp 边距）不再压住最后一条
                        .padding(top = 20.dp, bottom = 52.dp)
                ) {
                    DrawerUserCard(progress = progress, slideDir = if (fromEnd) 1f else -1f)
                    Spacer(Modifier.height(22.dp))
                    val items = listOf(
                        Triple("歌单", Glyph.LIST, "playlists"),
                        Triple("收藏", Glyph.HEART, "favorites"),
                        Triple("播放历史", Glyph.CLOCK, "history"),
                        Triple("连通性检测", Glyph.SOURCE, "connectivity"),
                        Triple("性能测试", Glyph.CHART, "performance"),
                        Triple("背景", Glyph.STAR, "bg"),
                        Triple("设置", Glyph.REPORT, "settings"),
                        Triple("反馈", Glyph.HEART, "feedback"),
                        Triple("关于", Glyph.REPORT, "about")
                    )
                    items.forEachIndexed { i, (label, glyph, key) ->
                        // 条目级 stagger：越靠后越晚入场（0.18 起，每项错开 0.06）
                        val p = ((progress - 0.18f - i * 0.06f) / 0.55f).coerceIn(0f, 1f)
                        DrawerItem(label = label, glyph = glyph, progress = p, slideDir = if (fromEnd) 1f else -1f) {
                            onOpenSub(key)
                            onClose()
                        }
                        if (i != items.lastIndex) Spacer(Modifier.height(4.dp))
                    }
                }
                // 版本号：固定在面板底部（不随内容滚动），水平内边距与滚动内容镜像一致
                Text(
                    "MelodyFlow · v${com.melodyflow.app.BuildConfig.VERSION_NAME}",
                    fontSize = GlassTokens.Type.Caption.fontSize,
                    color = GlassTokens.Ink3,
                    modifier = Modifier
                        .align(if (fromEnd) Alignment.BottomEnd else Alignment.BottomStart)
                        .padding(
                            start = if (fromEnd) 16.dp else 18.dp + cornerDp,
                            end = if (fromEnd) 18.dp + cornerDp else 16.dp
                        )
                        .padding(bottom = 28.dp)
                        .graphicsLayer { alpha = progress }
                )
                }
            }
        }
    }
}

/** 抽屉顶部用户卡：随 progress 淡入 + 轻微滑入（slideDir: -1 从左 / 1 从右） */
@Composable
private fun DrawerUserCard(progress: Float, slideDir: Float = -1f) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = progress
                translationX = (1f - progress) * 32f * slideDir
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(46.dp)
                .background(
                    Brush.linearGradient(listOf(GlassTokens.AvatarFrom, GlassTokens.AvatarTo)),
                    RoundedCornerShape(50)
                )
                .clip(RoundedCornerShape(50)),
            contentAlignment = Alignment.Center
        ) {
            Text("悠", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.OnBrand)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            // V25：接真实登录态（与设置页登录卡同一真源）
            val logged = com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn() ||
                com.melodyflow.app.data.QqAuthManager.isLoggedIn()
            val nick = com.melodyflow.app.data.NeteaseAuthManager.getNickname().ifBlank {
                com.melodyflow.app.data.QqAuthManager.getNickname()
            }
            Text(
                nick.ifBlank { "悠音流用户" },
                fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink
            )
            Text(
                if (logged) "已登录 · 点此前往设置管理账号" else "未登录 · 登录后同步歌单与收藏",
                fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub
            )
        }
    }
}

@Composable
private fun DrawerItem(
    label: String,
    glyph: Glyph,
    progress: Float = 1f,
    slideDir: Float = -1f,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = progress
                translationX = (1f - progress) * 28f * slideDir
            }
            .pressClick { onClick() }
            // V25：一体化白色背板上条目不再自带底色，仅图标+文字区分，消除小块色区
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(glyph = glyph, tint = GlassTokens.Brand, size = 34.dp, corner = 10.dp, iconSize = 18.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink)
    }
}

// ============================================================
// V27-2 WebDAV 网盘备份（真实接入：坚果云 / Nextcloud / Alist 等标准 WebDAV）
// ============================================================

@Composable
private fun WebDavCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf(WebDavClient.load(ctx)) }
    var editing by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf(cfg.url) }
    var user by remember { mutableStateOf(cfg.user) }
    var pass by remember { mutableStateOf(cfg.pass) }
    var dir by remember { mutableStateOf(cfg.dir) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var remote by remember { mutableStateOf<List<WebDavClient.RemoteFile>>(emptyList()) }
    var confirmFile by remember { mutableStateOf<WebDavClient.RemoteFile?>(null) }

    fun refreshRemote() {
        scope.launch {
            busy = true; message = null
            val r = WebDavClient.listFiles(cfg)
            busy = false
            r.fold(
                onSuccess = { remote = it; message = if (it.isEmpty()) "远端目录为空，点「上传最新备份」试试" else null },
                onFailure = { message = it.message }
            )
        }
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(glyph = Glyph.CLOUD, tint = GlassTokens.Brand, size = 36.dp, corner = 12.dp, iconSize = 20.dp)
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text("WebDAV 网盘备份", fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                    Spacer(Modifier.height(2.dp))
                    Text(if (cfg.configured) "${cfg.user} · ${cfg.url.take(28)}" else "坚果云 / Nextcloud / Alist 等均支持",
                        fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Spacer(Modifier.height(12.dp))
            when {
                busy -> Text("请稍候…", fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub)

                editing -> {
                    GlassInputField(value = url, onValueChange = { url = it }, placeholder = "服务器地址（如 https://dav.jianguoyun.com/dav/）")
                    Spacer(Modifier.height(8.dp))
                    GlassInputField(value = user, onValueChange = { user = it }, placeholder = "账号（坚果云请填应用密码对应的邮箱）")
                    Spacer(Modifier.height(8.dp))
                    GlassInputField(value = pass, onValueChange = { pass = it }, placeholder = "密码 / 应用密码")
                    Spacer(Modifier.height(8.dp))
                    GlassInputField(value = dir, onValueChange = { dir = it }, placeholder = "远端目录（默认 悠音流备份）")
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        PillButton("测试并保存") {
                            scope.launch {
                                busy = true; message = null
                                val test = WebDavClient.Config(url, user, pass, dir)
                                val r = WebDavClient.testConnection(test)
                                busy = false
                                r.fold(
                                    onSuccess = {
                                        WebDavClient.save(ctx, test)
                                        cfg = test; editing = false
                                        message = "连接成功，已保存"
                                        refreshRemote()
                                    },
                                    onFailure = { message = it.message }
                                )
                            }
                        }
                        PillButton("取消", ghost = true) { editing = false }
                    }
                }

                cfg.configured -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        PillButton("上传最新备份") {
                            scope.launch {
                                busy = true; message = null
                                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    WebDavClient.latestLocalBackup().fold(
                                        onSuccess = { (_, json) -> WebDavClient.uploadBackup(cfg, json) },
                                        onFailure = { Result.failure(it) }
                                    )
                                }
                                busy = false
                                r.fold(
                                    onSuccess = { message = "已上传：$it"; refreshRemote() },
                                    onFailure = { message = it.message }
                                )
                            }
                        }
                        PillButton("刷新", ghost = true) { refreshRemote() }
                        PillButton("断开", ghost = true) {
                            WebDavClient.clear(ctx)
                            cfg = WebDavClient.load(ctx); remote = emptyList(); message = "已断开"
                        }
                    }
                    if (remote.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Divider()
                        Text("远端备份 · ${remote.size} 份 · 点击恢复", fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Ink,
                            modifier = Modifier.padding(vertical = 8.dp))
                        remote.take(8).forEach { rf ->
                            Row(
                                modifier = Modifier.fillMaxWidth().pressClick { confirmFile = rf }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(rf.name, fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W600, color = GlassTokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${fmtSize(rf.size)} · ${rf.date}", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.Ink3)
                                }
                                GlyphCanvas(glyph = Glyph.DOWNLOAD, tint = GlassTokens.Brand, modifier = Modifier.size(16.dp), strokeWidth = 2f)
                            }
                        }
                    }
                }

                else -> {
                    Text("把本地备份同步到你的网盘，换机不丢数据。只需填一次服务器与账号。",
                        fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub)
                    Spacer(Modifier.height(10.dp))
                    PillButton("配置 WebDAV") {
                        url = cfg.url; user = cfg.user; pass = ""; dir = cfg.dir
                        editing = true
                    }
                }
            }

            message?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Brand, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    // 恢复确认弹窗（含删除）
    confirmFile?.let { rf ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { confirmFile = null }) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("恢复这份备份？", fontSize = GlassTokens.Type.Title2.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Ink)
                    Spacer(Modifier.height(6.dp))
                    Text("${rf.name}\n${fmtSize(rf.size)} · ${rf.date}\n\n将下载到本地备份目录，同名文件会被覆盖。",
                        fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.InkSub, textAlign = TextAlign.Center, lineHeight = GlassTokens.Leading.Desc)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        PillButton("恢复") {
                            scope.launch {
                                busy = true; confirmFile = null
                                val r = WebDavClient.downloadBackup(ctx, cfg, rf.name)
                                // V28：下载成功后直接导入应用（原版只落文件到备份目录，没有下一步）
                                var msg: String? = null
                                r.fold(
                                    onSuccess = { f ->
                                        msg = runCatching {
                                            val bm = com.melodyflow.app.data.BackupManager.getInstance(ctx)
                                            val p = withContext(Dispatchers.IO) { bm.previewBackup(f) }
                                            val ok = withContext(Dispatchers.IO) {
                                                bm.importBackup(f, com.melodyflow.app.data.BackupManager.ImportOptions())
                                            }
                                            if (ok) {
                                                if (p != null) "已恢复：收藏 ${p.favoriteCount} · 历史 ${p.historyCount} · 日历 ${p.calendarEventCount} · 日记 ${p.diaryCount}"
                                                else "已恢复：${f.name}"
                                            } else "下载成功但导入失败：${f.name}"
                                        }.getOrElse { "已下载到本地备份目录：${f.name}（导入失败）" }
                                    },
                                    onFailure = { msg = it.message }
                                )
                                busy = false
                                message = msg
                            }
                        }
                        PillButton("删除", ghost = true) {
                            scope.launch {
                                busy = true; confirmFile = null
                                val r = WebDavClient.deleteBackup(cfg, rf.name)
                                busy = false
                                r.fold(onSuccess = { message = "已删除"; refreshRemote() }, onFailure = { message = it.message })
                            }
                        }
                        PillButton("取消", ghost = true) { confirmFile = null }
                    }
                }
            }
        }
    }
}
