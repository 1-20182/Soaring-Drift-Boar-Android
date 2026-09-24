package com.melodyflow.app.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.data.SourceConnectivityProbe
import com.melodyflow.app.data.SourceStatus
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.MusicSourceManager
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 性能测试（2026-09-21，用户接入侧边栏）：
 *  1) 界面渲染帧率 FPS —— withFrameNanos 逐帧计时，滚动平均 + 最近 60 帧条形图；
 *  2) 音源测速 + 连通 —— 复用 [SourceConnectivityProbe]，逐源真实搜索 + 取可播地址；
 *  3) 基础信息 + 内存 —— Build 字段 + ActivityManager.MemoryInfo + 进程 PSS/Java 堆。
 * 纯展示页，无新增网络实现。
 */
@Composable
fun GlassPerformanceScreen(
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}
) {
    val ctx = LocalContext.current
    PageScaffold(title = "性能测试", selectedTab = selectedTab, onTabSelected = onTabSelected, onBack = onBack) {
        Section(title = "界面渲染帧率") {
            FpsCard()
        }
        Section(title = "音源测速与连通") {
            SourceSpeedCard(ctx)
        }
        Section(title = "基础信息") {
            DeviceInfoCard()
        }
        Section(title = "内存") {
            MemoryCard(ctx)
        }
    }
}

// ----------------------------------------------------------------
// 1) 界面渲染 FPS
// ----------------------------------------------------------------
@Composable
private fun FpsCard() {
    // ponytail: ring buffer(60) 存最近帧速。测试页自有状态，重组只扫本卡，不影响其它页。
    var fps by remember { mutableFloatStateOf(0f) }
    var lastSamples by remember { mutableStateOf<List<Float>>(emptyList()) }

    LaunchedEffect(Unit) {
        val ring = FloatArray(60)
        var ringSum = 0f
        var ringCount = 0
        var idx = 0
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dtMs = (now - last) / 1_000_000f
                    // 过滤明显停顿帧，避免切走/卡顿污染均值
                    if (dtMs in 1f..200f) {
                        val f = 1000f / dtMs
                        // 环形缓冲：满环时先扣除将被覆盖的那一帧，再统一计入新帧。
                        // ⚠️ 曾经的写法只在满环时 `ringSum -= ring[idx]` 却漏掉 `+= f`，
                        // 于是 sum 单边递减、FPS 逐步跑成负数（真机实测 -218 FPS）。
                        if (ringCount < ring.size) {
                            ringCount++
                        } else {
                            ringSum -= ring[idx]
                        }
                        ringSum += f
                        ring[idx] = f
                        idx = (idx + 1) % ring.size
                        fps = ringSum / ringCount
                    }
                }
                last = now
            }
            if (idx % 8 == 0) {
                val snapshot = ArrayList<Float>(ringCount)
                for (k in 0 until ringCount) snapshot.add(ring[k])
                lastSamples = snapshot
            }
        }
    }

    val ok = fps >= 55f
    val mid = fps >= 30f
    val meterColor = if (ok) GlassTokens.Success else if (mid) GlassTokens.Brand else GlassTokens.Danger
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = "%d FPS".format(fps.roundToInt()),
                style = GlassTokens.Type.Hero,
                color = meterColor
            )
            Spacer(Modifier.height(2.dp))
            Text("最近 %d 帧平均".format(lastSamples.size), style = GlassTokens.Type.Micro, color = GlassTokens.InkSub)
        }
        Text(
            when {
                lastSamples.isEmpty() -> "采样中…"
                ok -> "流畅"
                mid -> "一般"
                else -> "卡顿"
            },
            fontSize = GlassTokens.Type.Body.fontSize,
            fontWeight = FontWeight.W800,
            color = meterColor
        )
    }
    Spacer(Modifier.height(8.dp))
    if (lastSamples.isNotEmpty()) {
        Canvas(modifier = Modifier.fillMaxWidth().height(48.dp)) {
            val w = size.width
            val h = size.height
            val n = lastSamples.size
            val slot = w / n
            val baseH = h - 6.dp.toPx()
            lastSamples.forEachIndexed { i, v ->
                val bh = (v / 60f).coerceIn(0f, 1f) * baseH
                if (bh > 0f) {
                    val c = if (v >= 55f) GlassTokens.Success else if (v >= 30f) GlassTokens.Brand else GlassTokens.Danger
                    drawRoundRect(
                        color = c,
                        topLeft = Offset(i * slot + slot * 0.2f, h - bh),
                        size = Size(slot * 0.6f, bh),
                        cornerRadius = CornerRadius(slot * 0.3f, slot * 0.3f)
                    )
                }
            }
            drawLine(
                color = GlassTokens.Ink3.copy(alpha = 0.35f),
                start = Offset(0f, h - baseH),
                end = Offset(w, h - baseH),
                strokeWidth = 1.dp.toPx()
            )
        }
    }
}

