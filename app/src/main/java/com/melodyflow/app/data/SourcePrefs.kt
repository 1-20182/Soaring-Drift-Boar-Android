package com.melodyflow.app.data

import android.content.Context
import android.content.Intent
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.MusicSourceManager

/**
 * Phase 2 音源聚合开关（design-glass「音源管理」页真实可用）。
 *
 * - 仅做「聚合启用/停用」记录，**不**破解任何平台会员/VIP，对外文案统一称「音乐平台 / 开放音源」。
 * - 持久化到 SharedPreferences，切换后广播 [ACTION_SOURCES_CHANGED] 通知搜索等上层刷新。
 * - 默认：全部可见源 + 封存源均视为「启用」聚合（封存源为占位，无实现，仅记录用户意图）。
 */
object SourcePrefs {
    private const val PREFS = "melodyflow_source_toggles"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ORDER = "order"

    /** 自定义广播：音源启用集合变化 */
    const val ACTION_SOURCES_CHANGED = "com.melodyflow.app.SOURCES_CHANGED"

    /**
     * 当前被用户启用（聚合）的音源 server 集合。
     *
     * 2026-09-28「实事求是」收口：**只有真实有实现的源才可能处于启用态**。
     * 此前默认返回 `MusicSource.entries.map { it.server }` —— 把 audius / radio 这两个
     * 纯占位空实现也算了进去（它们既没有解析实现，也不再出现在音源管理页里）。
     * 后果：聚合搜索会给它们白发一轮空请求，然后静默失败，用户只看到"搜索变慢"。
     * 现在统一与 [com.melodyflow.app.model.MusicSourceManager.getVisibleSources] 对齐：
     * 未封存源 + 用户已显式启用的插件源；历史 prefs 里残留的占位源会被 intersect 剔除。
     */
    fun getEnabledSources(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val usable = MusicSourceManager.getVisibleSources().map { it.server }.toSet()
        val saved = prefs.getStringSet(KEY_ENABLED, null)
        return (saved ?: usable).intersect(usable)
    }

    /** 音源展示/搜索优先级顺序（默认枚举声明顺序）。用于搜索结果排序。 */
    fun getOrder(context: Context): List<String> {
        val def = MusicSource.entries.map { it.server }
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ORDER, null) ?: return def
        val order = saved.split(',').filter { it.isNotEmpty() }
        // ponytail: 网易云固定兜底音源永远置于首位，不可被拖拽/替换/关闭。
        val rest = (order + def).filter { it != MusicSource.NETEASE.server }
        return listOf(MusicSource.NETEASE.server) + rest
    }

    /** 全量保存音源顺序（拖拽排序后写回），并广播刷新。 */
    fun setOrder(context: Context, order: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ORDER, order.joinToString(","))
            .apply()
        notify(context)
    }

    fun isEnabled(context: Context, server: String): Boolean =
        getEnabledSources(context).contains(server)

    fun setEnabled(context: Context, server: String, enabled: Boolean) {
        val set = getEnabledSources(context).toMutableSet()
        if (enabled) set.add(server) else set.remove(server)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_ENABLED, set)
            .apply()
        notify(context)
    }

    fun toggle(context: Context, server: String) {
        setEnabled(context, server, !isEnabled(context, server))
    }

    private fun notify(context: Context) {
        try {
            context.sendBroadcast(Intent(ACTION_SOURCES_CHANGED))
        } catch (_: Exception) {
        }
    }
}
