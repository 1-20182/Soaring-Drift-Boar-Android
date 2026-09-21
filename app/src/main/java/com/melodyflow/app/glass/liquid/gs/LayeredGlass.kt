package com.melodyflow.app.glass.liquid.gs

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import com.melodyflow.app.glass.LocalGlassBackdrop
import com.melodyflow.app.glass.LocalGlassShimmerFrozen
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/** AGSL 着色器预算：同屏共享 shader 实例数；满额后新玻璃自动退回 Canvas 兜底。 */
object ShaderBudget {
    private val live = AtomicInteger(0)
    val active: Int get() = live.get()

    fun tryAcquire(): Boolean {
        val n = live.incrementAndGet()
        return if (n <= GlassSystem.MAX_CONCURRENT_SHADERS) true else {
            live.decrementAndGet()
            false
        }
    }

    fun release() {
        if (live.get() > 0) live.decrementAndGet()
    }
}

/**
 * 一个玻璃面的液态渲染状态 —— 跨帧持有，避免每帧重建。
 * - [backdrop]：真实背景位图（降采样），喂 AGSL 做折射采样；空则 Canvas 兜底。
 * - spec 目标 = 手指位置，渲染位置 rSpec 在 drawBehind 里做指数平滑（跟手软跟随）。
 * - [placeX/Y]：玻璃窗口偏移，使折射采样对齐真实背景像素。
 */
private class LiquidMercury(
    val backdrop: Bitmap?,
    val breathing: Boolean
) {
    val shader: AGSLOverlay? = if (GlassLiquidShader.supported) GlassLiquidShader.create(backdrop) else null

    // 手指目标（归一化）
    var specTargetX by mutableFloatStateOf(0.24f)
    var specTargetY by mutableFloatStateOf(0.22f)
    // 渲染位置（平滑）
    var rX by mutableFloatStateOf(0.24f)
    var rY by mutableFloatStateOf(0.22f)
    // 窗口偏移
    var placeX by mutableFloatStateOf(-1f)
    var placeY by mutableFloatStateOf(-1f)
}

/**
 * 液态玻璃修饰剂 —— 统一 7 层管线中「非 Haze 层」的集合：
 * 折射(3) / 动态高光(4) / 内辉光(5) / 边缘聚光(6) / 噪声(7) / 呼吸(9)。
 *
 * 追加在容器已 clip 之后 → 位于 Haze 模糊层(1,2)之上、内容之下。
 *
 * @param style        本档玻璃样式（[GlassSystem]）
 * @param radius       圆角（边缘聚光 SDF 用）
 * @param fusionColor  封面/背景融合辉光色；空用样式默认。
 * @param breathing    是否响应 [GlassClock] 呼吸（音乐相关浮层建议 true）
 */
