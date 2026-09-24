package com.melodyflow.app.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.melodyflow.app.glass.liquid.KTGlassSurface

/** 全局迷你播放器点击导航：各页 MiniPlayerBar 默认通过它进入歌曲详情页 */
internal val LocalOpenMiniPlayer = compositionLocalOf<() -> Unit> { {} }

/**
 * 二级页通用骨架：SubTopBar + 滚动内容 + 顶部状态栏 + 底部浮层（MiniPlayer + 三 Tab）。
 * 所有批次 2/3/4 的二级页都复用它，保证与首页 / 电台详情视觉一致。
 *
 * ⚠️ 统一设计语言（2026-09-23）：内容起始 / 底部留白 / 顶栏内缩 / 左右内边距
 * 全部取自 [GlassTokens.Layout]，**页面不得再自写字面量**。
 * 此前 GlassPlaylistsScreen 单独写 148.dp（比其他页多 44dp）导致内容起始位置不一致，
 * 已收编到本骨架。
 *
 * @param topBarExtra 顶栏下方的额外内容（歌单页的展开搜索框）。**仅用于既有版式特例**，
 *        新页面不应使用——统一性优先。
 */
@Composable
internal fun PageScaffold(
    title: String,
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {},
    onOpenMiniPlayer: () -> Unit = {},
    onSearch: (() -> Unit)? = null,
    topBarExtra: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 内容层：独立滚动，顶部让位给固定顶栏（状态栏 + 顶栏）不随之滚动
        // V27 性能优化：滚动期间冻结 shimmer
        val scaffoldScroll = rememberPageScrollState()
        FreezeShimmerWhileScrolling(scaffoldScroll) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scaffoldScroll)
                .padding(horizontal = GlassTokens.Layout.PageHPad)
                .padding(
                    top = GlassTokens.Layout.PageTop,
                    bottom = GlassTokens.Layout.PageBottom
                )
        ) {
            content()
        }
        } // FreezeShimmerWhileScrolling

        // 顶栏层：与内容层并列，覆盖在滚动内容之上，始终可点
        PageTopBarLayer(title = title, onBack = onBack, onSearch = onSearch) {
            topBarExtra?.invoke()
        }
    }
}

/**
 * 二级 / 三级页顶栏层：固定在顶部、覆盖在滚动内容之上、始终可点。
 *
 * 统一了「`statusBarsPadding` + `Layout.TopBarInset` + `Layout.PageHPad`」这组
 * 曾被各二级页**手抄 7 次**的魔法组合（V24 之前返回键还会与状态栏重合）。
 * 页面根 `Box` 内调用，与内容层并列即可；内容层自行使用
 * `Layout.PageTop / Layout.PageBottom` 让位。
 *
 * @param extra 顶栏正下方的附加内容（歌单页的展开搜索框）。**仅用于既有版式特例**。
 */
@Composable
internal fun BoxScope.PageTopBarLayer(
    title: String,
    onBack: () -> Unit,
    onSearch: (() -> Unit)? = null,
    extra: (@Composable ColumnScope.() -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = GlassTokens.Layout.TopBarInset)
            .padding(horizontal = GlassTokens.Layout.PageHPad)
    ) {
        Column {
            SubTopBar(title = title, onBack = onBack, onSearch = onSearch)
            extra?.invoke(this)
        }
    }
}

// ==================================================================
// 封面配色（对应原型 .cov.c1 ~ .cov.c5）
// ==================================================================

// token-audit-exempt-begin 封面调色板是**内容数据**（原型 .cov.c1~c5 的配色表），
// 等价于"图片像素"，不是设计令牌；同类的还有 GlassTheme 的背景预设配色。
// 审计脚本按本标记对成对区间免检，勿在标记区间内添加 UI 样式色。
internal val COVER_PALETTE: List<List<Color>> = listOf(
    listOf(Color(0xFFFFB27A), Color(0xFFFF8FB1)),
    listOf(Color(0xFF9B8CFF), Color(0xFF7AC8EB)),
    listOf(Color(0xFF7A63C4), Color(0xFF9B8CFF)),
    listOf(Color(0xFF7AC8EB), Color(0xFF8FD9B6)),
    listOf(Color(0xFFFF9F5A), Color(0xFFE0709A))
)
// token-audit-exempt-end

