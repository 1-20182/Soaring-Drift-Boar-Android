package com.melodyflow.app.piano.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.melodyflow.app.piano.core.PianoConstants

/**
 * 88 键钢琴键盘（Compose Canvas 绘制，天然满足 60fps）。
 *
 * - 白键按 88 键线性排布，黑键叠在白键之间的接缝处（缩进绘制）。
 * - 支持多点高亮：从 [activeKeys] 结合 [mirrorPitch] 映射出按下的键，统一染亮色。
 * - 键盘高度随容器，黑键宽约白键 0.6、高约 0.62。
 *
 * 布局细节：白键宽度按「标准钢琴 52 白键」均分（黑键不占独立格）。
 */
@Composable
fun PianoKeyboard(
    activeKeys: Set<Int>,
    keyColor: Color = Color(0xFFF5F4FA),
    activeColor: Color = Color(0xFF6C5CE7),
    blackActiveColor: Color = Color(0xFF4B3B9E),
    modifier: Modifier = Modifier
) {
    val whiteKeyColor = keyColor
    val blackKeyColor = Color(0xFF232330)
    Canvas(modifier = modifier.fillMaxWidth().height(180.dp).let { it }) {
        val w = size.width
        val h = size.height

        // 先数白键
        val whitePitches = ArrayList<Int>()
        for (p in PianoConstants.LOWEST_KEY..PianoConstants.HIGHEST_KEY) {
            if (!PianoConstants.isBlackKey(p)) whitePitches.add(p)
        }
        val whiteW = w / whitePitches.size
        val whiteIndexByPitch = HashMap<Int, Int>()
        whitePitches.forEachIndexed { idx, p -> whiteIndexByPitch[p] = idx }

        // 白键：全部先画，被激活的染色
        for (p in whitePitches) {
            val idx = whiteIndexByPitch[p]!!
            val left = idx * whiteW
            val active = p in activeKeys
            drawRoundRect(
                color = if (active) activeColor else whiteKeyColor,
                topLeft = Offset(left + 1f, 0f),
                size = Size(whiteW - 2f, h),
                cornerRadius = CornerRadius(4f, 4f)
            )
            // 底部音名（仅 C 键标注）
            if (p % 12 == 0 && p in 24..84) {
                drawCircle(
                    color = if (active) Color.White.copy(alpha = 0.8f) else Color(0xFF9B95A8),
                    radius = 6f,
                    center = Offset(left + whiteW / 2f, h - 10f)
                )
            }
        }

        // 黑键：只画在白键左半缝，画在白键之上
        val blackW = whiteW * 0.62f
        val blackH = h * 0.62f
        for (p in PianoConstants.LOWEST_KEY..PianoConstants.HIGHEST_KEY) {
            if (!PianoConstants.isBlackKey(p)) continue
            // 找它左侧最近的白键作为锚点
            val leftWhite = (p - 1).downTo(PianoConstants.LOWEST_KEY)
                .firstOrNull { !PianoConstants.isBlackKey(it) } ?: continue
            val lwIdx = whiteIndexByPitch[leftWhite] ?: continue
            val left = lwIdx * whiteW + whiteW - blackW / 2f
            val active = p in activeKeys
            drawRoundRect(
                color = if (active) blackActiveColor else blackKeyColor,
                topLeft = Offset(left, 0f),
                size = Size(blackW, blackH),
                cornerRadius = CornerRadius(3f, 3f)
            )
        }
    }
}