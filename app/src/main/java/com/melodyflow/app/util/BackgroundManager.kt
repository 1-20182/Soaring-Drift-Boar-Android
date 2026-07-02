package com.melodyflow.app.util

import android.app.Activity

/**
 * V21: 自定义背景功能已取消。背景由主题 ?attr/colorSurface 统一管理（亮色白/暗色黑，跟随系统）。
 * 保留公共 API 作为 no-op，避免 21 处调用点编译失败。
 */
object BackgroundManager {
    fun applyToActivity(activity: Activity) {}
    fun clearCache() {}
    fun updateForDarkMode(activity: Activity) {}
}
