package com.melodyflow.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.bumptech.glide.load.Transformation
import com.melodyflow.app.R
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 桌面频谱小组件抽象基类（4x1 / 4x2 共用 RemoteViews 构建与采样快照刷新）。
 *
 * ponytail: RemoteViews 仅支持预渲染 Bitmap 推送，无法 60fps 自定义动画；
 * 采用采样快照策略——播放时 AlarmManager ~1s 自广播驱动重渲染，暂停冻结。
 * ceiling: ~1s AlarmManager 唤醒循环在播放且小部件存在时持续耗电，暂停/移除自动停止；
 *       无 Visualizer 真实数据，用 sin 波形伪频谱；进阶可绑 Service Visualizer。
 */
abstract class SpectrumWidgetProvider : AppWidgetProvider() {

    abstract fun layoutRes(): Int
    abstract fun spectrumBars(): Int
    abstract fun coverTransform(context: Context): Transformation<Bitmap>
    abstract fun isFullLayout(): Boolean

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        refreshAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == MusicService.ACTION_WIDGET_REFRESH) {
            SpectrumWidgetSupport.saveStateFromIntent(context, intent)
            refreshAll(context)
        }
    }

    private fun refreshAll(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        val ids = mgr.getAppWidgetIds(ComponentName(context, this::class.java))
        var i = 0
        while (i < ids.size) {
            val id = ids[i]
            widgetScope.launch { updateWidget(context, mgr, id) }
            i++
        }
        scheduleTickIfNeeded(context)
    }

    private suspend fun updateWidget(
        context: Context,
        mgr: AppWidgetManager,
        widgetId: Int
    ) {
        val state = SpectrumWidgetSupport.readState(context)
        val theme = WidgetThemeHelper.getTheme(
            context, ContextCompat.getColor(context, R.color.mf_accent)
        )
        val cover = SpectrumWidgetSupport.loadCover(context, state.pic, coverTransform(context))
        val spectrum = SpectrumWidgetSupport.renderSpectrum(
            spectrumBars() * SPEC_W_PER_BAR, SPEC_H, spectrumBars(), state.isPlaying
        )
        val views = buildRemoteViews(context, state, theme, cover, spectrum)
        mgr.updateAppWidget(widgetId, views)
    }

    private fun buildRemoteViews(
        context: Context,
        state: SpectrumWidgetSupport.WidgetState,
        theme: WidgetThemeHelper.WidgetTheme,
        cover: Bitmap?,
        spectrum: Bitmap
    ): RemoteViews {
        val views = RemoteViews(context.packageName, layoutRes())
        val empty = state.title.isEmpty()
        val full = isFullLayout()
        val showMeta = full && !empty

        if (cover != null) {
            views.setImageViewBitmap(R.id.widget_spec_cover, cover)
        } else {
            views.setImageViewResource(R.id.widget_spec_cover, R.drawable.ic_music_note)
        }
        views.setTextViewText(R.id.widget_spec_title, if (empty) "未在播放" else state.title)
        views.setTextColor(R.id.widget_spec_title, theme.textPrimaryColor)
        views.setTextViewText(R.id.widget_spec_artist, if (empty) "" else state.artist)
        views.setTextColor(R.id.widget_spec_artist, theme.textSecondaryColor)

        views.setTextViewText(R.id.widget_spec_source, SpectrumWidgetSupport.sourceLabel(state.source))
        views.setTextColor(R.id.widget_spec_source, theme.accentColor)
        views.setViewVisibility(R.id.widget_spec_source, if (showMeta) View.VISIBLE else View.GONE)

        views.setImageViewBitmap(R.id.widget_spec_spectrum, spectrum)

        val pos = SpectrumWidgetSupport.estimatedPosition(state)
        val dur = state.duration
        views.setProgressBar(R.id.widget_spec_progress, dur.coerceAtLeast(1L).toInt(), pos.toInt(), false)
        views.setTextViewText(R.id.widget_spec_current, SpectrumWidgetSupport.formatTime(pos))
        views.setTextViewText(R.id.widget_spec_total, SpectrumWidgetSupport.formatTime(dur))
        views.setViewVisibility(R.id.widget_spec_progress_row, if (showMeta) View.VISIBLE else View.GONE)

        views.setImageViewResource(
            R.id.widget_spec_play,
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        views.setViewVisibility(R.id.widget_spec_prev, if (full) View.VISIBLE else View.GONE)
        views.setOnClickPendingIntent(R.id.widget_spec_play, WidgetClickRouter.playPausePendingIntent(context))
        views.setOnClickPendingIntent(R.id.widget_spec_next, WidgetClickRouter.nextPendingIntent(context))
        views.setOnClickPendingIntent(R.id.widget_spec_prev, WidgetClickRouter.previousPendingIntent(context))
        return views
    }

    // ponytail: 自广播 tick 复用 ACTION_WIDGET_REFRESH，无 extras → saveStateFromIntent 跳过覆写。
    // 无小部件 / 暂停时取消定时，停止循环。
    private fun scheduleTickIfNeeded(context: Context) {
        val state = SpectrumWidgetSupport.readState(context)
        val mgr = AppWidgetManager.getInstance(context)
        val ids = mgr.getAppWidgetIds(ComponentName(context, this::class.java))
        val intent = Intent(context, this::class.java).apply {
            action = MusicService.ACTION_WIDGET_REFRESH
        }
        val pi = PendingIntent.getBroadcast(
            context, TICK_REQ, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (ids.isEmpty() || !state.isPlaying) {
            alarm.cancel(pi)
            return
        }
        val triggerAt = System.currentTimeMillis() + TICK_MS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC, triggerAt, pi)
        } else {
            alarm.set(AlarmManager.RTC, triggerAt, pi)
        }
    }

    companion object {
        private const val TICK_MS = 1000L
        private const val TICK_REQ = 0x5718
        private const val SPEC_W_PER_BAR = 14
        private const val SPEC_H = 56
    }
}

// ponytail: 进程级协程作用域承载封面解码+频谱渲染（IO）；provider 实例短暂，作用域须常驻。
private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
