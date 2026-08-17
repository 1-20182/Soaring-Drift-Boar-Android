package com.melodyflow.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
 * J1: 已删除 AlarmManager 1Hz 自续期唤醒循环（原 scheduleTickIfNeeded）。
 * 该循环与 MusicService 既有的 1 秒 Handler 循环完全重复，且用它刷新息屏时
 * 根本不可见的小部件是纯浪费，容易被 MIUI/华为判为「后台异常耗电」。
 * 现改为被动刷新：状态变化（播放/暂停/切歌）由 MusicService 立即推送，
 * 播放中的进度/频谱由 MusicService 的 1 秒循环节流推送（2s 一次 + 息屏停推）。
 * RemoteViews 仅支持预渲染 Bitmap 推送，无 Visualizer 真实数据，用 sin 波形伪频谱。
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

    companion object {
        // J1: TICK_MS / TICK_REQ 已随 AlarmManager 循环一并删除
        private const val SPEC_W_PER_BAR = 14
        private const val SPEC_H = 56
    }
}

// ponytail: 进程级协程作用域承载封面解码+频谱渲染（IO）；provider 实例短暂，作用域须常驻。
private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
