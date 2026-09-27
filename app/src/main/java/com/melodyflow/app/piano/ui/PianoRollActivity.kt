package com.melodyflow.app.piano.ui

import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import com.melodyflow.app.piano.core.MidiNote
import com.melodyflow.app.piano.core.TranscriptionConfig
import com.melodyflow.app.piano.midi.MidiExporter
import com.melodyflow.app.piano.notation.MusicXmlWriter
import com.melodyflow.app.piano.transcription.MidiTranscriberFactory
import com.melodyflow.app.piano.transcription.SlidingTranscriptionEngine
import com.melodyflow.app.service.MusicService
import java.io.File

/**
 * AI 钢琴谱生成宿主页。绑定 MusicService 取实时播放进度，装配
 * [SlidingTranscriptionEngine]（PCM → 滑窗 → MIDI 事件）驱动瀑布流 + 键盘高亮,
 * 并提供「乐谱」WebView 页（OSMD/MusicXML）与 MIDI/MusicXML 导出。
 *
 * 三个视图：瀑布流(默认) / 钢琴键盘 / 乐谱。
 */
class PianoRollActivity : ComponentActivity() {

    @Volatile
    private var musicService: MusicService? = null
    @Volatile
    private var serviceBound = false

    private lateinit var engine: SlidingTranscriptionEngine
    private val viewModel: PianoRollViewModel by lazy { PianoRollViewModel(engine) }

