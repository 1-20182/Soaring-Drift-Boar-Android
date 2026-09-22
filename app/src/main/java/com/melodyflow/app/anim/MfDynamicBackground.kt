package com.melodyflow.app.anim

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.bumptech.glide.Glide
import com.melodyflow.app.audio.MusicVisualizerEngine
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.ui.view.lga.LgaMotion
import com.melodyflow.app.util.CoverPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

/**
 * MfCoverPaletteCache —— 封面主色三级缓存（URL → [主色, 副色, 强调色]）。
 *
 * 为什么不用 `LruCache`：这里的容量只有个位数，且访问模式是"当前歌单轮播"，
 * 需要的是**访问序淘汰**而非大小加权，`LinkedHashMap(accessOrder=true)` 最贴合且零依赖。
 *
 * 缓存的意义：动态背景每切一首歌就要一次 palette 提取（解码 + 量化，约 10–30ms）。
 * 无缓存时"上一首/下一首"来回切会反复重算；有缓存则瞬时命中。
 */
object MfCoverPaletteCache {

    private const val MAX = 12

    private val lru = object : LinkedHashMap<String, IntArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, IntArray>?): Boolean =
            size > MAX
    }

    @Synchronized
    fun get(url: String): IntArray? = lru[url]

    @Synchronized
    fun put(url: String, colors: IntArray) {
        lru[url] = colors
    }

    /**
     * 提取封面三色（带缓存）。全程离主线程：Glide 解码走 IO，palette 量化走 Default。
     * 失败（无网 / 无封面 / 解码失败）返回 null，调用方回落到品牌色。
     */
    suspend fun load(context: Context, url: String): IntArray? {
        get(url)?.let { return it }
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                // 96px 足够 palette 统计色彩分布；再大只是浪费解码与内存
                Glide.with(context.applicationContext)
                    .asBitmap()
                    .load(url)
                    .override(96, 96)
                    .centerCrop()
                    .submit()
                    .get()
            }.getOrNull()
        } ?: return null

        val scheme = runCatching { CoverPalette.extractScheme(bmp) }.getOrNull() ?: return null
        val out = intArrayOf(scheme.primary, scheme.secondary, scheme.accent)
        put(url, out)
        return out
    }
}

/**
 * MfDynamicBackground —— 动态渐变背景系统（Phase 8）。
 *
 * 三层合成，全部由**封面主色**与**实时音乐能量**驱动：
 *  1. **流动基色**：主色 → 透明 → 强调色的斜向渐变，起止点沿缓慢 Lissajous 轨迹游走（"渐变流动"）；
 *  2. **三个能量光斑**：径向渐变圆，位置各自相位漂移，半径随 energy 扩张（"呼吸扩散"）；
 *     三个光斑分别由 bass / mid / treble 调制亮度——低频沉、高频亮，形成频谱层次（"轻微光晕"）。
 *
 * ## 性能设计（关键）
 * 帧驱动只做一件事：把 `frameMs` 这个 Compose state 写新值。而 `frameMs` 与
 * [MusicVisualizerEngine] 的 `raw*` 字段**都只在 Canvas 的绘制 lambda 里读取**——
 * Compose 会把这类 state 读取登记为「绘制相位依赖」，于是每帧只**失效绘制（draw）**，
 * **完全不触发重组（recomposition）**。这与 `mfBreath` 的做法同源，是官方推荐模式。
 *
 * 另有两点克制：
 *  - `raw*` 是 `@Volatile` 而非 snapshot state，读它本身不会引起任何失效——真正驱动帧的是
 *    `withFrameNanos` 时钟，因此**没有 PCM 数据时依然是一帧一次**、不会漏帧或空转；
 *  - 整体不透明度上限 [MfMotion.BG_MAX_ALPHA] 仅 0.34，且随 energy 缩放：暂停后 energy 衰减到 0，
 *    整层几乎不可见——**不播放时视觉上等同于不存在**，原背景（粉金渐变 + 锐利细节）原样可见，
 *    玻璃依旧有可折射的内容。
 *
 * 尊重系统「减弱动效」：此时不启动帧循环，只渲染一张静止的渐变。
 *
 * @param coverUrl 当前歌曲封面 URL（null = 用兜底品牌色）
 * @param enabled false 时完全不渲染（不占绘制开销）
 * @param intensity 全局强度缩放（1f = 标准）
 */
