package com.melodyflow.app.glass

import android.content.res.Configuration
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.melodyflow.app.anim.MfSprings
import com.melodyflow.app.glass.liquid.KTGlassSurface

/**
 * 横屏玻璃壳（2026-09-13 横屏重设计批次）
 *
 * 唯一真源：design-glass/prototypes/prototype-landscape-ui.html（用户定稿 v5）。
 *
 * 横屏全局导航策略（用户口径）：
 *  - **Tab 栏 → 左侧竖栏**：玻璃圆角竖排（主页/搜索/资料库），平板横屏下左手拇指
 *    自然托举位，且不再像底栏那样挤压内容高度。
 *  - **侧边栏 → 右侧**：右缘垂直居中玻璃汉堡键唤出抽屉（GlassDrawer fromEnd），
 *    与 Tab 异侧不拥挤。
 *  - 播放器 / 沉浸式为全屏场景，不挂本壳（PlayerActivity 自管）。
 */
internal object LandscapeChrome {
    /** 内容区左侧避让：Tab 竖栏宽 62 + 边距 10 + 呼吸 12 */
    val ContentStartInset: androidx.compose.ui.unit.Dp = 84.dp
    /** 内容区右侧避让：给右缘抽屉把手一段自留列，避免把手压到内容 */
    val ContentEndInset: androidx.compose.ui.unit.Dp = 124.dp
    /** 抽屉把手直径 */
    val HandleSize: androidx.compose.ui.unit.Dp = 44.dp
    /**
     * 把手右缘距屏幕右侧的留白。必须 > MIUI 侧滑返回/手势条吞点区（GestureNav 下
     * 设备实测右缘 ~100px 点击被系统吃掉，把手贴边 10dp=17px 时整键点不开）。
     * 72dp×1.75≈126px，稳稳落在手势区之外。
     */
    val HandleEndMargin: androidx.compose.ui.unit.Dp = 72.dp
    /** Tab 竖栏宽 */
    val RailWidth: androidx.compose.ui.unit.Dp = 62.dp
}

/** 横屏检测：任何非竖屏方向都按横屏壳渲染（平板/折叠态展开同样生效） */
@Composable
internal fun isLandscape(): Boolean {
    val config = LocalConfiguration.current
    return config.orientation == Configuration.ORIENTATION_LANDSCAPE
}

/**
 * 横屏左侧玻璃 Tab 竖栏：竖排三 Tab + 滑动高亮指示条。
 * 与竖屏 BottomTabBar 同一套液态玻璃（KTGlassSurface）与选中色，只是方向转 90°。
 */
@Composable
internal fun LandscapeTabRail(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    KTGlassSurface(
        modifier = Modifier.size(width = LandscapeChrome.RailWidth, height = 196.dp),
        radius = 30.dp
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(4.dp)) {
            // 滑动指示器：随选中 Tab 纵向滑动的高亮胶囊（对应竖屏横向滑动指示器）
            val barH = maxHeight - 8.dp
            val cellH = barH / 3
            val indY by animateDpAsState(
                targetValue = cellH * selectedTab,
                animationSpec = MfSprings.PressDp,
                label = "railIndY"
            )
            Box(
                Modifier
                    .offset(y = indY)
                    .height(cellH)
                    .width(maxWidth - 8.dp)
                    .padding(vertical = 6.dp)
                    .background(GlassTokens.Brand.copy(alpha = 0.17f), RoundedCornerShape(GlassTokens.Radius.Panel))
            )
            Column(modifier = Modifier.fillMaxSize()) {
                TabItem("主页", Glyph.HOME, selectedTab == 0, Modifier.weight(1f)) { onTabSelected(0) }
                TabItem("搜索", Glyph.SEARCH, selectedTab == 1, Modifier.weight(1f)) { onTabSelected(1) }
                TabItem("资料库", Glyph.LIBRARY, selectedTab == 2, Modifier.weight(1f)) { onTabSelected(2) }
            }
        }
    }
}

/**
 * 横屏右缘抽屉把手：垂直居中的玻璃汉堡圆键。
 * 与左 Tab 异侧，避开拇指高频区（横屏双拇指中带在底部，右缘中部为低频操作）。
 */
@Composable
internal fun LandscapeDrawerHandle(onClick: () -> Unit) {
    KTGlassSurface(
        modifier = Modifier.size(LandscapeChrome.HandleSize),
        radius = LandscapeChrome.HandleSize / 2,
        onClick = onClick,
        // 正圆：定向高光在圆周上会退化出两个亮斑，改用环境光（见 GlassHighlight.kt）
        highlightStyle = GlassHighlightRound
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(18.dp)) {
                val ink = GlassTokens.Ink
                val w = size.width
                for (i in 0..2) {
                    val y = w * (0.2f + i * 0.3f)
                    drawLine(ink, Offset(w * 0.15f, y), Offset(w * 0.85f, y), strokeWidth = 2f.dp.toPx())
                }
            }
        }
    }
}

/**
 * 横屏双列内容排布骨架：给首页/搜索/资料库横屏版共用。
 * 左右两列各占一半，列内内容自然堆叠（整体随页面的纵向滚动条滚动）。
 * 注意：骨架高度 wrap-content，可安全放进 verticalScroll 容器。
 */
@Composable
internal fun LandscapeTwoPane(
    modifier: Modifier = Modifier,
    left: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    right: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Row(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.weight(1f),
            content = left
        )
        Spacer(Modifier.width(14.dp))
        Column(
            modifier = Modifier.weight(1f),
            content = right
        )
    }
}