    private val serviceConnection = object : android.content.ServiceConnection {
        override fun onServiceConnected(name: android.content.ComponentName?, binder: android.os.IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
        }

        override fun onServiceDisconnected(name: android.content.ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 首选 TFLite Basic Pitch，模型缺失时回退占位（保证全链路可跑）
        val transcriber = MidiTranscriberFactory.get(this)
        engine = SlidingTranscriptionEngine(transcriber, TranscriptionConfig.DEFAULT)
        viewModel.setBackend(transcriber.name)

        setContent {
            var currentPosition by remember { mutableStateOf(0L) }
            var currentTitle by remember { mutableStateOf("") }
            var tab by remember { mutableIntStateOf(0) }

            // 实时播放进度轮询（每 250ms）→ 喂给 ViewModel 推键盘高亮 + 播放线
            androidx.compose.runtime.LaunchedEffect(Unit) {
                var i = 0
                while (true) {
                    currentPosition = (musicService?.getCurrentPosition() ?: 0L).toLong()
                    viewModel.updatePosition(currentPosition)
                    if (++i % 10 == 0) {
                        currentTitle = musicService?.currentSongFlow?.value?.name ?: ""
                        android.util.Log.i("PianoDbg", "bound=${musicService != null} pos=$currentPosition")
                    }
                    kotlinx.coroutines.delay(100)
                }
            }
            // 启动实时转录。位置槽由主线程 updatePosition() 写入真实进度：
            // 引擎后台线程直读 musicService.getCurrentPosition() 恒 0（见注 viewModel.runtimePosMs），故改读该槽。
            androidx.compose.runtime.LaunchedEffect(Unit) {
                // 进入页：清音频环缓冲（防上一首残留污染首窗）+ 清聚合音符，让引擎从当前曲干净起点锚定
                runCatching { com.melodyflow.app.piano.audio.PianoCapture.get().clear() }
                viewModel.resetSession(clearRing = false)
                viewModel.startRealtime { viewModel.runtimePosMs }
            }

            val notes by viewModel.notes.collectAsState()
            val activeKeys by viewModel.activeKeys.collectAsState()
            val backendName by viewModel.backendName.collectAsState()

            PianoRollContent(
                notes = notes,
                positionMs = currentPosition,
                activeKeys = activeKeys,
                backendName = backendName,
                currentTitle = currentTitle,
                transcribing = true,
                tabIndex = tab,
                onTabChange = { tab = it },
                onToggleOrientation = {
                    val cur = resources.configuration.orientation
                    requestedOrientation = if (cur == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                },
                onExportMidi = {
                    val f = File(cacheDir, "melodyflow_piano.mid")
                    if (MidiExporter.writeToFile(f, notes)) shareFile(f, "audio/midi")
                },
                onExportMusicXml = {
                    val f = File(cacheDir, "melodyflow_piano.musicxml")
                    if (f.writeText2(MusicXmlWriter.toMusicXml(notes))) shareFile(f, "application/vnd.recordare.musicxml+xml")
                },
                onSeek = { deltaMs ->
                    musicService?.let { svc ->
                        svc.seekTo((currentPosition + deltaMs).toInt().coerceAtLeast(0))
                        viewModel.resetSession(clearRing = false)
                    }
                }
            )
        }

        bindService(
            android.content.Intent(this, MusicService::class.java),
            serviceConnection,
            android.content.Context.BIND_AUTO_CREATE
        )
    }

    private fun shareFile(file: File, mime: String) {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            this, "${packageName}.fileprovider", file
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = mime
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(intent, "分享钢琴谱导出"))
    }

    override fun onDestroy() {
        viewModel.stopRealtime()
        if (serviceBound) {
            runCatching { unbindService(serviceConnection) }
            serviceBound = false
        }
        super.onDestroy()
    }
}

private fun File.writeText2(text: String): Boolean = runCatching { writeText(text) }.isSuccess

@Composable
private fun PianoRollContent(
    notes: List<MidiNote>,
    positionMs: Long,
    activeKeys: Set<Int>,
    backendName: String,
    currentTitle: String,
    transcribing: Boolean,
    tabIndex: Int,
    onTabChange: (Int) -> Unit,
    onToggleOrientation: () -> Unit,
    onExportMidi: () -> Unit,
    onExportMusicXml: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF12101A))
            .statusBarsPadding()
    ) {
        // 顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("AI钢琴谱", color = Color.White, fontSize = 17.sp)
            if (currentTitle.isNotBlank()) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = currentTitle,
                    color = Color(0xFFC9CBDF),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = if (transcribing) "● 转录中" else "● 已停止",
                color = Color(0xFFFFB74D),
                fontSize = 11.sp
            )
            Spacer(Modifier.width(8.dp))
            Text("${backendName}", color = Color(0xFF9EA0B4), fontSize = 11.sp)
        }

        // Tab 切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("联动", "乐谱").forEachIndexed { i, label ->
                Text(
                    text = label,
                    modifier = Modifier
                        .background(
                            color = if (tabIndex == i) Color(0xFF6C5CE7) else Color(0xFF262237),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable { onTabChange(i) }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    color = Color.White,
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.weight(1f))
            if (tabIndex == 1) {
                Text("旋转", color = Color(0xFFFFB74D), fontSize = 12.sp,
                    modifier = Modifier.clickable { onToggleOrientation() }.padding(8.dp))
            }
            Text("导出MIDI", color = Color(0xFF9EA0B4), fontSize = 12.sp,
                modifier = Modifier.clickable { onExportMidi() }.padding(8.dp))
            Text("导出XML", color = Color(0xFF9EA0B4), fontSize = 12.sp,
                modifier = Modifier.clickable { onExportMusicXml() }.padding(8.dp))
        }

        // 内容区
        Box(Modifier.fillMaxSize().padding(top = 10.dp)) {
            when (tabIndex) {
                // 联动视图：上方瀑布流（占满余量）+ 下方键盘（固定高），步步联动
                0 -> Column(Modifier.fillMaxSize()) {
                    PianoRollCanvas(
                        notes = notes,
                        positionMs = positionMs,
                        windowMs = TranscriptionConfig.DEFAULT.audioWindowMs,
                        onSeek = onSeek,
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                    PianoKeyboard(
                        activeKeys = activeKeys,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                    )
                }
                else -> SheetMusicWebView(musicXml = MusicXmlWriter.toMusicXml(notes))
            }
        }
    }
}

/** 乐谱页：WebView 加载本地 OSMD（assets/sheet/osmd.min.js）渲染 MusicXML，离线可用。 */
@Composable
private fun SheetMusicWebView(musicXml: String) {
    val latestXml by rememberUpdatedState(musicXml)
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        // OSMD 就绪后补一次渲染（首帧 evaluateJavascript 可能早于页面加载）
                        view?.evaluateJavascript(
                            "renderMxl(${jsonEscape(latestXml)})", null
                        )
                    }
                }
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // 深色底、透明 WebView，与宿主页面融为一体
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                loadUrl("file:///android_asset/sheet/osmd_sheet.html")
            }
        },
        modifier = Modifier.fillMaxSize(),
        update = { webView ->
            // 资产 HTML 就绪后注入 MusicXML 并渲染
            webView.evaluateJavascript(
                "renderMxl(${jsonEscape(latestXml)})",
                null
            )
        }
    )
}

/** 转义为合法 JS 字符串字面量（直接内联给 evaluateJavascript）。 */
private fun jsonEscape(s: String): String {
    val sb = StringBuilder(s.length + 32)
    sb.append('"')
    for (c in s) {
        when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> sb.append(c)
        }
    }
    sb.append('"')
    return sb.toString()
}