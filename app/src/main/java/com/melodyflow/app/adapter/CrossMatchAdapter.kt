package com.melodyflow.app.adapter

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ItemCrossMatchBinding
import com.melodyflow.app.model.Song

// ponytail: 跨源匹配结果 Adapter — 从 CrossMatchActivity 抽出以降低 TooManyFunctions。
// 纯展示逻辑自包含：版本标签/时长/EQ 动画/匹配度进度条。播放与切换通过回调上抛。
class CrossMatchAdapter(
    private val onPlay: (Song) -> Unit,
    private val onTogglePlayPause: () -> Unit
) : RecyclerView.Adapter<CrossMatchAdapter.VH>() {

    private val items = mutableListOf<MatchItem>()

    fun setItems(list: List<MatchItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemCrossMatchBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = bind(holder, items[position])

    override fun getItemCount() = items.size

    private fun bind(holder: VH, item: MatchItem) {
        val b = holder.b
        val song = item.song
        val ctx = b.root.context
        val plat = platformOf(song)
        val platColor = when (plat) {
            TAB_NETEASE -> ctx.color(R.color.mf_platform_netease)
            TAB_QQ -> ctx.color(R.color.mf_platform_qq)
            TAB_KUGOU -> ctx.color(R.color.mf_platform_kugou)
            else -> ctx.color(R.color.mf_primary)
        }
        b.imgPlatform.backgroundTintList = ColorStateList.valueOf(platColor)
        b.textPlatformName.text = when (plat) {
            TAB_NETEASE -> "网易云"
            TAB_QQ -> "QQ音乐"
            TAB_KUGOU -> "酷狗音乐"
            else -> song.source ?: "未知"
        }

        val tag = versionTagOf(song.name)
        b.textVersionTag.text = tag
        val (tagBg, tagFg) = tagColors(ctx, tag)
        b.textVersionTag.backgroundTintList = ColorStateList.valueOf(tagBg)
        b.textVersionTag.setTextColor(tagFg)

        b.textDuration.text = formatDuration(song.duration)

        val displayScore = if (item.isPlaying) 100 else item.score
        b.textMatchPercent.text = "$displayScore%"
        b.textMatchPercent.setTextColor(
            if (item.isPlaying) ctx.color(R.color.mf_accent)
            else ctx.color(R.color.mf_text_secondary)
        )
        b.progressFill.setBackgroundResource(
            if (displayScore >= 100) R.drawable.mf_progress_accent
            else R.drawable.mf_progress_gradient
        )
        setWeight(b.progressFill, displayScore.toFloat())
        setWeight(b.progressSpacer, (100 - displayScore).toFloat())

        if (item.isPlaying) {
            b.btnPlay.setImageResource(R.drawable.ic_pause)
            b.btnPlay.backgroundTintList =
                ColorStateList.valueOf(ctx.color(R.color.mf_accent))
            b.btnPlay.setOnClickListener { onTogglePlayPause() }
            b.btnSwitch.visibility = View.GONE
            b.layoutPlaying.visibility = View.VISIBLE
            b.layoutPlaying.backgroundTintList =
                ColorStateList.valueOf(ctx.color(R.color.mf_accent_soft))
            startEq(b, ctx)
        } else {
            b.btnPlay.setImageResource(R.drawable.ic_play)
            b.btnPlay.backgroundTintList =
                ColorStateList.valueOf(ctx.color(R.color.mf_surface_container_high))
            b.btnPlay.setOnClickListener { onPlay(song) }
            b.btnSwitch.visibility = View.VISIBLE
            b.btnSwitch.backgroundTintList =
                ColorStateList.valueOf(ctx.color(R.color.mf_accent_soft))
            b.btnSwitch.setOnClickListener { onPlay(song) }
            b.layoutPlaying.visibility = View.GONE
            // ponytail: stopEq 内联——三行 clearAnimation，不值得单开函数（TooManyFunctions 阈值 11）
            b.eqBar1.clearAnimation(); b.eqBar2.clearAnimation(); b.eqBar3.clearAnimation()
        }
    }

    private fun setWeight(v: View, weight: Float) {
        val lp = v.layoutParams as android.widget.LinearLayout.LayoutParams
        lp.weight = weight
        v.layoutParams = lp
    }

    private fun startEq(b: ItemCrossMatchBinding, ctx: Context) {
        b.eqBar1.startAnimation(AnimationUtils.loadAnimation(ctx, R.anim.mf_eq_bar))
        b.eqBar2.startAnimation(
            AnimationUtils.loadAnimation(ctx, R.anim.mf_eq_bar).apply { startOffset = 150 }
        )
        b.eqBar3.startAnimation(
            AnimationUtils.loadAnimation(ctx, R.anim.mf_eq_bar).apply { startOffset = 300 }
        )
    }

    // ponytail: 版本标签配色对齐原型（原唱/现场版/Live/MV）
    private fun tagColors(ctx: Context, tag: String): Pair<Int, Int> = when (tag) {
        "现场版" -> Color.argb(38, 0x5B, 0x9F, 0xD4) to
            ctx.color(R.color.mf_visual_blue)
        "Live" -> Color.argb(46, 0xD4, 0xA8, 0x53) to
            ctx.color(R.color.mf_champagne_deep)
        "MV" -> Color.argb(31, 0x67, 0x50, 0xA4) to
            ctx.color(R.color.mf_primary)
        else -> ctx.color(R.color.mf_surface_container_highest) to
            ctx.color(R.color.mf_text_secondary)
    }

    private fun versionTagOf(title: String): String {
        val t = title.lowercase()
        return when {
            title.contains("现场") -> "现场版"
            t.contains("live") -> "Live"
            t.contains("mv") -> "MV"
            else -> "原唱"
        }
    }

    private fun formatDuration(ms: Long): String {
        if (ms <= 0) return "--:--"
        val sec = ms / 1000
        return "%d:%02d".format(sec / 60, sec % 60)
    }

    inner class VH(val b: ItemCrossMatchBinding) : RecyclerView.ViewHolder(b.root)
}

data class MatchItem(
    val song: Song,
    val score: Int,
    val isReference: Boolean,
    var isPlaying: Boolean = false
)

// ponytail: 平台判定 — netease/qq/kugou 三源（汽水无搜索 API 不参与跨源匹配）
fun platformOf(song: Song): String = when (song.source?.lowercase()) {
    TAB_NETEASE -> TAB_NETEASE
    "tencent", "qq" -> TAB_QQ
    "kugou" -> TAB_KUGOU
    else -> ""
}

const val TAB_NETEASE = "netease"
const val TAB_QQ = "qq"
const val TAB_KUGOU = "kugou"

private fun Context.color(resId: Int): Int = ContextCompat.getColor(this, resId)