@Composable
fun MfDynamicBackground(
    coverUrl: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    intensity: Float = 1f
) {
    if (!enabled) return

    val ctx = LocalContext.current
    val loopOn = remember(ctx) { !LgaMotion.loopMotionOff(ctx) }

    var colors by remember { mutableStateOf<IntArray?>(null) }
    LaunchedEffect(coverUrl, enabled) {
        colors = if (coverUrl.isNullOrBlank()) null
        else MfCoverPaletteCache.load(ctx.applicationContext, coverUrl)
    }

    // 帧时钟：仅用于推进"绘制相位"。值在绘制 lambda 内被读取 → 只失效绘制。
    val frameMs = remember { mutableLongStateOf(0L) }
    if (loopOn) {
        LaunchedEffect(Unit) {
            while (true) {
                withFrameNanos { frameMs.value = it / 1_000_000L }
            }
        }
    }

    val c1 = colors?.getOrNull(0)?.let { Color(it) } ?: GlassTokens.Brand
    val c2 = colors?.getOrNull(1)?.let { Color(it) } ?: GlassTokens.Brand2
    val c3 = colors?.getOrNull(2)?.let { Color(it) } ?: GlassTokens.Brand

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w < 2f || h < 2f) return@Canvas

        val t = frameMs.value                       // ← 绘制相位读取#1（时钟）
        val energy = MusicVisualizerEngine.rawEnergy  // ← 绘制相位读取#2（瞬时能量，非 state）
        val bass = MusicVisualizerEngine.rawBass
        val mid = MusicVisualizerEngine.rawMid
        val treble = MusicVisualizerEngine.rawTreble

        // 整层不透明度：静音时近乎透明（BG_IDLE_FLOOR 兜底），播放时随能量浮出
        val layer = MfMotion.BG_MAX_ALPHA * intensity *
            (MfMotion.BG_IDLE_FLOOR + (1f - MfMotion.BG_IDLE_FLOOR) * energy.coerceIn(0f, 1f))
        if (layer <= 0.012f) return@Canvas

        val phase = t * MfMotion.BG_FLOW_SPEED

        // ---------- ① 流动基色：斜向三色渐变，起止点缓慢游走 ----------
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    c1.copy(alpha = layer * 0.55f),
                    Color.Transparent,
                    c3.copy(alpha = layer * 0.45f)
                ),
                start = Offset(
                    x = w * (0.05f + 0.18f * sin(phase)),
                    y = h * (0.0f + 0.10f * cos(phase * 0.7f))
                ),
                end = Offset(
                    x = w * (0.95f - 0.18f * cos(phase * 0.9f)),
                    y = h * (1.0f - 0.10f * sin(phase * 1.1f))
                )
            )
        )

        // ---------- ② 三个能量光斑：位置漂移 + 半径随能量扩张 ----------
        val baseR = minOf(w, h) * 0.55f
        val breath = 1f + bass * MfMotion.BG_BREATH
        val breathe = 1f + energy * MfMotion.BG_BREATH

        // 低频大斑（沉、慢）
        blob(
            color = c1,
            cx = w * (0.28f + 0.18f * sin(phase)),
            cy = h * (0.30f + 0.12f * cos(phase * 1.3f)),
            radius = baseR * breath,
            alpha = layer * MfMotion.BG_BLOB_ALPHA * (0.55f + 0.45f * bass)
        )
        // 中频中斑
        blob(
            color = c2,
            cx = w * (0.74f + 0.16f * cos(phase * 0.8f)),
            cy = h * (0.42f + 0.14f * sin(phase * 1.1f)),
            radius = baseR * 0.82f * breathe,
            alpha = layer * MfMotion.BG_BLOB_ALPHA * (0.45f + 0.45f * mid)
        )
        // 高频小斑（亮、飘）
        blob(
            color = c3,
            cx = w * (0.50f + 0.22f * sin(phase * 0.6f)),
            cy = h * (0.78f + 0.10f * cos(phase * 0.9f)),
            radius = baseR * 0.62f * breathe,
            alpha = layer * MfMotion.BG_BLOB_ALPHA * (0.35f + 0.55f * treble)
        )
    }
}

/** 单个径向柔光斑。alpha ≤ 0 时直接跳过绘制。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.blob(
    color: Color,
    cx: Float,
    cy: Float,
    radius: Float,
    alpha: Float
) {
    if (alpha <= 0.008f || radius <= 1f) return
    val c = Offset(cx, cy)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = alpha.coerceIn(0f, 1f)), Color.Transparent),
            center = c,
            radius = radius
        ),
        radius = radius,
        center = c
    )
}
