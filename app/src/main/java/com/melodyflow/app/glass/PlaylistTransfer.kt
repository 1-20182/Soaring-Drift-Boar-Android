package com.melodyflow.app.glass

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.melodyflow.app.db.PlaylistSongEntity
import java.io.File

/**
 * 歌单导出 / 跨平台迁移（2026-09-25）。
 *
 * 用户的原始场景：「不愿下多个音乐软件占内存 → 从别的平台导入歌曲 → 快速挑出想听的 → 建新歌单」。
 * 这条链路的**出口**就是导出：把歌单变成一份别的软件/别的设备能直接读的清单。
 *
 * 提供三种落地形态，覆盖所有迁移场景：
 *  - [playlistAsPlainText] + [shareText]：纯文本走系统分享面板（微信/邮件/备忘录/隔空投送），
 *    对方复制过来就能在自己软件里搜索重建 —— 这是最通用、零权限的一条路；
 *  - [playlistAsM3u] + [saveTextToDownloads]：标准 M3U8 播放列表落到「下载/悠音流」，
 *    可搬到电脑端播放器（foobar2000 / VLC / MusicBee）直接打开；
 *  - [copyToClipboard]：剪贴板，方便粘贴到任意输入框。
 *
 * 刻意不做「导出为加密自有格式」——那对跨平台迁移毫无价值，还制造锁定。
 */

/** 单曲清单行：「歌名 - 歌手」。空歌手不留下孤零零的分隔符。 */
private fun line(e: PlaylistSongEntity): String {
    val artist = e.artist.trim()
    return if (artist.isEmpty()) e.songName.trim() else "${e.songName.trim()} - $artist"
}

/**
 * 人可读清单：首行歌单名 + 曲目数，其后每行一首。
 * 不做 `#EXTM3U` 装饰 —— 这份文本的目的是**给人看/给人复制搜索**，不是给播放器解析。
 */
fun playlistAsPlainText(title: String, songs: List<PlaylistSongEntity>): String = buildString {
    append(title).append("（").append(songs.size).append(" 首）")
    append('\n').append('\n')
    songs.forEachIndexed { i, e -> append(i + 1).append(". ").append(line(e)).append('\n') }
}

/**
 * 标准 M3U8：`#EXTINF` 时长未知填 -1（M3U 规范允许），路径位放「歌名 - 歌手」，
 * 桌面播放器打开时至少能显示曲目名，不会是一堆空白行。
 */
fun playlistAsM3u(title: String, songs: List<PlaylistSongEntity>): String = buildString {
    append("#EXTM3U\n")
    append("#PLAYLIST:").append(title.trim().replace('\n', ' ')).append('\n')
    songs.forEach { e ->
        append("#EXTINF:-1,").append(line(e)).append('\n')
        // 无本地路径：占位为「歌名 - 歌手」，播放器会标红但列表可读，便于对照手工补齐
        append(line(e)).append('\n')
    }
}

/** 文件系统 / 分享用的安全文件名（去掉非法字符，超长截断，空名兜底）。 */
fun safeExportFileName(title: String): String {
    val cleaned = title.trim().replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_')
    return (cleaned.ifEmpty { "playlist" }).take(60)
}

/** 系统分享面板。分享纯文本无需任何权限，是最稳的一条迁移通道。 */
fun shareText(ctx: Context, subject: String, text: String) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        // LocalContext 在 Compose 里通常是 Activity；万一不是（Application），补 NEW_TASK 避免崩
        val chooser = Intent.createChooser(send, "导出歌单").apply {
            if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(chooser)
    }
}

/** 写剪贴板。 */
fun copyToClipboard(ctx: Context, label: String, text: String) {
    runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

/**
 * 把文本落到公共「下载/悠音流」目录，返回给用户看的位置描述；失败返回 null。
 *
 * Android 10+ 走 MediaStore.Downloads（分区存储，无需任何权限）；
 * 10 以下走 [Environment.DIRECTORY_DOWNLOADS] 直写，需要 WRITE_EXTERNAL_STORAGE ——
 * 未授权时返回 null，由调用方提示改用「分享文本」，不做静默失败。
 */
@Suppress("InlinedApi")
fun saveTextToDownloads(ctx: Context, fileName: String, mime: String, content: String): String? {
    return runCatching {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val relDir = Environment.DIRECTORY_DOWNLOADS + "/悠音流"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, relDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
            // IS_PENDING 归零，文件才对本机文件管理器 / 其它应用可见
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } else {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return null
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "悠音流")
            if (!dir.exists() && !dir.mkdirs()) return null
            File(dir, fileName).writeBytes(bytes)
        }
        "$relDir/$fileName"
    }.getOrNull()
}
