package com.melodyflow.app.anim

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.bumptech.glide.Glide
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.util.CoverPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
 * MfDynamicBackground —— **静态**封面色渐变背景（2026-09-22 性能大改）。
 *
 * 历史：Phase 8 版本是「60fps withFrameNanos 帧循环 + 3 个能量光斑漂移 + 实时音乐能量调制」，
 * 属逐帧连续动画，是首页玻璃壳卡顿的主要来源之一。本次改为**完全静态**：
 *
 *  - **无任何逐帧循环**：移除 `withFrameNanos` 时钟与 `frameMs` state；
 *  - **不读 `MusicVisualizerEngine.raw*`**：不再随音乐能量呼吸/扩张；
 *  - **绘制只发生在换封面时**：`colors` 是普通 `mutableStateOf`，仅 `coverUrl` 变化触发重组重绘，
 *    平时零绘制开销、零重组；
 *  - 仅一张**固定起止点的斜向三色线性渐变 + 一枚固定柔光斑**，色调取自封面主色（无封面回落品牌色）。
 *
 * 视觉上仍保留"液态玻璃背后有柔和色彩衬底"的观感，但不再消耗任何帧时间预算。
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
    var colors by remember { mutableStateOf<IntArray?>(null) }
    LaunchedEffect(coverUrl, enabled) {
        colors = if (coverUrl.isNullOrBlank()) null
        else MfCoverPaletteCache.load(ctx.applicationContext, coverUrl)
    }

    val c1 = colors?.getOrNull(0)?.let { Color(it) } ?: GlassTokens.Brand
    val c2 = colors?.getOrNull(1)?.let { Color(it) } ?: GlassTokens.Brand2
    val c3 = colors?.getOrNull(2)?.let { Color(it) } ?: GlassTokens.Brand

    // 静态不透明度：取上限的一半作为常驻柔彩，不随播放/能量变化。
    val layer = (MfMotion.BG_MAX_ALPHA * intensity * 0.6f).coerceIn(0f, 1f)

    // 整层为纯静态绘制：draw lambda 内不读任何 state / 不读 raw*，仅换封面重组时重绘一次。
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w < 2f || h < 2f) return@Canvas

        // 斜向三色渐变（固定起止点，无 Lissajous 游走）
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    c1.copy(alpha = layer * 0.55f),
                    Color.Transparent,
                    c3.copy(alpha = layer * 0.45f)
                ),
                start = Offset(x = w * 0.05f, y = 0f),
                end = Offset(x = w * 0.95f, y = h)
            )
        )
        // 单枚静态柔光（固定中心 / 半径 / alpha，无呼吸、无漂移）
        val r = minOf(w, h) * 0.55f
        blob(c2, w * 0.5f, h * 0.45f, r, layer * MfMotion.BG_BLOB_ALPHA * 0.6f)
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
