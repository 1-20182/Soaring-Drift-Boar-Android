package com.melodyflow.app.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.melodyflow.app.MelodyFlowApp

/**
 * 省流量模式 + 聚合搜索请求源数量（2026-09-26）。
 *
 * 背景（本次流量严查的根因）：
 * MusicService 里读的 `data_saver_enabled` 在**全仓库只有「读」没有「写」**——
 * 旧 SettingsActivity 被玻璃 UI 替换后开关一起消失，默认值 `true` 长期静默生效，
 * 而它挂的行为是「进度 25% 就整曲落盘预缓存下一首」（NextTrackPreloader 整曲下载，
 * 单文件上限 48MB / 缓存上限 96MB）。名字叫省流量，干的却是最耗流量的事，且用户关不掉。
 *
 * 本类把开关与语义重新落地，语义按用户描述重新定义：
 *  - 省流量模式开 → 不做整曲预缓存、搜索只查点选渠道、测速类功能不可用
 *  - 省流量模式关 → 恢复整曲预缓存，但**仅 Wi-Fi 下**执行（蜂窝网只解析 URL 不下载）
 *
 * 另提供「聚合搜索一次性请求几个源」配置，避免默认 6 源并行。
 */
object DataSaver {

    private const val PREFS = "MelodyFlow"
    private const val KEY_SAVER = "data_saver_mode"
    private const val KEY_SRC_COUNT = "search_source_count"

    /** 聚合搜索一次性请求的源数量候选。 */
    val SOURCE_COUNT_OPTIONS = listOf(1, 2, 3, 6)

    /** 默认同时请求 3 个源（原为固定 6 源全打）。 */
    const val DEFAULT_SOURCE_COUNT = 3

    /** 省流量模式开关（默认关：不改变既有观感，用户主动开启）。 */
    fun isOn(ctx: Context = MelodyFlowApp.getInstance()): Boolean =
        prefs(ctx).getBoolean(KEY_SAVER, false)

    fun setOn(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_SAVER, on).apply()
    }

    /** 聚合搜索一次性请求几个源。 */
    fun sourceCount(ctx: Context = MelodyFlowApp.getInstance()): Int =
        prefs(ctx).getInt(KEY_SRC_COUNT, DEFAULT_SOURCE_COUNT).coerceIn(1, SOURCE_COUNT_OPTIONS.last())

    fun setSourceCount(ctx: Context, n: Int) {
        prefs(ctx).edit().putInt(KEY_SRC_COUNT, n.coerceIn(1, SOURCE_COUNT_OPTIONS.last())).apply()
    }

    /**
     * 是否允许「整曲落盘预缓存」。
     *
     * 这是本次流量问题的头号来源：预缓存会把下一首**完整音频**（无损可达 30MB+）下载到本地，
     * 一旦用户跳过歌曲，这部分流量就白烧了。
     *  - 省流量模式开 → 一律不预缓存整曲
     *  - 省流量模式关 → 仅 Wi-Fi 下预缓存；蜂窝网络只解析播放 URL（轻量），不下载音频
     */
    fun allowFullTrackPreload(ctx: Context = MelodyFlowApp.getInstance()): Boolean {
        if (isOn(ctx)) return false
        return isOnWifi(ctx)
    }

    /** 当前是否处于 Wi-Fi / 以太网（未知或异常保守判否，宁可不预缓存）。 */
    fun isOnWifi(ctx: Context = MelodyFlowApp.getInstance()): Boolean = runCatching {
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching false
        val net = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    /** 测速 / 连通性检测类功能是否可用（省流量下关闭，省得为测速白跑包）。 */
    fun speedTestAvailable(ctx: Context = MelodyFlowApp.getInstance()): Boolean = !isOn(ctx)

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