@Composable
fun Modifier.gsLiquid(
    style: GlassStyle,
    radius: Dp,
    fusionColor: Color? = null,
    breathing: Boolean = true
): Modifier {
    val backdropBmp = LocalGlassBackdrop.current?.blurSmall
    val backdrop = remember(backdropBmp) { backdropBmp?.let { downsampleForShader(it, 720) } }
    val m = remember(backdrop) { LiquidMercury(backdrop, breathing = true) }
    // 组成期读冻结标志：scrolling 切换会重组本节点（廉价），drawBehind 用闭包捕获的最新值。
    val frozen = LocalGlassShimmerFrozen.current
    val animating = breathing && !frozen

    // 持有（并释放）一席 AGSL shader 预算：贯穿该玻璃面生命周期
    DisposableEffect(m) {
        val held = ShaderBudget.tryAcquire()
        onDispose { if (held) ShaderBudget.release() }
    }

    return this
        .onGloballyPositioned { c ->
            val p = c.positionInWindow()
            m.placeX = p.x
            m.placeY = p.y
        }
        .pointerInput(m) {
            // 触摸跟手：点按即时落位 + 拖动连续跟随（液态反光跟随手指）。取局部尺寸用 w/h 规避 PressGestureScope 缺 size。
            val w = size.width.toFloat().coerceAtLeast(1f)
            val h = size.height.toFloat().coerceAtLeast(1f)
            detectTapGestures(onPress = { o ->
                m.specTargetX = (o.x / w).coerceIn(0f, 1f)
                m.specTargetY = (o.y / h).coerceIn(0f, 1f)
            })
        }
        .pointerInput(m) {
            val w = size.width.toFloat().coerceAtLeast(1f)
            val h = size.height.toFloat().coerceAtLeast(1f)
            detectDragGestures { change, _ ->
                change.consume()
                m.specTargetX = (change.position.x / w).coerceIn(0f, 1f)
                m.specTargetY = (change.position.y / h).coerceIn(0f, 1f)
            }
        }
        .drawBehind {
            // 指数平滑（跟手软跟随）
            m.rX += (m.specTargetX - m.rX) * 0.18f
            m.rY += (m.specTargetY - m.rY) * 0.18f

            // 不播放/滚动时全部静止：不读任何 snapshot 时序状态 → 本层只在初始/失效时重绘（省 CPU/GPU）。
            val pulse = if (animating) GlassClock.pulse else 0f
            val time = if (animating) GlassClock.now else 0L
            val glowCol = fusionColor ?: style.glowColor
            val pMotion = pulse

            if (m.shader != null && !frozen && m.placeX >= 0f && m.placeY >= 0f) {
                val s = m.shader!!
                val ox = m.placeX
                val oy = m.placeY
                s.setGeometry(size.width, size.height, radius.toPx(), ox, oy)
                s.setAppearance(
                    strength = 0.72f,
                    refr = style.refraction,
                    edge = style.edgeLight,
                    glowAmt = style.glowStrength,
                    glowColor = glowCol,
                    spec = style.specularStrength
                )
                s.setMotion(m.rX, m.rY, pMotion, time, style.noiseFactor)

                val paint = AGSLOverlay.paintFor(s)
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
                }
            } else {
                // ---- Canvas 兜底：边缘聚光 + 跟手高光 + 内辉光 ----
                val center = Offset(size.width / 2f, size.height / 2f)
                val edgeStroke = radius.toPx().coerceAtLeast(1f) * 0.9f

                // 层6 边缘聚光（左上光源渐变，越靠边越亮）
                drawRoundRect(
                    brush = Brush.linearGradient(
                        start = Offset(0f, 0f),
                        end = Offset(size.width, size.height),
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = (style.edgeLight * (1f + pMotion)).coerceIn(0f, 0.9f)),
                            0.55f to Color.White.copy(alpha = style.edgeLight * 0.35f),
                            1f to Color.White.copy(alpha = style.edgeLight * 0.16f)
                        )
                    ),
                    topLeft = Offset(edgeStroke * 0.3f, edgeStroke * 0.3f),
                    size = Size(size.width - edgeStroke * 0.6f, size.height - edgeStroke * 0.6f),
                    cornerRadius = CornerRadius((radius.toPx() * 0.85f).coerceAtLeast(0.01f)),
                    style = Stroke(width = edgeStroke, cap = StrokeCap.Round)
                )

                // 层4 跟手镜面高光（软径向）
                val specCenter = Offset(m.rX * size.width, m.rY * size.height)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            Color.White.copy(alpha = (style.specularStrength * 0.35f * (1f + pMotion)).coerceIn(0f, 0.5f)),
                            Color.Transparent
                        )
                    ),
                    radius = size.width * 0.30f,
                    center = specCenter
                )

                // 层5 内辉光（融合色，中央柔和）
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(glowCol.copy(alpha = style.glowStrength * 0.22f), Color.Transparent)
                    ),
                    radius = min(size.width, size.height) * 0.55f,
                    center = center
                )
            }
        }
}