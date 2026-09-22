package com.melodyflow.app.data

import android.content.Context
import com.melodyflow.app.util.MelodyFlowAppProvider

/**
 * 播放音质偏好存储（2026-09-21 阶段2）。
 *
 * 仅服务当前真正支持多音质的源（酷我 standard/lossless）。存全局偏好，按 server 分 key——
 * 这样切源后各源保留各自音质选择；酷我切到无损时 getSongUrl 用 flac 容器。
 *
 * 天花板：仅酷我有实现；酷狗/网易/QQ 音质切换需各源 API 支持（见 agents.md 阶段1待补），
 * 后续加源音质时在此扩展而非堆叠 if。
 */
object PlaybackQualityStore {
    private const val PREFS = "melodyflow_quality"
    private const val PREFIX = "quality_"

    /** 读取某 server 的当前音质档（缺省 standard）。 */
    fun getLevel(context: Context, server: String): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(PREFIX + server, "standard") ?: "standard"
    }

    fun setLevel(context: Context, server: String, level: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(PREFIX + server, level).apply()
    }

    /** 便捷：无 Context 时取 appContext。 */
    fun getLevel(server: String): String {
        val ctx = MelodyFlowAppProvider.context ?: return "standard"
        return getLevel(ctx, server)
    }

    fun setLevel(server: String, level: String) {
        val ctx = MelodyFlowAppProvider.context ?: return
        setLevel(ctx, server, level)
    }
}