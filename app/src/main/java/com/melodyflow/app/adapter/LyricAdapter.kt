package com.melodyflow.app.adapter

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfMotion
import com.melodyflow.app.anim.MfSpring
import com.melodyflow.app.anim.MfSpringFloat
import com.melodyflow.app.model.LyricLine
import com.melodyflow.app.util.CoverPalette
import com.melodyflow.app.util.LyricStyleManager

/**
 * 歌词全屏 Adapter — 颜色跟随封面色彩渗透（CoverColorScheme）。
 *
 * ## Phase 9 重构要点（2026-09-21）
 * 1. **弹簧化**：原先 4 条 `ValueAnimator`（`OvershootInterpolator` / `AccelerateDecelerateInterpolator`）
 *    全部换成 [MfSpringFloat]（`androidx.dynamicanimation` 物理弹簧），刚度/阻尼比取自 [MfMotion]，
 *    与 Compose 玻璃壳的 [com.melodyflow.app.anim.MfSprings] 数值同源 → 全 App 手感一致。
 *    Overshoot 这类固定曲线是"先冲过头再拉回"的假弹性，且**无法被打断**；真实弹簧可以。
 * 2. **不再逐帧 `setTextSize`**：原实现动画 `textSize`，而 `TextView.setTextSize()` 每帧触发
 *    `requestLayout()` → RecyclerView 内多行文本反复 measure（本项目最重的一类 measure）。
 *    现改为**统一字号 `activeSize()` + `scaleX/scaleY` 表达主/次行差异**——
 *    `scale` 是纯绘制相位属性，**零 measure、零 layout**。
 *    布局等价性已核实：`item_lyric.xml` 的 `minHeight=52dp` 大于 18sp/14sp 两种行高，
 *    因此主/次行高度本就相同，统一字号**不改变任何行的测量结果**，也不会造成滚动跳变。
 * 3. **透明度对齐需求规范**：上一句 [MfMotion.ALPHA_LYRIC_PAST]（0.45）/ 下一句
 *    [MfMotion.ALPHA_LYRIC_FUTURE]（0.6）。
 *
 * 动画器下沉到 ViewHolder 级别（修复旧行动画被新行取消的闪烁 bug）；
 * RecyclerView 回收时 [LyricViewHolder.cancelSprings] 终止在途弹簧，防泄漏。
 */
class LyricAdapter : RecyclerView.Adapter<LyricAdapter.LyricViewHolder>() {

    private val lyrics = mutableListOf<LyricLine>()
    private var currentIndex = -1
    private var currentLyricView: TextView? = null

    // V3.9: 歌词自定义样式 — 字号倍率 + 字体族（缓存放内存，避免逐帧读 SP）
    private var lyricScale = LyricStyleManager.getScale()
    private var lyricTypeface: Typeface = LyricStyleManager.getActiveTypeface()
    /**
     * 2026-09-27：**带用户字重且经过字体族守卫**的歌词字体。
     * 原实现在当前行用 `setTypeface(lyricTypeface, BOLD)`，自定义字（尤其中文艺术字）缺 Bold 时
     * Android 会静默塌回系统默认粗体 → 用户看到"正在播放/已播放那句字体跳回原来的"。
     * 现在统一走 [LyricStyleManager.styledLyricTypeface]（内部做了塌回守卫 + 缓存）。
     */
    private var lyricStyledTypeface: Typeface = LyricStyleManager.styledLyricTypeface()

    fun activeSize(): Float = BASE_ACTIVE * lyricScale
    fun inactiveSize(): Float = BASE_INACTIVE * lyricScale

    /** ponytail: 设置变化时刷新缓存并重建，应用新字号/字体 */
    fun applyStyle() {
        lyricScale = LyricStyleManager.getScale()
        lyricTypeface = LyricStyleManager.getActiveTypeface()
        lyricStyledTypeface = LyricStyleManager.styledLyricTypeface()
        notifyDataSetChanged()
    }

    // V3.6: 封面色彩渗透 — null 时回退白色
    private var colorScheme: CoverPalette.CoverColorScheme? = null

