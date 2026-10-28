package com.melodyflow.app.glass.liquid

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * 设备能力分级（液态玻璃用）。
 *
 * 2026-10-28：旧液态玻璃 UI 已整体删除，但 [com.melodyflow.app.MelodyFlowApp] 冷启动
 * 仍会调 [init]（用于其它视觉组件的档位判断）。这里保留一个最小实现，
 * 免得为了一个初始化调用把启动流程改出分支。
 */
object DeviceCapability {

    enum class Tier { LOW, MID, HIGH }

    @Volatile
    var tier: Tier = Tier.MID
        private set

    @Volatile
    var initialised: Boolean = false
        private set

    fun init(context: Context) {
        if (initialised) return
        initialised = true
        tier = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val lowRam = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) am.isLowRamDevice else false
            val bigMem = am.memoryClass >= 512
            when {
                lowRam -> Tier.LOW
                bigMem && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> Tier.HIGH
                else -> Tier.MID
            }
        }.getOrDefault(Tier.MID)
    }

    val isHigh: Boolean get() = tier == Tier.HIGH
    val isLow: Boolean get() = tier == Tier.LOW
}
