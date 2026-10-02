package com.melodyflow.app.adapter

import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.model.LyricLine
import kotlin.math.abs

/**
 * 沉浸模式歌词 Adapter（2026-09-30 新建）。
 *
 * ## 为什么重做
 * 旧实现是「四行固定卡」：`immLyricPrev/Current/Next/Next2` 四个 TextView，进度变化时
 * **直接替换文本**，只有当前行跑一次淡入上滑，其余行是瞬间跳变 —— 观感上是"闪一下"而不是
 * "滚动"，用户多次反馈"滚动不平滑"。现改为真正的 RecyclerView 滚动歌词：整列随播放进度
 * 连续平移，行与行之间由滚动补间衔接（复用全屏歌词页 rvLyricsFocus 的中心对齐滚动口径）。
 *
 * ## 用户拍板的口径
 * 1. **字体固定为艺术字**：用 `assets/fonts/zhimangxing.ttf`（志莽行书）——行书天然带倾斜
 *    动势、笔画清楚不繁复，且**不跟随**「设置 → 歌词字体」。故本 Adapter 不接
 *    [com.melodyflow.app.util.LyricStyleManager]，改字体请改 [ART_FONT_ASSET]。
 * 2. **颜色保持品牌粉**：当前行 [R.color.chart_pink]（#EC4899），邻行 `overlay_text_secondary`，
 *    远行 `overlay_text_muted`，靠 alpha 递减表达层级。注意本 Adapter 只在 **code 侧**写字色，
 *    不受 [com.melodyflow.app.util.BackgroundManager] 的自动对比色改写影响
 *    （沉浸子树已按 `immersiveOverlay` id 整棵跳过）。
 * 3. **字号三档** [ACTIVE_SP] / [NEAR_SP] / [FAR_SP]：当前行最大、紧邻两行次之、更远行最小。
 *
 * 行高不固定（`wrap_content` + `minimumHeight`），滚动定位由 PlayerActivity 的
 * `smoothScrollImmersiveLyric()` 用「view 中心 ↔ RecyclerView 中心」算距离，行高不一致也不会歪。
 */
