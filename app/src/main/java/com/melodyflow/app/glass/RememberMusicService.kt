package com.melodyflow.app.glass

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.melodyflow.app.service.MusicService

/** ponytail: 绑定已运行的 MusicService，返回可调 setPlaylist/playSong 的实例。
 *  页面离开时自动解绑。复用同一份绑定逻辑，避免每页复制 ServiceConnection 样板。 */
@Composable
fun rememberMusicService(): MusicService? {
    val ctx = LocalContext.current
    var svc by remember { mutableStateOf<MusicService?>(null) }
    DisposableEffect(Unit) {
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                svc = (binder as? MusicService.LocalBinder)?.getService()
            }
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        val appCtx = ctx.applicationContext
        val intent = Intent(appCtx, MusicService::class.java)
        try { appCtx.bindService(intent, conn, Context.BIND_AUTO_CREATE) } catch (_: Exception) {}
        onDispose { runCatching { appCtx.unbindService(conn) } }
    }
    return svc
}