package com.melodyflow.app.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import com.melodyflow.app.piano.core.MidiNote
import com.melodyflow.app.piano.core.PianoConstants

/**
 * 钢琴卷帘瀑布流（Compose Canvas，天然 60fps）。
 *
 * 布局：
 * - x 轴 = 时间（毫秒），向右流动；y 轴 = 音高（低在下、高在上），按 88 键线性映射。
 * - 已转写音符画成横向色条：x 对齐 start/end 时间，y 对齐 pitch，颜色由 pitch 派生（同音恒同色）。
 * - 白色「播放线」表示当前播放位置，落在线上的音符被高亮描边。
 * - 自动跟随：视窗中心随 [positionMs] 平移，保证播放线落在可视区内的一个固定比例。
 * - 支持横向拖拽 seek [onSeek]（宿主转发给播放器做精确定位）。
 */
@Composable
fun PianoRollCanvas(
    notes: List<MidiNote>,
    positionMs: Long,
    windowMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestSeek by rememberUpdatedState(onSeek)
    Canvas(
        modifier = modifier.pointerInput(windowMs) {
            detectHorizontalDragGestures { _, dragAmount ->
                // 拖一行 ≈ 移动 windowMs 的时长，向右拖 = 前进
                val secPerPx = windowMs.toFloat() / size.width
                val deltaMs = (dragAmount * secPerPx).toLong()
                // 上报位移让宿主 seek，不做本地状态，避免因果混乱
                if (deltaMs != 0L) latestSeek(deltaMs)
            }
        }
    ) {
        val w = size.width
        val h = size.height

        // —— 窗口时间轴（当前显示的时间窗 [windowStartMs, windowStartMs + windowMs]）——
        // 以播放位置为锚：窗口末尾 = max(position, windowMs)，开头 = 末尾 - windowMs
        val windowEndMs = positionMs.coerceAtLeast(windowMs)
        val windowStartMs = windowEndMs - windowMs
        val pxPerMs = w / windowMs.toFloat()

        fun xOf(ms: Long): Float = ((ms - windowStartMs) * pxPerMs).toFloat()

        // —— 音高→y 映射：满高铺 88 键，低音在下 ——
        val keySpan = (PianoConstants.HIGHEST_KEY - PianoConstants.LOWEST_KEY).coerceAtLeast(1)
        fun yOf(pitch: Int): Float {
            val t = (pitch - PianoConstants.LOWEST_KEY).toFloat() / keySpan
            return (1f - t) * h
        }

        // 五线谱分隔线（每半音一根）——用浅色细线暗示音阶网格
        for (p in PianoConstants.LOWEST_KEY..PianoConstants.HIGHEST_KEY) {
            val y = yOf(p)
            // C 键标亮一点，方便定位
            val isC = p % 12 == 0
            drawLine(
                color = if (isC) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.045f),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1f
            )
        }

        // —— 已转写音符 ——
        for (n in notes) {
            if (n.endTimeMs < windowStartMs || n.startTimeMs > windowEndMs) continue // 视窗外裁剪
            val left = xOf(n.startTimeMs)
            val right = xOf(n.endTimeMs)
            val x = left.coerceAtLeast(0f)
            val barW = (right - left).coerceAtLeast(2f)
            var y = yOf(n.pitch)
            // 键盘外/越界音符仍画，只是压回可视高度
            y = y.coerceIn(0f, h - 6f)
            val playing = n.startTimeMs <= positionMs && positionMs < n.endTimeMs
            drawRoundRect(
                color = pitchColor(n.pitch).copy(alpha = if (playing) 1f else 0.78f),
                topLeft = Offset(x, y - 2f),
                size = Size(barW, 5f),
                cornerRadius = CornerRadius(2.5f, 2.5f)
            )
            if (playing) {
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(x, y - 4f),
                    size = Size(barW.coerceAtLeast(4f), 9f),
                    cornerRadius = CornerRadius(3f, 3f),
                    style = Stroke(width = 1.5f)
                )
            }
        }

        // —— 播放线（当前时刻） ——
        val playX = xOf(positionMs).coerceIn(0f, w)
        drawLine(
            color = Color.White.copy(alpha = 0.55f),
            start = Offset(playX, 0f),
            end = Offset(playX, h),
            strokeWidth = 2f
        )
    }
}

/** 由 MIDI 音高派生稳定色相（30°..300° 之间），同音恒同色，和弦和声可辨识。 */
fun pitchColor(pitch: Int): Color = Color.hsv(
    hue = 30f + ((pitch % 24) * 11.25f),
    saturation = 0.72f,
    value = 0.92f
)