class ImmersiveLyricAdapter(private val context: Context) :
    RecyclerView.Adapter<ImmersiveLyricAdapter.VH>() {

    private val lines = ArrayList<LyricLine>()

    /**
     * 当前高亮行下标。**不变量：要么是 -1（尚无当前行），要么是 `lines` 内的合法下标。**
     *
     * -1 表示"尚无当前行"（歌词刚清空 / 换歌后下标还没算出来），此时所有行都按远行样式渲染。
     *
     * ⚠️ 这个不变量由 [setLyrics] 与 [setCurrentIndex] 共同维护，**不要从外部塞越界值**：
     * 调用方（PlayerActivity）在换歌瞬间拿到的 `currentLyricIndex` 可能还是上一首的下标，
     * 越界下标会让 bind 永远匹配不到"当前行"→ 整屏没有一行高亮。收敛成 -1 比留着越界值
     * 更安全：-1 是"还没有当前行"的**明确语义**，下游（滚动定位）可以据此走兜底逻辑。
     */
    private var currentIndex = -1

    /**
     * 单行行高（px），由 PlayerActivity 按「视口高 ÷ 每屏句数」注入。
     *
     * 用户追加口径：每屏只出 3~4 句（原先每行 46dp、891px 视口里塞了 11 行，太密）。
     * 行高不能写死在 XML 里——沉浸只有横屏布局，同一份 dp 在平板(1200px)与手机横屏(≈700px)
     * 下占屏比例差一倍，必须按实际视口算。0 表示尚未注入，此时沿用 XML 的 46dp 兜底。
     */
    private var lineHeightPx = 0

    /** 志莽行书。加载失败时回退衬线，保证不因缺字体崩掉歌词面。 */
    private val artTypeface: Typeface by lazy(LazyThreadSafetyMode.NONE) {
        runCatching { Typeface.createFromAsset(context.assets, ART_FONT_ASSET) }
            .getOrElse { Typeface.SERIF }
    }

    private val colorActive = ContextCompat.getColor(context, R.color.chart_pink)
    private val colorNear = ContextCompat.getColor(context, R.color.overlay_text_secondary)
    private val colorFar = ContextCompat.getColor(context, R.color.overlay_text_muted)

    /**
     * 整表替换歌词。
     *
     * @param initialIndex 直接落地的当前行。调用方已经知道"现在该高亮第几行"时必须传进来：
     *   若只重置成 -1、再靠外部 [setCurrentIndex] 追一次，中间会多走一帧
     *   「所有可见行都是远行样式」的绑定（notifyDataSetChanged → 又一次 notifyItemChanged），
     *   实测表现为进沉浸/切歌瞬间歌词列闪一下灰。
     *   **越界（或未传）时收敛成 -1** —— 换歌瞬间调用方手里往往还是上一首的下标，直接采用会
     *   让整屏都没有当前行（详见 [currentIndex] 的 KDoc）。
     */
    fun setLyrics(newLines: List<LyricLine>, initialIndex: Int = -1) {
        lines.clear()
        lines.addAll(newLines)
        currentIndex = if (initialIndex in newLines.indices) initialIndex else -1
        notifyDataSetChanged()
    }

    /**
     * 切换高亮行。只重绑"样式可能变化"的窗口，不做全表刷新。
     *
     * ⚠️ 为什么不能只 notify 新旧两行：从 idx A 直接跳到 idx B（用户拖进度条、切歌后定位）时，
     * A±1 那几行的 `distance` 会从 `<=1`（near）变成 `>1`（far），漏掉它们就会在屏幕内
     * 残留 20sp/0.78 的旧样式。窗口取 [STYLE_WINDOW] 已覆盖三档边界。
     */
    fun setCurrentIndex(index: Int) {
        // 维持不变量：越界一律收敛成 -1（见 [currentIndex] 的 KDoc）。
        // 少了这一步，越界值会让所有行的 `distance` 退化成 far，表现为"整屏都没有当前行"。
        val safe = if (index in lines.indices) index else -1
        if (currentIndex == safe) return
        val old = currentIndex
        currentIndex = safe

        // ① 旧当前行 + 它的邻行：旧当前行必须降级，邻行的档位边界也可能翻转。
        rebindStyleWindow(old)
        // ② 新当前行的**邻行**（不含自身）：同样要考虑档位翻转。
        rebindStyleWindowExcluding(safe)
        // ③ 新当前行放最后、且带 payload 触发淡入 —— 必须最后发，
        //    否则会被上面两次无 payload 的重绑覆盖成"直接满不透明"，淡入就没了。
        if (safe in lines.indices) notifyItemChanged(safe, PAYLOAD_ACTIVATE)
    }

    fun getCurrentIndex(): Int = currentIndex

    /**
     * 注入单行行高（px）。改变时重绑可见项，让新行高立刻落到已经量过的 item 上
     * （RecyclerView 默认不会因为 item 的最小高变了就自动重新测量已绑定的 holder）。
     *
     * @return 行高是否真的发生了变化。调用方据此决定要不要重新做"当前行对中" ——
     *   把这件事交给返回值判断，可以避免调用点自己再维护一份"有没有变过"的状态，
     *   两份状态不同步正是"代码打架"的典型来源。
     */
    fun setLineHeight(px: Int): Boolean {
        if (px <= 0 || px == lineHeightPx) return false
        lineHeightPx = px
        if (lines.isNotEmpty()) notifyItemRangeChanged(0, lines.size)
        return true
    }

    /**
     * 按当前 [currentIndex] 重算所有可见行的三档颜色 / 字号 / alpha（外部兜底刷新用）。
     *
     * 用 `notifyItemRangeChanged` 而非 `notifyDataSetChanged`：后者会让 RecyclerView 丢掉
     * 全部 ViewHolder 的绑定状态、并重新走一次完整的 detach/attach 流程，而这里只需要
     * "重新绑定一遍"而已。歌词上百行时 RecyclerView 也只会重绑**可见**的那几项。
     */
    fun refreshColors() {
        if (lines.isEmpty()) return
        notifyItemRangeChanged(0, lines.size)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_imm_lyric, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(position, false)

    override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(position, false)
        } else {
            holder.bind(position, payloads.contains(PAYLOAD_ACTIVATE))
        }
    }

    /**
     * holder 被回收时掐掉可能还在跑的淡入动画。
     * 不掐的话，`withEndAction { tv.alpha = 1f }` 会在 holder 已经复用到别的行**之后**执行，
     * 把那一行刚设好的 alpha（可能是远行的 0.5）覆盖回 1 —— 属于典型的"代码互相打架"。
     * [VH.bind] 开头虽然也会 `cancel()`，但回收与下次 bind 之间可能隔着好几帧。
     */
    override fun onViewRecycled(holder: VH) {
        holder.release()
    }

    override fun getItemCount(): Int = lines.size

    /** 重绑 [center] ± [STYLE_WINDOW] 区间（含 center 自身）。越界时静默跳过。 */
    private fun rebindStyleWindow(center: Int) {
        if (center !in lines.indices) return
        val from = (center - STYLE_WINDOW).coerceAtLeast(0)
        val to = (center + STYLE_WINDOW).coerceAtMost(lines.lastIndex)
        if (to >= from) notifyItemRangeChanged(from, to - from + 1)
    }

    /** 重绑 [center] 的邻行（**不含** center 自身），用于给"带 payload 的当前行绑定"让路。 */
    private fun rebindStyleWindowExcluding(center: Int) {
        if (center !in lines.indices) return
        val leftFrom = (center - STYLE_WINDOW).coerceAtLeast(0)
        val leftTo = center - 1
        if (leftTo >= leftFrom) notifyItemRangeChanged(leftFrom, leftTo - leftFrom + 1)
        val rightFrom = center + 1
        val rightTo = (center + STYLE_WINDOW).coerceAtMost(lines.lastIndex)
        if (rightTo >= rightFrom) notifyItemRangeChanged(rightFrom, rightTo - rightFrom + 1)
    }

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tv: TextView = itemView.findViewById(R.id.tvImmLyric)

        /** 停掉在飞的 alpha 动画并复位，供 [onViewRecycled] 与越界 bind 使用。 */
        fun release() {
            tv.animate().cancel()
            tv.alpha = 1f
        }

        /**
         * @param animateIn 本行刚刚"变成当前行"时淡入一次。整列滚动本身已是平滑补间，
         *                  这里只给新当前行补一点淡入，避免它一进入中心就"啪"地满不透明。
         */
        fun bind(position: Int, animateIn: Boolean) {
            val line = lines.getOrNull(position)
            if (line == null) {
                // 越界：notifyDataSetChanged 与下一次 layout 之间若发生裁剪，position 可能瞬时越界。
                // 此时必须清空文本，否则 holder 会继续显示**上一首歌**的歌词（隐性 bug，很难复现）。
                release()
                tv.text = ""
                return
            }
            tv.text = line.text
            tv.typeface = artTypeface
            tv.animate().cancel()
            // 行高由 PlayerActivity 按「视口高 ÷ 每屏句数」注入；未注入时沿用 XML 的 46dp
            if (lineHeightPx > 0 && tv.minimumHeight != lineHeightPx) tv.minimumHeight = lineHeightPx

            val distance = if (currentIndex < 0) Int.MAX_VALUE else abs(position - currentIndex)
            when {
                position == currentIndex -> {
                    tv.setTextColor(colorActive)
                    tv.textSize = ACTIVE_SP
                    if (animateIn) {
                        // 起点给 0.25 而非 0：万一动画被打断（RecyclerView 抢 alpha、View 被回收），
                        // 当前行也不会"整行隐身"。endAction 再兜一次终值。
                        tv.alpha = FADE_FROM
                        tv.animate().alpha(1f).setDuration(FADE_IN_MS)
                            .withEndAction { tv.alpha = 1f }
                            .start()
                    } else {
                        tv.alpha = 1f
                    }
                }
                distance <= 1 -> {
                    tv.setTextColor(colorNear)
                    tv.textSize = NEAR_SP
                    tv.alpha = ALPHA_NEAR
                }
                else -> {
                    tv.setTextColor(colorFar)
                    tv.textSize = FAR_SP
                    tv.alpha = ALPHA_FAR
                }
            }
        }
    }

    companion object {
        private const val PAYLOAD_ACTIVATE = "imm_lyric_activate"

        /**
         * `setCurrentIndex` 的重绑半径：档位判据是 `distance <= 1`（near）与 `else`（far），
         * 所以只要覆盖 ±2 行，就一定能包含所有"档位可能从 near 翻成 far（或反之）"的行。
         */
        private const val STYLE_WINDOW = 2

        /** 沉浸模式固定艺术字（用户拍板：志莽行书）。 */
        const val ART_FONT_ASSET = "fonts/zhimangxing.ttf"

        /**
         * 三档字号。2026-09-30 用户追加："字号可以再稍微大一点" —— 由 30/20/17 提到 34/22/18。
         * 行高（`视口高 ÷ 3.6` ≈ 123px = 70dp）单行仍留有余量；万一某行换行成 2 行，
         * item 的 `wrap_content` 会自己把该行撑高，不会裁字。
         */
        private const val ACTIVE_SP = 34f
        private const val NEAR_SP = 22f
        private const val FAR_SP = 18f

        private const val ALPHA_NEAR = 0.78f
        private const val ALPHA_FAR = 0.5f

        private const val FADE_IN_MS = 320L
        private const val FADE_FROM = 0.25f
    }
}