internal fun coverColors(i: Int): List<Color> = COVER_PALETTE[i.mod(COVER_PALETTE.size)]

/** 带细白边的封面：在透明玻璃上读起来像独立专辑封面 */
@Composable
internal fun CoveredCover(
    modifier: Modifier,
    corner: androidx.compose.ui.unit.Dp,
    colors: List<Color>
) {
    Box(
        modifier = modifier
            .background(Brush.linearGradient(colors), RoundedCornerShape(corner))
            .clip(RoundedCornerShape(corner))
    ) {
        Box(
            Modifier
                .matchParentSize()
                .background(GlassTokens.CoverHairline, RoundedCornerShape(corner))
        )
    }
}

// ==================================================================
// 列表行 / 开关行 / 标签 / 进度条
// ==================================================================

@Composable
internal fun ListRow(
    title: String,
    desc: String? = null,
    glyph: Glyph? = null,
    tint: Color = GlassTokens.Brand,
    trailing: @Composable () -> Unit = { ArrowRight() },
    trailingText: String? = null,
    showDivider: Boolean = true,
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
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (glyph != null) {
                GlyphIcon(glyph = glyph, tint = tint, size = 34.dp, corner = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = GlassTokens.Type.RowTitle,
                    color = GlassTokens.Ink
                )
                if (desc != null) {
                    Spacer(Modifier.height(1.dp))
                    Text(text = desc, style = GlassTokens.Type.Micro, color = GlassTokens.InkSub)
                }
            }
            Spacer(Modifier.width(6.dp))
            if (trailingText != null) {
                Text(
                    text = trailingText,
                    style = GlassTokens.Type.Label,
                    color = GlassTokens.Brand
                )
            } else {
                trailing()
            }
        }
        if (showDivider) {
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
internal fun SwitchRow(
    title: String,
    desc: String? = null,
    glyph: Glyph? = null,
    initialOn: Boolean = false,
    showDivider: Boolean = true,
    onChange: (Boolean) -> Unit = {}
) {
    var on by remember { mutableStateOf(initialOn) }
    ListRow(
        title = title,
        desc = desc,
        glyph = glyph,
        showDivider = showDivider,
        trailing = {
            val track = if (on) GlassTokens.Brand else GlassTokens.TrackIdle
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(22.dp)
                    .background(track, RoundedCornerShape(percent = 50))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        on = !on
                        onChange(on)
                    }
                    .padding(2.dp),
                contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .background(GlassTokens.OnBrand, RoundedCornerShape(percent = 50))
                )
            }
        },
        onClick = {
            on = !on
            onChange(on)
        }
    )
}

@Composable
internal fun ChipRow(
    chips: List<String>,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        chips.forEach { Chip(text = it) }
    }
}

@Composable
internal fun Chip(text: String) {
    Box(
        modifier = Modifier
            .background(GlassTokens.BrandSurface, RoundedCornerShape(GlassTokens.Radius.Chip))
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text = text, style = GlassTokens.Type.Label, color = GlassTokens.Brand)
    }
}

@Composable
internal fun LinearProgress(percent: Float) {
    // 胶囊圆角一律用 percent = 50（自动取自身高度一半），**不要**写 4.dp 这种"高度的一半"字面量：
    // 它是几何关系而非设计取值，写死会在改高度时错位，且会污染令牌审计。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(7.dp)
            .background(GlassTokens.TrackSubtle, RoundedCornerShape(percent = 50))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(percent.coerceIn(0f, 1f))
                .height(7.dp)
                .background(
                    Brush.horizontalGradient(listOf(GlassTokens.Brand, GlassTokens.Brand2)),
                    RoundedCornerShape(percent = 50)
                )
        )
    }
}