// ----------------------------------------------------------------
// 2) 音源测速 + 连通
// ----------------------------------------------------------------
@Composable
private fun SourceSpeedCard(ctx: Context) {
    var statuses by remember { mutableStateOf<Map<String, SourceStatus>>(emptyMap()) }
    var testing by remember { mutableStateOf(setOf<String>()) }
    val scope = rememberCoroutineScope()
    val visible = remember {
        MusicSource.entries.filter { !it.isSealed || MusicSourceManager.isPluginEnabled(it) }
    }
    fun testOne(src: MusicSource) {
        if (src.server in testing) return
        testing = testing + src.server
        scope.launch {
            val st = SourceConnectivityProbe.probe(ctx, src)
                ?: SourceStatus(src, false, 0, "暂无实现")
            statuses = statuses + (src.server to st)
            testing = testing - src.server
        }
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 2.dp)) {
            visible.forEachIndexed { index, src ->
                val isTesting = src.server in testing
                val st = statuses[src.server]
                val statusText = when {
                    isTesting -> "测速中…"
                    st == null -> "未测"
                    st.ok -> "连通 · ${st.elapsedMs}ms"
                    else -> "失败 · ${st.elapsedMs}ms"
                }
                val okColor = GlassTokens.Success
                val badColor = GlassTokens.Danger
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { testOne(src) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        src.displayName,
                        fontSize = GlassTokens.Type.Title3.fontSize,
                        fontWeight = FontWeight.W700,
                        color = GlassTokens.Ink,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(6.dp))
                    when {
                        isTesting -> Text("测速中…", fontSize = GlassTokens.Type.Caption.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.Brand)
                        st == null -> PillButton("测速", ghost = true) { testOne(src) }
                        else -> Text(statusText, fontSize = GlassTokens.Type.Label.fontSize, fontWeight = FontWeight.W800,
                            color = if (st.ok) okColor else badColor)
                    }
                }
                if (index != visible.lastIndex) {
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(GlassTokens.Divider))
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("全部测速") { visible.forEach { testOne(it) } }
        PillButton("清空", ghost = true) { statuses = emptyMap() }
    }
    Spacer(Modifier.height(6.dp))
    Text("逐源真实「搜索 + 取可播地址」，测到即真能播；只在点击时才发起请求", fontSize = GlassTokens.Type.Micro.fontSize, color = GlassTokens.InkSub)
}

// ----------------------------------------------------------------
// 3) 基础信息
// ----------------------------------------------------------------
@Composable
private fun DeviceInfoCard() {
    val info = remember {
        listOf(
            "品牌" to (Build.MANUFACTURER ?: "-"),
            "型号" to (Build.MODEL ?: ""),
            "设备代号" to (Build.DEVICE ?: ""),
            "系统版本" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ABI" to Build.SUPPORTED_ABIS.joinToString(" / ")
        )
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            info.forEachIndexed { index, (k, v) ->
                InfoRow(k, v, if (index == info.lastIndex) null else GlassTokens.Divider)
            }
        }
    }
}

// ----------------------------------------------------------------
// 4) 内存
// ----------------------------------------------------------------
@Composable
private fun MemoryCard(ctx: Context) {
    var tick by remember { mutableStateOf(0) }
    val data = remember(tick) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        runCatching { am.getMemoryInfo(mi) }
        val heapMax = Runtime.getRuntime().maxMemory()
        val heapUsed = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
        val dbg = Debug.MemoryInfo()
        runCatching { Debug.getMemoryInfo(dbg) }
        val availPct = if (mi.totalMem > 0) (mi.availMem * 100f / mi.totalMem).toInt() else 0
        listOf(
            "系统总内存" to fmtSize(mi.totalMem),
            "可用内存" to "${fmtSize(mi.availMem)}（${availPct}%）",
            "低内存告警" to (if (mi.lowMemory) "是（低内存运行）" else "否"),
            "App 占用(PSS)" to fmtSize(dbg.getTotalPss().toLong() * 1024),
            "Java 堆占用" to "${fmtSize(heapUsed)} / ${fmtSize(heapMax)}"
        )
    }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            data.forEachIndexed { index, (k, v) ->
                InfoRow(k, v, if (index == data.lastIndex) null else GlassTokens.Divider)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    PillButton("刷新内存") { tick++ }
}

@Composable
private fun InfoRow(label: String, value: String, divider: Color?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = GlassTokens.Type.Body.fontSize, fontWeight = FontWeight.W700, color = GlassTokens.InkSub,
            modifier = Modifier.weight(0.42f))
        Text(value, fontSize = GlassTokens.Type.Body.fontSize, color = GlassTokens.Ink, modifier = Modifier.weight(0.58f))
    }
    if (divider != null) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(divider))
    }
}

private fun fmtSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var v = bytes.toDouble()
    var u = 0
    while (v >= 1024 && u < units.lastIndex) { v /= 1024; u++ }
    return "%.1f %s".format(v, units[u])
}