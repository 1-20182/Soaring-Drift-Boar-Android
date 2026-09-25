package com.melodyflow.app.glass

import android.graphics.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * 列表行 / 卡片封面的**窗口坐标矩形**缓存 —— 供「同一张封面飞入播放页」的 app 内补间当起点。
 *
 * 背景：播放页的封面 morph 由 `PlayerActivity.runCoverMorph` 用 `ValueAnimator` 播放（不依赖系统转场设置），
 * 起点矩形必须由**发起点击的那一行**上报 —— Compose 行内没有原生 View 可挂，所以走
 * [com.melodyflow.app.anim.SharedCoverBridge]（列表侧写、播放页 consume 一次）。
 *
 * 为什么不是 `mutableStateOf`：`onGloballyPositioned` 在滚动期**每帧**回调，写 State 会触发该行重组 +
 * 二次布局；千首列表里会放大成"滚动一卡一卡"，并伴随每帧一个 Rect 分配（GC 抖动）。
 * 这里用普通引用写入（零重组），且首帧后复用同一 `Rect` 实例 `set(...)`（零分配），只在点击时读一次。
 * 同一结论见 `GlassSongListScreen` / `GlassSurface` 的既有注释。
 *
 * 用法：
 * ```
 * val holder = remember { CoverRectHolder() }
 * SongRow(..., coverRectHolder = holder, onClick = { play(holder.rect) })
 * ```
 */
internal class CoverRectHolder {
    /** 最近一次上报的封面矩形；布局未完成 / 尺寸为 0 时为 null（此时调用方应退化为普通启动，不做补间）。 */
    var rect: Rect? = null
        private set

    /** 在封面的 `Modifier.onGloballyPositioned` 里调用。 */
    fun report(c: LayoutCoordinates) {
        if (!c.isAttached) return
        val w = c.size.width
        val h = c.size.height
        if (w == 0 || h == 0) return
        val tl = c.localToWindow(Offset.Zero)
        val br = c.localToWindow(Offset(w.toFloat(), h.toFloat()))
        val r = rect
        if (r == null) {
            rect = Rect(tl.x.toInt(), tl.y.toInt(), br.x.toInt(), br.y.toInt())
        } else {
            r.set(tl.x.toInt(), tl.y.toInt(), br.x.toInt(), br.y.toInt())
        }
    }
}

/**
 * 把行封面起点交给 [com.melodyflow.app.anim.SharedCoverBridge]。
 * @return true 表示已写入（播放页会播放"同一张封面"飞入补间）；false 表示起点/封面 URL 不可用，退化为普通启动。
 */
internal fun reportCoverMorphStart(url: String?, rect: Rect?): Boolean {
    if (rect == null || url.isNullOrBlank()) return false
    com.melodyflow.app.anim.SharedCoverBridge.set(url, Rect(rect))
    return true
}

/** 把本组件的窗口矩形上报给 [holder]；holder 为 null 时完全不挂 modifier（零开销）。 */
internal fun Modifier.coverRectReport(holder: CoverRectHolder?): Modifier =
    if (holder == null) this else this.onGloballyPositioned { holder.report(it) }
