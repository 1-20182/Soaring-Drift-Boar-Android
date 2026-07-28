package com.melodyflow.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.LruCache
import com.bumptech.glide.Glide
import com.bumptech.glide.load.Transformation
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.Logger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * ponytail: 频谱小组件共享支撑——状态持久化、封面解码、频谱 Bitmap 离屏渲染、纯函数工具。
 * 拆出独立 object 以保持 [SpectrumWidgetProvider] 函数数 ≤ detekt TooManyFunctions 阈值。
 */
object SpectrumWidgetSupport {

    data class WidgetState(
        val title: String,
        val artist: String,
        val pic: String,
        val source: String,
        val isPlaying: Boolean,
        val position: Long,
        val duration: Long,
        val broadcastTs: Long
    )

    private const val PREFS = "spectrum_widget_state"

    fun readState(context: Context): WidgetState {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WidgetState(
            title = p.getString("title", "") ?: "",
            artist = p.getString("artist", "") ?: "",
            pic = p.getString("pic", "") ?: "",
            source = p.getString("source", "") ?: "",
            isPlaying = p.getBoolean("is_playing", false),
            position = p.getLong("position", 0L),
            duration = p.getLong("duration", 0L),
            broadcastTs = p.getLong("ts", 0L)
        )
    }

    // ponytail: 自广播 tick 无 extras → 跳过覆写，保留上次持久化的歌曲状态（暂停冻结语义）。
    fun saveStateFromIntent(context: Context, intent: Intent) {
        if (!intent.hasExtra(MusicService.EXTRA_SONG_TITLE)) return
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        p.putString("title", intent.getStringExtra(MusicService.EXTRA_SONG_TITLE) ?: "")
        p.putString("artist", intent.getStringExtra(MusicService.EXTRA_SONG_ARTIST) ?: "")
        p.putString("pic", intent.getStringExtra(MusicService.EXTRA_SONG_PIC) ?: "")
        p.putString("source", intent.getStringExtra(MusicService.EXTRA_SONG_SOURCE) ?: "")
        p.putBoolean("is_playing", intent.getBooleanExtra(MusicService.EXTRA_IS_PLAYING, false))
        p.putLong("position", intent.getLongExtra(MusicService.EXTRA_POSITION, 0L))
        p.putLong("duration", intent.getLongExtra(MusicService.EXTRA_DURATION, 0L))
        p.putLong("ts", System.currentTimeMillis())
        p.apply()
    }

    private val coverCache = LruCache<String, Bitmap>(4)

    // ponytail: 阻塞网络解码，调用方须在 IO 线程；Glide transform 直接产出圆形/圆角位图。
    // ceiling: LruCache 容量 4，频繁切歌时旧封面被驱逐重拉。
    fun loadCover(context: Context, pic: String, transform: Transformation<Bitmap>): Bitmap? {
        if (pic.isBlank()) return null
        coverCache[pic]?.let { return it }
        return try {
            val bmp = Glide.with(context.applicationContext)
                .asBitmap()
                .load(pic)
                .transform(transform)
                .submit(96, 96)
                .get()
            coverCache.put(pic, bmp)
            bmp
        } catch (e: Exception) {
            Logger.e("SpectrumWidget", "cover decode failed: ${pic.take(40)}", e)
            null
        }
    }

    // ponytail: 复刻原型 widget.html canvas 频谱算法（青→紫渐变 + 中心强调 + sin 波形伪频谱）。
    // 无 Visualizer 数据时用实时时间相位驱动；暂停用 t=0 + 无噪声冻结。
    // ceiling: 每帧独立计算无跨帧平滑（widget ~1s 快照足够）；进程死亡后相位由实时时间续算。
    fun renderSpectrum(width: Int, height: Int, bars: Int, isPlaying: Boolean): Bitmap {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, h.toFloat(), 0f, 0f,
            intArrayOf(0xFF00B89A.toInt(), 0xFF36B59E.toInt(), 0xFF7E5CC4.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        val gap = 2f
        val bw = (w - gap * (bars - 1)) / bars.toFloat()
        // 原型每帧 time += 0.06（约 60fps 即 3.6/秒）；快照用实时秒 ×3.6 续算相位
        val t = if (isPlaying) (System.currentTimeMillis() / 1000.0) * 3.6 else 0.0
        val beat = 0.5 + 0.5 * sin(t * 3.2)
        val half = (bars - 1) / 2.0
        var i = 0
        while (i < bars) {
            val cen = 1.0 - abs(i - half) / half.coerceAtLeast(1.0)
            val w1 = 0.5 + 0.5 * sin(t * 1.8 + i * 0.45)
            val w2 = 0.5 + 0.5 * sin(t * 3.0 - i * 0.32)
            val noise = if (isPlaying) Math.random() * 0.12 else 0.0
            val target = max(0.08, cen * 0.42 + w1 * 0.22 + w2 * 0.16 + beat * 0.12 + noise * 0.5)
            val bh = max(2.0, target * h).toFloat()
            val x = i * (bw + gap)
            val y = h - bh
            val r = (bw / 2f).coerceAtMost(2.5f)
            canvas.drawRoundRect(x, y, x + bw, y + bh, r, r, paint)
            i++
        }
        return bmp
    }

    // ponytail: 播放时按广播时刻 + 实时流逝估算进度（1x 速率精确，变速会漂移，下次状态广播纠正）。
    fun estimatedPosition(state: WidgetState): Long {
        if (!state.isPlaying || state.broadcastTs == 0L) return state.position
        val delta = System.currentTimeMillis() - state.broadcastTs
        val est = state.position + delta
        return if (state.duration > 0) min(est, state.duration) else est
    }

    fun sourceLabel(source: String): String = when (source) {
        "netease" -> "网易云"
        "qq" -> "QQ音乐"
        "soda" -> "汽水音乐"
        else -> ""
    }

    fun formatTime(ms: Long): String {
        if (ms <= 0) return "0:00"
        val totalSec = ms / 1000
        val m = totalSec / 60
        val s = totalSec % 60
        return "$m:${if (s < 10) "0$s" else s}"
    }
}