    companion object {
        val BASE_ACTIVE = 18f
        val BASE_INACTIVE = 14f

        /** Phase 9：透明度令牌统一出自 MfMotion（上一句 0.45 / 下一句 0.6） */
        const val ALPHA_PAST = MfMotion.ALPHA_LYRIC_PAST
        const val ALPHA_FUTURE = MfMotion.ALPHA_LYRIC_FUTURE

        /** 歌词行切换时长（保留常量供外部引用；弹簧化后由物理参数决定实际收敛时间） */
        const val ANIM_DURATION = MfMotion.D_LYRIC

        /**
         * Phase 9 核心：次行 / 主行的**缩放比**。
         * 与旧实现 `inactiveSize()/activeSize()` 完全等价（lyricScale 可约掉），
         * 但作用于 `scale` 而非 `textSize` → 不触发 measure/layout。
         */
        val INACTIVE_RATIO = BASE_INACTIVE / BASE_ACTIVE

        // ponytail: F4 — 三行字号层级：翻译 = 原文 × 0.85，罗马音 = 原文 × 0.78。
        // 所有渲染路径（bind / 重绑）统一走这两个比例，避免字体自定义只影响原文行造成视觉割裂。
        const val TRANSLATION_SIZE_RATIO = 0.85f
        const val ROMANIZATION_SIZE_RATIO = 0.78f
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)

    /**
     * 用户自定义歌词颜色（设置 → 歌词字体 → 颜色）。
     * 0 = 未指定 → 走原来的「跟随封面色彩渗透」；非 0 = 强制使用该颜色（解决紫底紫字看不清等场景）。
     */
    private fun userLyricColor(): Int = LyricStyleManager.getLyricColor()

    // ponytail: 颜色跟随封面色彩渗透，null 时回退白色保证可读性；用户显式指定颜色时优先用户色
    // 2026-09-30（用户诉求「保留封面取色，只加可读性兜底」）：播放页自 2026-09-29 起是纯白底，
    // 封面取色的亮色系落到近白面板上会被冲淡（实测淡行对比度仅 ~2.2:1）→ 封面取色这一支统一
    // 过 CoverPalette.ensureReadableOnLight：它返回**不透明基色**，判据是「该色以调用方的 alpha
    // 合成到白底后的最终观感」达标，因此仍由下面 bind/animateToState 叠一次 view alpha（不是两次）。
    // 用户显式歌词色、以及 scheme 未就绪时的白色回退都不钳制（保持原行为）。
    private fun getActiveColor(): Int {
        val u = userLyricColor()
        if (u != 0) return u
        val c = colorScheme?.textPrimary ?: return android.graphics.Color.WHITE
        return CoverPalette.ensureReadableOnLight(c, alpha = 1f, minRatio = 4.5)
    }

    private fun getPastColor(): Int {
        val u = userLyricColor()
        if (u != 0) return withAlpha(u, ALPHA_PAST)
        val c = colorScheme?.textSecondary ?: return android.graphics.Color.WHITE
        return CoverPalette.ensureReadableOnLight(c, alpha = ALPHA_PAST, minRatio = 3.0)
    }

    private fun getFutureColor(): Int {
        val u = userLyricColor()
        if (u != 0) return withAlpha(u, ALPHA_FUTURE)
        val c = colorScheme?.textPrimary ?: return android.graphics.Color.WHITE
        return CoverPalette.ensureReadableOnLight(c, alpha = ALPHA_FUTURE, minRatio = 3.0)
    }
    private fun getActiveBgColor(): Int = withAlpha(colorScheme?.primary ?: android.graphics.Color.WHITE, 0.12f)

    /** ponytail: 封面色变化时调用，全量刷新让所有行更新颜色 */
    fun setColorScheme(scheme: CoverPalette.CoverColorScheme) {
        colorScheme = scheme
        notifyDataSetChanged()
    }

    fun setLyrics(newLyrics: List<LyricLine>) {
        lyrics.clear()
        lyrics.addAll(newLyrics)
        currentIndex = -1
        notifyDataSetChanged()
    }

