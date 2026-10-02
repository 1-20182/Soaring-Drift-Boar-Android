package com.melodyflow.app.glass

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.SearchHistoryManager
import com.melodyflow.app.util.SourceMarker

/**
 * v19 搜索页（Compose 落地·批次 2）
 *
 * 唯一真源：D:\UI\prototype-v19-all-pages.html 的 `#pg-search`。
 */
@Composable
fun GlassSearchScreen(
    selectedTab: Int = 1,
    onTabSelected: (Int) -> Unit = {},
    onOpenSongList: (Chart) -> Unit = {}
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 真实数据：历史 / 热搜榜(getCharts) / 推荐歌单，各自失败回退空态（不阻塞）
        var history by remember { mutableStateOf<List<String>>(emptyList()) }
        var hotCharts by remember { mutableStateOf<List<Chart>>(emptyList()) }
        var recPlaylists by remember { mutableStateOf<List<Chart>>(emptyList()) }
        val ctx = LocalContext.current
        // ponytail: 搜索覆盖层开关 —— 点搜索框/麦克风进入，真实搜索（repo.search）出结果可播放
        var searching by remember { mutableStateOf(false) }
        var autoVoice by remember { mutableStateOf(false) }
        // QA 全量回归：历史 chip 点入自动搜索 + 猜你想听「换一批」轮转游标
        var pendingQuery by remember { mutableStateOf("") }
        var recTick by remember { mutableStateOf(0) }
        LaunchedEffect(Unit) {
            history = runCatching { SearchHistoryManager(ctx).getHistory() }.getOrDefault(emptyList())
            val repo = (ctx.applicationContext as MelodyFlowApp).repository
            hotCharts = runCatching { repo.getCharts() }.getOrDefault(emptyList()).take(6)
            recPlaylists = runCatching {
                (repo.getRecommendPlaylists() as? com.melodyflow.app.data.ApiResult.Success<List<Chart>>)?.data ?: emptyList()
            }.getOrDefault(emptyList())
        }
        if (searching) {
            SearchOverlay(
                autoVoice = autoVoice,
                initialQuery = pendingQuery,
                onBack = { searching = false; pendingQuery = "" }
            )
        } else {
            // V27 性能优化：滚动期间冻结 shimmer
            val searchScroll = rememberPageScrollState()
            // 横屏批次：横屏双列（左列搜索框+历史+热搜，右列猜你想听+热门歌单）
            val landscape = isLandscape()
            FreezeShimmerWhileScrolling(searchScroll) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(searchScroll)
                    .padding(horizontal = GlassTokens.Layout.PageHPad)
                    // 搜索页无汉堡键 → 只按 Tab 根页基础起始让位。
                    // 原先 = 8dp 根内边距 + 每个分支各自手写的 52dp Spacer（三处重复），现收编为单一令牌。
                    .padding(
                        top = GlassTokens.Layout.PageTopTab,
                        bottom = GlassTokens.Layout.PageBottom
                    )
            ) {
                if (landscape) {
                    LandscapeTwoPane(
                        left = {
                            SearchBox(
                                onClick = { searching = true; autoVoice = false },
                                onMic = { searching = true; autoVoice = true }
                            )
                            Section(
                                title = "搜索历史", more = "清空",
                                onMore = {
                                    SearchHistoryManager(ctx).clearHistory()
                                    history = emptyList()
                                }
                            ) { HistoryChips(history = history, onPick = { pendingQuery = it; searching = true; autoVoice = false }) }
                            Section(title = "热搜榜") { HotList(charts = hotCharts, onOpenSongList = onOpenSongList) }
                        },
                        right = {
                            Section(title = "猜你想听", more = "换一批", onMore = { recTick++ }) {
                                // 轮转展示，模拟「换一批」（数据源同一批推荐歌单）
                                val rotated = recPlaylists.let { l ->
                                    if (l.isEmpty()) l else { val o = recTick % l.size; l.drop(o) + l.take(o) }
                                }
                                GuessRow(playlists = rotated, onOpenSongList = onOpenSongList)
                            }
                            // QA 回归：热门歌单无独立列表页，「更多」为假入口 → 移除（诚实降级）
                            Section(title = "热门歌单") { SearchPlaylistWall(playlists = recPlaylists, onOpenSongList = onOpenSongList) }
                        }
                    )
                } else {
                SearchBox(
                    onClick = { searching = true; autoVoice = false },
                    onMic = { searching = true; autoVoice = true }
                )
                Section(
                    title = "搜索历史", more = "清空",
                    onMore = {
                        SearchHistoryManager(ctx).clearHistory()
                        history = emptyList()
                    }
                ) { HistoryChips(history = history, onPick = { pendingQuery = it; searching = true; autoVoice = false }) }
                Section(title = "热搜榜") { HotList(charts = hotCharts, onOpenSongList = onOpenSongList) }
                Section(title = "猜你想听", more = "换一批", onMore = { recTick++ }) {
                    // 轮转展示，模拟「换一批」（数据源同一批推荐歌单）
                    val rotated = recPlaylists.let { l ->
                        if (l.isEmpty()) l else { val o = recTick % l.size; l.drop(o) + l.take(o) }
                    }
                    GuessRow(playlists = rotated, onOpenSongList = onOpenSongList)
                }
                // QA 回归：热门歌单无独立列表页，「更多」为假入口 → 移除（诚实降级）
                Section(title = "热门歌单") { SearchPlaylistWall(playlists = recPlaylists, onOpenSongList = onOpenSongList) }
                }
            }
            } // FreezeShimmerWhileScrolling
        }
    }
}

