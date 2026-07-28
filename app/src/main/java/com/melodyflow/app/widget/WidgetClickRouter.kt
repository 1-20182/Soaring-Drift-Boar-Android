package com.melodyflow.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.melodyflow.app.R
import com.melodyflow.app.service.MusicService

object WidgetClickRouter {
    fun openCalendarEvent(context: Context, date: Long) {
        val intent = Intent(context, MusicCalendarConfigActivity::class.java).apply {
            putExtra("date", date)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    fun openSettings(context: Context) {
        val intent = Intent(context, MusicCalendarSettingsActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    fun playSong(context: Context, songId: String) {
        val intent = Intent("com.melodyflow.app.action.PLAY_SONG").apply {
            putExtra("song_id", songId)
            `package` = context.packageName
        }
        context.sendBroadcast(intent)
    }

    // ponytail: 频谱小组件控件 → MusicService 现有 action（onStartCommand 已处理 play/pause/next/prev）。
    // 用 getForegroundService（API 26+）确保 service 不在前台时也能拉起媒体服务。
    fun playPausePendingIntent(context: Context): PendingIntent =
        controlPendingIntent(context, MusicService.ACTION_PLAY_PAUSE, 1)

    fun nextPendingIntent(context: Context): PendingIntent =
        controlPendingIntent(context, MusicService.ACTION_NEXT, 2)

    fun previousPendingIntent(context: Context): PendingIntent =
        controlPendingIntent(context, MusicService.ACTION_PREVIOUS, 3)

    private fun controlPendingIntent(context: Context, action: String, code: Int): PendingIntent {
        val intent = Intent(context, MusicService::class.java).apply { this.action = action }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(context, code, intent, flags)
        } else {
            PendingIntent.getService(context, code, intent, flags)
        }
    }
}