@Composable
internal fun SegmentedBar(segments: List<Pair<Float, Color>>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(RoundedCornerShape(percent = 50))
    ) {
        segments.forEach { (frac, color) ->
            Box(
                modifier = Modifier
                    .weight(frac.coerceAtLeast(0.001f))
                    .fillMaxHeight()
                    .background(color)
            )
        }
    }
}

@Composable
internal fun PillButton(
    text: String,
    ghost: Boolean = false,
    onClick: () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .background(
                if (ghost) GlassTokens.GhostSurface else GlassTokens.Brand,
                RoundedCornerShape(GlassTokens.Radius.Field)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = GlassTokens.Type.Label,
            color = if (ghost) GlassTokens.Ink else GlassTokens.OnBrand
        )
    }
}

/** 玻璃输入框：链接导入 / 文字导入等表单用（浅白底、圆角、品牌色光标） */
/**
 * V27-3：登录平台选择弹窗（设置页 / 资料库登录卡共用）。
 * 玻璃 UI 重写时 QQ 音乐登录入口曾整体丢失（QqLoginActivity 本体完整可用），
 * 此弹窗恢复双平台入口：0=网易云 1=QQ 音乐。
 */
@Composable
internal fun LoginPlatformPicker(
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("选择登录平台", style = GlassTokens.Type.Title2, color = GlassTokens.Ink)
                Spacer(Modifier.height(6.dp))
                Text("登录凭证仅保存在本机，用于同步歌单与收藏",
                    style = GlassTokens.Type.Caption, color = GlassTokens.InkSub, textAlign = TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                PillButton("网易云音乐（推荐）") { onPick(0) }
                Spacer(Modifier.height(9.dp))
                PillButton("QQ 音乐（扫码登录）") { onPick(1) }
                Spacer(Modifier.height(9.dp))
                PillButton("取消", ghost = true) { onDismiss() }
            }
        }
    }
}

@Composable
internal fun GlassInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean = true,
    minLines: Int = 1
) {    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(GlassTokens.FieldSurface, RoundedCornerShape(GlassTokens.Radius.Field))
            .padding(horizontal = 13.dp, vertical = 11.dp)
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = GlassTokens.Type.Body.fontSize,
                color = GlassTokens.Ink,
                // V26：输入框也走全局字体
                fontFamily = GlassGlobalFont.currentFamily()
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(GlassTokens.Brand),
            modifier = Modifier.fillMaxWidth()
        ) { inner ->
            if (value.isEmpty()) {
                Text(placeholder, style = GlassTokens.Type.Body, color = GlassTokens.Ink3, maxLines = if (singleLine) 1 else 2)
            }
            inner()
        }
    }
}

/** 圆形玻璃汉堡键（主页 / 资料库左上角，点击开左侧抽屉） */
@Composable
internal fun HamburgerButton(onClick: () -> Unit) {
    // ponytail: 悬浮按钮属治理原则允许用玻璃的浮动层,统一走 KTGlassSurface(自动按设备降级)
    KTGlassSurface(
        modifier = Modifier.size(38.dp),
        radius = 19.dp,
        onClick = onClick
    ) {
        // V24 修复：内层 Box 必须 fillMaxSize 才能真正以 38dp 玻璃面为参考系居中，
        // 否则 wrap-content 的 Box 会让 18dp Canvas 贴左上角 → 图标不居中且线条被裁切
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

/** 二维码占位（黑白棋盘格，原型反馈页用） */
@Composable
internal fun QrBox(dim: androidx.compose.ui.unit.Dp) {
    Canvas(modifier = Modifier.size(dim)) {
        val n = 8
        val cell = size.width / n
        for (r in 0 until n) {
            for (c in 0 until n) {
                val dark = ((r + c) % 2 == 0)
                drawRect(
                    color = if (dark) GlassTokens.Ink else GlassTokens.OnBrand,
                    topLeft = Offset(c * cell, r * cell),
                    size = androidx.compose.ui.geometry.Size(cell, cell)
                )
            }
        }
    }
}