@Composable
private fun SearchBox(
    onClick: () -> Unit = {},
    onMic: () -> Unit = {}
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            GlyphCanvas(
                glyph = Glyph.SEARCH,
                tint = GlassTokens.Brand,
                modifier = Modifier.size(18.dp),
                strokeWidth = 2f
            )
            Text(
                text = "搜歌、歌手、专辑…",
                modifier = Modifier.weight(1f),
                fontSize = GlassTokens.Type.Title3.fontSize,
                color = GlassTokens.Ink3
            )
            GlyphCanvas(
                glyph = Glyph.MIC,
                tint = GlassTokens.Brand,
                modifier = Modifier.size(17.dp).pressClick { onMic() },
                strokeWidth = 2f
            )
        }
    }
}

/**
 * 搜索覆盖层：顶部返回 + 输入框（auto-focus 弹键盘，实时/回车搜索）+ 麦克风语音识别。
 * 结果复用玻璃列表行，点击即播（playSongsAndOpenPlayer）。
 */
@Composable
private fun SearchOverlay(
    autoVoice: Boolean = false,
    // QA 回归：点搜索历史 chip 带入初始关键词（非空时自动触发 350ms 防抖搜索）
    initialQuery: String = "",
    onBack: () -> Unit = {}
) {
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var listening by remember { mutableStateOf(false) }
    // 多选（2026-09-25）：在搜索结果里勾选想听的歌 → 一次性收进歌单（可顺手新建）。
    // 这是「跨平台找歌 → 建自己的歌单」这条链路的**主入口**，没有它用户只能一首首加。
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showAddTo by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 音源选择：null = 聚合全部，否则为 MusicSource.server（网易/QQ/酷我/酷狗/咪咕/B站）
    var selectedSource by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current

    // 语音识别（用完必须 destroy，防泄漏）
    val recognizer = remember { android.speech.SpeechRecognizer.createSpeechRecognizer(ctx.applicationContext) }
    DisposableEffect(Unit) { onDispose { runCatching { recognizer.destroy() } } }

    // 纯识别：权限已在 requestVoice 确认，只做监听 + start
    fun startRecognizing() {
        listening = true
        recognizer.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onResults(bundle: Bundle) {
                listening = false
                val text = bundle.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!text.isNullOrBlank()) query = text
            }
            override fun onError(e: Int) { listening = false }
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onRmsChanged(rms: Float) {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onReadyForSpeech(params: Bundle?) {}
        })
        runCatching {
            recognizer.startListening(
                android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault())
                }
            )
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecognizing()
    }

    // 语音入口：先查麦克风硬件，再走权限，最后 startRecognizing
    fun requestVoice() {
        val act = ctx as? android.app.Activity ?: return
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        if (act.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_MICROPHONE).not()) {
            android.widget.Toast.makeText(act, "设备无麦克风", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        startRecognizing()
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus(); kb?.show()
        if (autoVoice) requestVoice()
    }

    // 实时搜索（350ms 防抖）：聚合全部 或 指定单源；有结果即写回搜索历史
    LaunchedEffect(query, selectedSource) {
        val q = query.trim()
        if (q.isBlank()) { results = emptyList(); return@LaunchedEffect }
        delay(350)
        if (q != query.trim()) return@LaunchedEffect
        val repo = (ctx.applicationContext as MelodyFlowApp).repository
        results = searchWithPolicy(repo, q, selectedSource)
        if (results.isNotEmpty()) SearchHistoryManager(ctx).addQuery(q)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // ponytail: 搜索覆盖层根缺状态栏内边距（全屏 enableEdgeToEdge 下搜索框/返回键与状态栏重合，
                // 编辑关键词困难）。V24 其它页统一用 statusBarsPadding，这里补齐。
                .statusBarsPadding()
                .verticalScroll(rememberPageScrollState())
                .padding(horizontal = GlassTokens.Layout.PageHPad)
        ) {
            // 与统一顶栏层同构：状态栏内缩 + TopBarInset，故搜索结果页头部与二级页顶栏对齐
            Spacer(Modifier.height(GlassTokens.Layout.TopBarInset))
            // 2026-09-27「字体像素级采样自动对比色」：搜索结果层根是**裸 Box**（无玻璃背板），
            // 顶部返回键 / 输入文字 / 占位符 / 麦克风都直接压在花壁纸上 → 与主页同一机制，
            // 各元素按**自己所在位置**采样背景亮度+饱和度，自动在深/浅两端取对比更强的一侧。
            val navInk = rememberBackdropInk(InkRole.Primary)
            val placeholderInk = rememberBackdropInk(InkRole.Tertiary)
            val micInk = rememberBackdropInk(InkRole.Brand)
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphCanvas(glyph = Glyph.BACK, tint = navInk.color, modifier = Modifier.size(22.dp).then(navInk.modifier).pressClick { onBack() }, strokeWidth = 2f)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp).focusRequester(focusRequester),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = GlassTokens.Type.Title2.fontSize, color = navInk.color, fontWeight = FontWeight.W700, fontFamily = GlassGlobalFont.currentFamily()), // V26 全局字体
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { }),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text("搜索歌曲 / 歌手 / 专辑", fontSize = GlassTokens.Type.Title3.fontSize, color = placeholderInk.color, modifier = placeholderInk.modifier)
                            inner()
                        }
                    }
                )
                GlyphCanvas(glyph = Glyph.MIC, tint = micInk.color, modifier = Modifier.size(18.dp).then(micInk.modifier).pressClick { requestVoice() }, strokeWidth = 2f)
            }
            // 音源选择：聚合全部（默认）或指定单源；聚合结果带彩色简称标记
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                SOURCE_OPTIONS.forEach { (server, label) ->
                    val selected = selectedSource == server
                    Box(
                        modifier = Modifier
                            .pressClick { selectedSource = server }
                            .background(
                                if (selected) GlassTokens.Brand else GlassTokens.OnBrandVeil,
                                RoundedCornerShape(GlassTokens.Radius.Field)
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = label,
                            fontSize = GlassTokens.Type.Micro.fontSize,
                            fontWeight = FontWeight.W700,
                            color = if (selected) GlassTokens.OnBrand else GlassTokens.Ink
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // 多选工具条：勾了才出现（未勾选时结果区保持原来的清爽观感）
            if (selection.isNotEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(
                            "已选 ${selection.size} / ${results.size} 首",
                            fontSize = GlassTokens.Type.Label.fontSize,
                            fontWeight = FontWeight.W700,
                            color = GlassTokens.Ink
                        )
                        Spacer(Modifier.height(9.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("全选", ghost = true) { selection = results.map { it.id }.toSet() }
                            PillButton("取消", ghost = true) { selection = emptySet() }
                            PillButton("加入歌单", ghost = false) { showAddTo = true }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            // 结果列表
            if (results.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 30.dp), contentAlignment = Alignment.Center) {
                    // 空态文字同样裸压壁纸（结果层无玻璃背板）
                    val emptyInk = rememberBackdropInk(InkRole.Tertiary)
                    Text(if (query.isBlank()) "输入关键词开始搜索" else if (listening) "正在聆听…" else "无结果", fontSize = GlassTokens.Type.Body.fontSize, color = emptyInk.color, modifier = emptyInk.modifier)
                }
            } else {
                // ponytail: 修复 Bug2——点一首即把整份搜索结果设为队列（setPendingPlaylist 整表），
                // 当前播放列表与展示的搜索结果一致；原先只传 listOf(song) 导致队列只有 1 首、与展示不匹配。
                // 长按进多选；一旦处于选择态，单击改为勾选而不播放。
                val selecting = selection.isNotEmpty()
                results.forEachIndexed { idx, song ->
                    ResultRow(
                        song = song,
                        selected = song.id in selection,
                        selecting = selecting,
                        onPlay = { playSongsAndOpenPlayer(ctx, results, idx) },
                        onToggle = {
                            selection = if (song.id in selection) selection - song.id else selection + song.id
                        }
                    )
                }
            }
        }

        // 勾选后一次性收进歌单（可顺手新建）——「跨平台找歌 → 建自己的歌单」的落点
        if (showAddTo) {
            val plRepo = (ctx.applicationContext as MelodyFlowApp).customPlaylistRepository
            val picked = results.filter { it.id in selection }
            fun finishAdd(added: Int, name: String) {
                showAddTo = false
                selection = emptySet()
                android.widget.Toast.makeText(
                    ctx,
                    "已加入「$name」$added 首${if (picked.size > added) "（${picked.size - added} 首已存在）" else ""}",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            AddToPlaylistSheet(
                subtitle = "将把已选的 ${picked.size} 首加入，已存在的会自动跳过",
                onDismiss = { showAddTo = false },
                onPick = { target ->
                    scope.launch {
                        var added = 0
                        picked.forEach { s ->
                            if (runCatching { plRepo.addSong(target.id, s) }.getOrDefault(false)) added++
                        }
                        finishAdd(added, target.name)
                    }
                },
                onCreateNew = { rawName ->
                    scope.launch {
                        val name = rawName.trim()
                        // 同名校验：重名会让首页主题歌单的「按名复用」假设失效，补后缀而不是拒绝用户
                        val taken = runCatching { plRepo.isNameTaken(name) }.getOrDefault(false)
                        val finalName = if (taken) "$name ${System.currentTimeMillis() % 1000}" else name
                        val pid = runCatching { plRepo.createPlaylist(finalName) }.getOrNull()
                        if (pid == null) {
                            android.widget.Toast.makeText(ctx, "创建失败", android.widget.Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        var added = 0
                        picked.forEach { s ->
                            if (runCatching { plRepo.addSong(pid, s) }.getOrDefault(false)) added++
                        }
                        finishAdd(added, finalName)
                    }
                }
            )
        }
    }
}

/**
 * 搜索结果单行。
 *
 * - 非选择态：单击播放（并上报封面矩形给播放页做共享元素飞入）；
 * - 选择态：单击 = 勾选 / 取消勾选，**不再触发播放**（否则勾歌时会被弹去播放器）；
 * - 长按：任何时候都进入选择态（或在已选中时取消本行）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultRow(
    song: Song,
    selected: Boolean = false,
    selecting: Boolean = false,
    onPlay: () -> Unit,
    onToggle: () -> Unit = {}
) {
    // 行封面矩形（非 State，滚动期零重组）：点击时交给播放页做"同一张封面"飞入补间
    val coverHolder = remember { CoverRectHolder() }
    Row(
        modifier = Modifier.fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (selecting) {
                        onToggle()
                    } else {
                        reportCoverMorphStart(song.getCoverUrl(), coverHolder.rect)
                        onPlay()
                    }
                },
                onLongClick = onToggle
            )
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NetCover(
            url = song.getCoverUrl().ifBlank { null },
            colors = coverColors(0),
            modifier = Modifier.coverRectReport(coverHolder).size(48.dp),
            cornerShape = RoundedCornerShape(GlassTokens.Radius.Small)
        )
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, fontSize = GlassTokens.Type.Title3.fontSize, fontWeight = FontWeight.W600, color = GlassTokens.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(song.artist.ifBlank { song.album }, fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) {
            // 选中态用勾替代源标记：源标记是"次要信息"，多选时位置让给确认反馈
            Box(
                modifier = Modifier
                    .size(19.dp)
                    .background(GlassTokens.Brand, RoundedCornerShape(GlassTokens.Radius.Field)),
                contentAlignment = Alignment.Center
            ) {
                GlyphCanvas(
                    glyph = Glyph.CHECK,
                    tint = GlassTokens.OnBrand,
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 2f
                )
            }
        } else {
            SourceBadge(source = song.source)
        }
    }
}

/** 彩色源标记：按 SourceMarker 取简称+颜色，未知源渲染为空（不占位）。 */
@Composable
private fun SourceBadge(source: String?) {
    val label = SourceMarker.name(source) ?: return
    val color = SourceMarker.color(source) ?: return
    Box(
        modifier = Modifier
            .background(Color(color), RoundedCornerShape(GlassTokens.Radius.Tag))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(label, fontSize = GlassTokens.Type.Micro.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.OnBrand)
    }
}

// 聚合搜索覆盖的 5 个常态源（与 SEALED/UNSEALED 解封语义一致）。
// 2026-09-28：酷我已关闭（移出 UNSEALED_USABLE），从聚合与 chips 一并移除，避免白发一轮空请求。
private val ACROSS_SOURCES = listOf(
    MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUGOU,
    MusicSource.MIGU, MusicSource.BILI
)

// 音源选择 chips：(server, 标签)。null = 聚合全部。
private val SOURCE_OPTIONS: List<Pair<String?, String>> = listOf(
    null to "聚合全部",
    "netease" to "网易云",
    "tencent" to "QQ",
    "kugou" to "酷狗",
    "migu" to "咪咕",
    "bilibili" to "B站"
)

private suspend fun singleSearch(repo: MusicRepository, q: String, server: String): List<Song> =
    withContext(Dispatchers.IO) {
        val src = MusicSource.entries.firstOrNull { it.server == server } ?: return@withContext emptyList()
        try {
            (repo.search(q, src) as? ApiResult.Success)?.data ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

/**
 * 搜索策略（2026-09-26 流量治理）：
 *  - 用户点选了具体渠道 → 只查该渠道（本来就该这样）；
 *  - 省流量模式开 → 即使选了「聚合全部」也只查主源，不再 6 源齐发；
 *  - 否则 → 按「一次性请求几个源」设置并行聚合（默认 3 源，原为固定 6 源）。
 */
private suspend fun searchWithPolicy(
    repo: MusicRepository,
    q: String,
    selectedServer: String?
): List<Song> {
    if (selectedServer != null) return singleSearch(repo, q, selectedServer)
    if (com.melodyflow.app.util.DataSaver.isOn()) {
        return singleSearch(repo, q, ACROSS_SOURCES.first().server)
    }
    return aggregateSearch(repo, q)
}

/** 聚合 N 源：并行搜索 → 原唱优先排序 → 按(歌名+歌手)去重。每源 6s 超时兜底，避免单源拖垮整体。 */
private suspend fun aggregateSearch(repo: MusicRepository, q: String): List<Song> {
    val normQ = srcNorm(q)
    // 2026-09-26：源数量改为用户可配（设置 → 聚合搜索源数量），不再无脑 6 源齐发。
    val want = com.melodyflow.app.util.DataSaver.sourceCount().coerceIn(1, ACROSS_SOURCES.size)
    val merged = coroutineScope {
        ACROSS_SOURCES.take(want).map { src ->
            async(Dispatchers.IO) {
                try {
                    withTimeoutOrNull(6000) { repo.search(q, src) }
                        ?.let { (it as? ApiResult.Success)?.data } ?: emptyList()
                } catch (e: Exception) {
                    emptyList()
                }
            }
        }.map { it.await() }.flatten()
    }
    val seen = HashSet<String>()
    val ranked = merged
        .sortedWith(compareByDescending<Song> { srcScore(it, normQ) })
        .filter { seen.add(srcDedupKey(it)) }
    // ponytail: 聚合最多可并 6 源×30 ≈ 上百行。结果列表是瀑布 Column 非 Lazy，逐行全量组合 +
    // 每行一个封面解码（信号量限 4 并）会卡顿 + 大量封面超时占位。按原唱优先排序后只取前 40，
    // 兼顾可用性与渲染/内存开销。上限为升级路径（换 LazyColumn 后可放开）。
    return if (ranked.size <= 40) ranked else ranked.take(40)
}

private fun srcNorm(s: String): String {
    var r = s.lowercase().trim()
    r = r.replace(Regex("""[\(\（\[\【].*?[\)\）\]\】]"""), "")
    r = r.replace(Regex("[\\s\\-_·,，.!?！？'\"”’]"), "")
    return r
}

private fun srcDedupKey(s: Song): String = srcNorm(s.name) + "|" + srcNorm(s.artist)

/** 原唱优先启发式：歌名精确命中 +100；含翻唱/现场/伴奏等降权。 */
private fun srcScore(s: Song, normQ: String): Int {
    var sc = 0
    if (srcNorm(s.name) == normQ) sc += 100
    val text = (s.name + " " + s.artist + " " + s.album).lowercase()
    if (Regex("翻唱|cover|现场|live|伴奏|karaoke|remix|混音|钢琴版").containsMatchIn(text)) sc -= 40
    if (s.artist.contains('/') || s.artist.contains('&')) sc -= 5
    return sc
}

@Composable
private fun HistoryChips(history: List<String>, onPick: (String) -> Unit = {}) {
    if (history.isEmpty()) {
        // 空态：暂无搜索历史
        Text(text = "暂无搜索历史", fontSize = GlassTokens.Type.Label.fontSize, color = GlassTokens.Ink3)
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        history.take(6).forEach { label ->
            Box(
                modifier = Modifier
                    .pressClick { onPick(label) }
                    .background(GlassTokens.OnBrandVeil, RoundedCornerShape(GlassTokens.Radius.Chip))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(text = label, fontSize = GlassTokens.Type.Caption.fontSize, fontWeight = FontWeight.W600, color = GlassTokens.Ink)
            }
        }
    }
}

@Composable
private fun HotList(charts: List<Chart>, onOpenSongList: (Chart) -> Unit) {
    if (charts.isEmpty()) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                Text("热搜加载中", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink3)
            }
        }
        return
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            charts.forEachIndexed { index, chart ->
                HotRow(
                    no = (index + 1).toString(),
                    title = chart.name,
                    artist = chartSub(chart),
                    tag = if (index == 0) "热" else if (index == 1) "新" else "",
                    isTop = index < 3,
                    isLast = index == charts.lastIndex,
                    onClick = { onOpenSongList(chart) }
                )
            }
        }
    }
}

@Composable
private fun HotRow(
    no: String,
    title: String,
    artist: String,
    tag: String,
    isTop: Boolean,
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
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = no,
                modifier = Modifier.width(18.dp),
                fontSize = GlassTokens.Type.Title3.fontSize,
                fontWeight = FontWeight.W800,
                color = if (isTop) GlassTokens.Brand else GlassTokens.Ink3,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = GlassTokens.Type.Title3.fontSize,
                    fontWeight = FontWeight.W700,
                    color = GlassTokens.Ink
                )
                Text(
                    text = artist,
                    fontSize = GlassTokens.Type.Micro.fontSize,
                    color = GlassTokens.InkSub
                )
            }
            if (tag.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .background(GlassTokens.Brand.copy(alpha = 0.16f), RoundedCornerShape(GlassTokens.Radius.Tag))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(text = tag, fontSize = GlassTokens.Type.Micro.fontSize, fontWeight = FontWeight.W800, color = GlassTokens.Brand)
                }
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

@Composable
private fun GuessRow(playlists: List<Chart>, onOpenSongList: (Chart) -> Unit) {
    val shown = playlists.take(3)
    if (shown.isEmpty()) {
        // 空态：暂无推荐
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text("推荐加载中", fontSize = GlassTokens.Type.Caption.fontSize, color = GlassTokens.Ink3)
        }
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        shown.forEachIndexed { i, chart ->
            val colors = coverColors(i)
            GuessCard(
                title = chart.name,
                count = "推荐歌单",
                colors = colors,
                modifier = Modifier.weight(1f),
                onClick = { onOpenSongList(chart) },
                cover = {
                    ChartCover(
                        chart = chart,
                        colors = colors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                        corner = 14.dp
                    )
                }
            )
        }
    }
}

@Composable
private fun GuessCard(
    title: String,
    count: String,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    cover: (@Composable () -> Unit)? = null
) {
    // ponytail: 搜索页 2×2 网格重复卡，用轻量版降低滚动 GPU 负载（PERF-01）
    GlassCardLight(
        modifier = modifier,
        onClick = onClick
    ) {
        Column(Modifier.padding(8.dp)) {
            if (cover != null) {
                cover()
            } else {
                GradientCover(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                    corner = 14.dp,
                    colors = colors
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = title,
                fontSize = GlassTokens.Type.Body.fontSize,
                fontWeight = FontWeight.W700,
                color = GlassTokens.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(text = count, fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
        }
    }
}

@Composable
private fun SearchPlaylistWall(
    playlists: List<Chart>,
    onOpenSongList: (Chart) -> Unit = {}
) {
    val shown = playlists.take(4)
    Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
        for (row in 0 until 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                for (col in 0 until 2) {
                    val idx = row * 2 + col
                    if (idx < shown.size) {
                        val chart = shown[idx]
                        val colors = coverColors(idx)
                        PlaylistCard(
                            title = chart.name,
                            count = "推荐歌单",
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenSongList(chart) },
                            cover = {
                                ChartCover(
                                    chart = chart,
                                    colors = colors,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f),
                                    corner = 14.dp
                                )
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