    fun setCurrentIndex(index: Int) {
        if (currentIndex != index) {
            val oldIndex = currentIndex
            currentIndex = index
            if (oldIndex >= 0) notifyItemChanged(oldIndex, "update")
            if (index >= 0) notifyItemChanged(index, "update")
        }
    }

    fun getCurrentIndex(): Int = currentIndex

    fun updatePosition(position: Long) {
        val index = lyrics.indexOfLast { it.time <= position }
        if (index != currentIndex) {
            setCurrentIndex(index)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LyricViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_lyric, parent, false)
        return LyricViewHolder(view)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int) {
        holder.bind(lyrics[position], position == currentIndex)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
        } else {
            val isCurrent = position == currentIndex
            holder.animateToState(position, isCurrent)
        }
    }

    /** Phase 9：回收时终止在途弹簧——否则离屏 ViewHolder 仍在被弹簧写属性（无效开销 + 潜在泄漏） */
    override fun onViewRecycled(holder: LyricViewHolder) {
        super.onViewRecycled(holder)
        holder.cancelSprings()
    }

    override fun getItemCount(): Int = lyrics.size

    private fun createRoundedBackground(): GradientDrawable {
        val dp = 8f
        return GradientDrawable().apply {
            setColor(getActiveBgColor())
            cornerRadius = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp,
                android.content.res.Resources.getSystem().displayMetrics
            )
        }
    }

    inner class LyricViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvLyric: TextView = itemView.findViewById(R.id.tvLyric)
        // ponytail: C1 — 翻译行
        val tvTranslation: TextView = itemView.findViewById(R.id.tvLyricTranslation)
        // ponytail: F1 — 罗马音行
        val tvRomanization: TextView = itemView.findViewById(R.id.tvLyricRomanization)

        // ---- Phase 9：三条物理弹簧通道（颜色 / 透明度 / 缩放）----
        private val argbEval = ArgbEvaluator()
        private var colorFrom = 0
        private var colorTo = 0

        /** 颜色：动画一个 0→1 的归一化进度，再用 ArgbEvaluator 求色（避免对 Int 直接做弹簧） */
        private val colorSpring = MfSpringFloat(
            MfSpring.STIFF_GENTLE, MfMotion.SPRING_DAMP_GENTLE
        ) { f ->
            tvLyric.setTextColor(argbEval.evaluate(f, colorFrom, colorTo) as Int)
        }

        private val alphaSpring = MfSpringFloat(
            MfSpring.STIFF_GENTLE, MfMotion.SPRING_DAMP_GENTLE
        ) { v ->
            tvLyric.alpha = v.coerceIn(0f, 1f)
        }

        /** 缩放：当前行弹出用轻弹性，收敛快、余韵短 */
        private val scaleSpring = MfSpringFloat(
            MfSpring.STIFF_BOUNCY, MfMotion.SPRING_DAMP_BOUNCY
        ) { v ->
            tvLyric.scaleX = v
            tvLyric.scaleY = v
        }

        fun bind(lyric: LyricLine, isCurrent: Boolean) {
            tvLyric.text = lyric.text
            // ponytail: C1 — 翻译行：有则显示并跟随封面色渗透，无则隐藏
            if (lyric.translation != null) {
                tvTranslation.text = lyric.translation
                tvTranslation.visibility = View.VISIBLE
                // ponytail: F4 — 翻译行跟随用户自定义字体族与字号倍率（正常字重），避免字体切换只影响原文行
                tvTranslation.setTypeface(lyricTypeface)
                tvTranslation.textSize = (BASE_INACTIVE * lyricScale) * TRANSLATION_SIZE_RATIO
                tvTranslation.setTextColor(withAlpha(colorScheme?.primary ?: android.graphics.Color.WHITE, 0.6f))
            } else {
                tvTranslation.visibility = View.GONE
            }
            // ponytail: F1 — 罗马音/音译行：有则显示，样式同翻译更淡一档
            if (lyric.romanization != null) {
                tvRomanization.text = lyric.romanization
                tvRomanization.visibility = View.VISIBLE
                // ponytail: F4 — 罗马音行同样跟随自定义字体族与字号倍率
                tvRomanization.setTypeface(lyricTypeface)
                tvRomanization.textSize = (BASE_INACTIVE * lyricScale) * ROMANIZATION_SIZE_RATIO
                tvRomanization.setTextColor(withAlpha(colorScheme?.primary ?: android.graphics.Color.WHITE, 0.4f))
            } else {
                tvRomanization.visibility = View.GONE
            }

            // ponytail: bind 是全量重建，直接设最终态不走动画
            cancelSprings()
            tvLyric.elevation = 0f
            tvLyric.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            // Phase 9：字号恒定为主行字号，主/次差异一律由 scale 表达（不触发 measure）
            tvLyric.textSize = activeSize()

            if (isCurrent) {
                currentLyricView = tvLyric
                tvLyric.setTextColor(getActiveColor())
                tvLyric.setTypeface(lyricStyledTypeface)
                tvLyric.alpha = 1f
                tvLyric.scaleX = 1f
                tvLyric.scaleY = 1f
                tvLyric.background = createRoundedBackground()
                tvLyric.setPadding(
                    dpToPx(8f).toInt(), dpToPx(4f).toInt(),
                    dpToPx(8f).toInt(), dpToPx(4f).toInt()
                )
            } else {
                tvLyric.setTypeface(lyricTypeface)
                tvLyric.background = null
                tvLyric.setPadding(0, 0, 0, 0)
                tvLyric.scaleX = INACTIVE_RATIO
                tvLyric.scaleY = INACTIVE_RATIO
                val pos = adapterPosition
                if (pos >= 0 && pos < this@LyricAdapter.currentIndex) {
                    tvLyric.setTextColor(getPastColor())
                    tvLyric.alpha = ALPHA_PAST
                } else {
                    tvLyric.setTextColor(getFutureColor())
                    tvLyric.alpha = ALPHA_FUTURE
                }
            }
        }

        /** ponytail: 增量更新（payload），走物理弹簧 — 颜色/透明度/缩放同时收敛 */
        fun animateToState(position: Int, isCurrent: Boolean) {
            val targetColor: Int
            val targetScale: Float
            val targetAlpha: Float

            if (isCurrent) {
                targetColor = getActiveColor()
                targetScale = 1f
                targetAlpha = 1f
                currentLyricView = tvLyric
            } else if (position < currentIndex) {
                targetColor = getPastColor()
                targetScale = INACTIVE_RATIO
                targetAlpha = ALPHA_PAST
            } else {
                targetColor = getFutureColor()
                targetScale = INACTIVE_RATIO
                targetAlpha = ALPHA_FUTURE
            }

            // 颜色：从"当前实际颜色"出发弹到目标色。snapTo(0) 不回调，
            // 因此不会把颜色重置；随后弹簧推 0→1 交给 ArgbEvaluator 插值。
            colorFrom = tvLyric.currentTextColor
            colorTo = targetColor
            colorSpring.snapTo(0f)
            colorSpring.animateTo(1f)

            alphaSpring.animateTo(targetAlpha)
            scaleSpring.animateTo(targetScale)

            // 字体/背景立即切换（动画开销不值得）
            if (isCurrent) {
                tvLyric.setTypeface(lyricStyledTypeface)
                tvLyric.background = createRoundedBackground()
                tvLyric.setPadding(
                    dpToPx(8f).toInt(), dpToPx(4f).toInt(),
                    dpToPx(8f).toInt(), dpToPx(4f).toInt()
                )
            } else {
                tvLyric.setTypeface(lyricTypeface)
                tvLyric.background = null
                tvLyric.setPadding(0, 0, 0, 0)
                tvLyric.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }

        fun cancelSprings() {
            colorSpring.cancel()
            alphaSpring.cancel()
            scaleSpring.cancel()
        }

        private fun dpToPx(dp: Float): Float {
            return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, tvLyric.resources.displayMetrics
            )
        }
    }
}
