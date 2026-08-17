package com.melodyflow.app.ui.anim

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * L1 进视口进场基础设施（P0-4 / 1.5 · 1.6 · 2.5 · 3.1 · 3.2 · 4.6 · 6.1）。
 *
 * 对应原型的 IntersectionObserver：RecyclerView 滚动时，对首次进入可视区的 item 触发进场动画
 * （默认 LgaMotion.enter，错峰 40ms 封顶 320ms；调用方可传入自定义 onEnter，如 dropIn/popIn）。
 *
 * 用法：
 *   LgaEnterObserver().attach(recyclerView) { view, pos -> LgaMotion.dropIn(view) }
 */
class LgaEnterObserver : RecyclerView.OnScrollListener() {

    private val entered = mutableSetOf<Int>()
    private var onEnter: ((view: View, position: Int) -> Unit)? = null

    @JvmOverloads
    fun attach(
        recyclerView: RecyclerView,
        onEnter: (view: View, position: Int) -> Unit = { view, pos -> LgaMotion.enter(view, pos) }
    ) {
        this.onEnter = onEnter
        recyclerView.addOnScrollListener(this)
        // 首屏可见项立即触发
        recyclerView.post { fireVisible(recyclerView) }
    }

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        fireVisible(recyclerView)
    }

    private fun fireVisible(rv: RecyclerView) {
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i) ?: continue
            val pos = rv.getChildAdapterPosition(child)
            if (pos == RecyclerView.NO_POSITION || entered.contains(pos)) continue
            // 顶部进入可视区即触发（child 任一部分可见）
            if (child.top < rv.bottom && child.bottom > rv.top) {
                entered.add(pos)
                onEnter?.invoke(child, pos)
            }
        }
    }

    /** 列表数据刷新后重置（避免旧 position 误判已进场） */
    fun reset() = entered.clear()
}
