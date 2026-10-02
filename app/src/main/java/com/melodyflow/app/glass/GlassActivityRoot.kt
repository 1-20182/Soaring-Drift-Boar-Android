package com.melodyflow.app.glass

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.melodyflow.app.glass.operit.OperitTheme

/**
 * 非主页 Activity 的玻璃根 —— 让老层页面（`ui/` 包下的 Activity）"站在玻璃上"。
 *
 * ## 为什么需要它
 * 玻璃环境的三个前提件此前只挂在 [GlassHomeActivity] 上：本地 backdrop、[OperitTheme] 主题根、
 * 背景层 / 内容层的并列接线。老层 Activity 直接 `setContent { GlassCard(…) }` 只会画出白片
 * —— 因为没有 backdrop 可采样。本组件把这三个前提件抽成一个可复用的根，
 * 页面接入后与主页共享同一套 [GlassTokens] 取值、同一套玻璃材质、同一个背景源。
 *
 * ## 接线纪律（照 Operit `Theme.kt`，勿改）
 * `backgroundContent` 只放背景，**绝不放内容**：kyant 的 `layerBackdrop` 捕获这一层，
 * 玻璃卡从中采样；若内容混进捕获层，HWUI 渲染节点会自引用 → RenderThread 爆栈 SIGSEGV。
 * 内容必须是与捕获层并列的兄弟节点（由 [OperitTheme] 内部保证，本组件不重复接线）。
 *
 * ## 背景源（与主页严格同源）
 * 优先复用 [GlassHomeActivity] 维护的 App 级 pending 背景 —— **同一个 Bitmap 实例**，
 * 因此命中同一个 [GlassBackdropCache] 条目，不重复做 CPU 模糊；
 * 未选自定义背景时 `source = null` → 极浅冷白渐变（2026-09-28 起默认壁纸已退役）。
 * 参数取值也照抄主页：**只有图片预设才 vibrant**，保证同一张图在两处走同一条渲染管线。
 */
@Composable
fun GlassActivityRoot(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    // 背景源在本页生命周期内视为不变：切换背景发生在主页 / 外观页，返回本页时会重建整个 Composable。
    // 2026-09-28：默认壁纸已退役 → 未选自定义图时 source = null，走极浅冷白渐变（纯代码绘制）。
    //
    // ⚠️ 同时修掉一处**与主页的口径分裂**：原实现是 `vibrant = source != null`，
    // 于是本页（以及所有走本根的老层页面）的**普通自定义背景**也被送进「鲜艳管线」
    // （不降饱和、无白蒙层，可读性保障弱）；而主页对同一张图走的是「调性管线」
    // （降饱和 0.62 + 42% 白蒙层）。同一张背景在两处呈现两种观感 —— 现已按主页口径
    // 分开判定：只有**图片预设**（pendingVibrant）才走鲜艳管线。
    val vibrantBg = remember { GlassHomeActivity.pendingVibrantBackground }
    val customBg = remember { GlassHomeActivity.pendingCustomBackground }
    val source = vibrantBg ?: customBg
    val blurPx = remember(context) { getBgBlurPx(context) }
    val backdrop = rememberGlassBackdrop(
        source = source,
        vibrant = vibrantBg != null,
        blurPx = blurPx
    )

    CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
        OperitTheme(
            // 同主页：兜底色与默认背景同源（浅色，见 GlassTokens.BackdropFallback）——
            // 2026-09-28 由蓝夜暗部深色改浅，避免 background 未就绪时与浅色背景形成深色闪帧。
            fallbackBaseColor = GlassTokens.BackdropFallback,
            backgroundContent = {
                // ① 捕获层 = 预模糊磨砂源：整屏只做一次 CPU 模糊（GlassBackdrop.blurSmall），
                //    GPU 侧零逐卡 blur —— 与主页同一策略，同源位图直接复用已有结果。
                backdrop?.blurSmall?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        ) {
            Box(modifier = modifier.fillMaxSize()) {
                // ② 内容层最底：**锐利壁纸**（可见）。刻意不进捕获层，
                //    这样壁纸保持清晰，而玻璃卡采到的是上面那份磨砂源，二者各司其职。
                backdrop?.base?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                content()
            }
        }
    }
}
