package com.melodyflow.app.util

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * 歌单/收藏封面缓存（2026-09-13 用户反馈）：
 * 收藏与歌单卡片此前显示纯色占位块，改为展示「列表第一首歌的真实封面」。
 * 本缓存把 playlistId → 封面 URL 存入内存 + SharedPreferences，
 * 资料库等入口可零等待直接显示缓存封面，我的歌单页进入时后台刷新。
 */
object PlaylistCoverCache {

    private const val PREFS = "melodyflow_cover_cache"
    private val mem = ConcurrentHashMap<String, String>()

    @Volatile
    private var loaded = false

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 首次调用时把持久化的封面 URL 全量载入内存（进程存活期内不再读盘） */
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                prefs(ctx).all.forEach { (k, v) ->
                    if (v is String && v.isNotBlank()) mem[k] = v
                }
            }
            loaded = true
        }
    }

    /** 同步取缓存（可能为 null——调用方回退占位色块） */
    fun get(key: String): String? = mem[key]?.takeIf { it.isNotBlank() }

    /**
     * 后台刷新：loader 返回新封面 URL 则写缓存并返回；
     * 刷新失败/空返回缓存旧值（尽量不回落占位色块）。
     */
    suspend fun refresh(ctx: Context, key: String, loader: suspend () -> String): String? {
        val fresh = runCatching { loader() }.getOrNull()?.takeIf { it.isNotBlank() }
        if (fresh != null) {
            mem[key] = fresh
            runCatching { prefs(ctx).edit().putString(key, fresh).apply() }
            return fresh
        }
        return get(key)
    }
}
