package com.melodyflow.app.ui.view.gl

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * ponytail: 动态背景画质分级管理 —— tier 决策 + 探针结果持久化 + 弱设备黑名单。
 *
 * 决策链（D3/D8）：
 * 1. 用户设置覆盖（bg_quality_override=true → 强制 HIGH；false → 自动）
 * 2. 弱 GPU 黑名单（Build.MODEL 精确匹配）→ FALLBACK_CANVAS（不创建 GL 视图）
 * 3. 缓存的探针结果（上次启动 runtime probe 测得）→ 直接复用，免重复探针
 * 4. 低内存设备（isLowRamDevice）→ HALF_RES 起步
 * 5. 其余 → HIGH 起步，由 CosmicBackgroundView 的 runtime probe（前 60 帧 median 帧时间）降级
 *
 * 天花板：黑名单为空集（无已知弱 GPU 清单），用 isLowRamDevice 作代理；升级路径：维护 Build.MODEL 表。
 * 天花板：runtime probe 在 CosmicBackgroundView 内执行（需 GL context），本类只提供初始 tier + 持久化。
 */
enum class QualityTier { HIGH, HALF_RES, FALLBACK_CANVAS }

object BackgroundQualityManager {

    private const val PREFS = "MelodyFlow"
    private const val KEY_OVERRIDE = "bg_quality_override"   // Boolean；true=强制 HIGH
    private const val KEY_CACHED_TIER = "bg_quality_cached_tier"  // String(QualityTier.name)

    // ponytail: 已知弱 GPU 黑名单 —— 当前为空，靠 isLowRamDevice 代理；升级路径：补充具体 Build.MODEL。
    private val GPU_BLACKLIST: Set<String> = emptySet()

    /** 启动时调用的初始 tier（不跑 GL probe，仅按静态信号决策） */
    fun resolveInitialTier(context: Context): QualityTier {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // 用户强制 HIGH
        if (prefs.getBoolean(KEY_OVERRIDE, false)) return QualityTier.HIGH
        // 黑名单 → 直接 Canvas，不创建 GL 视图
        if (Build.MODEL in GPU_BLACKLIST) return QualityTier.FALLBACK_CANVAS
        // 缓存的探针结果（上次启动测得，免重复探针）
        prefs.getString(KEY_CACHED_TIER, null)?.let { cached ->
            return runCatching { QualityTier.valueOf(cached) }.getOrDefault(QualityTier.HIGH)
        }
        // 低内存设备 → 半分辨率起步
        if (isLowRamDevice(context)) return QualityTier.HALF_RES
        return QualityTier.HIGH
    }

    /** runtime probe 测得新 tier 后持久化，下次启动直接复用（避免每次探针） */
    fun cacheTier(context: Context, tier: QualityTier) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_CACHED_TIER, tier.name).apply()
    }

    /** 用户在 Settings 切换画质覆盖时清除缓存，让下次启动重新决策 */
    fun clearCache(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_CACHED_TIER).apply()
    }

    private fun isLowRamDevice(context: Context): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.isLowRamDevice == true
        }.getOrDefault(false)
    }
}
