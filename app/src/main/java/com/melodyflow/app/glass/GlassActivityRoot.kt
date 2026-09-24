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
 * 未选自定义背景时回落默认蓝夜壁纸（项目背景红线：`bg_default_night`）。
 * 参数取值也照抄主页：`vibrant = source != null`，保证同一张图在两处走同一条渲染管线。
 */
@Composable
fun GlassActivityRoot(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    // 背景源在本页生命周期内视为不变：切换背景发生在主页 / 外观页，返回本页时会重建整个 Composable
    val wallpaper = rememberDefaultWallpaper()
    val custom = remember { customBackgroundSource() }
    val source = custom ?: wallpaper
    val blurPx = remember(context) { getBgBlurPx(context) }
    val backdrop = rememberGlassBackdrop(
        source = source,
        vibrant = source != null,
        blurPx = blurPx
    )

    CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
        OperitTheme(
            // 同主页：兜底改蓝夜暗部色，避免 backdrop 未就绪时露白（老层页面的开屏白闪同源）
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

/** App 级自定义背景源。与 [GlassHomeActivity] 同源、同实例，故共享同一缓存条目。 */
private fun customBackgroundSource(): Bitmap? =
    GlassHomeActivity.pendingVibrantBackground ?: GlassHomeActivity.pendingCustomBackground
