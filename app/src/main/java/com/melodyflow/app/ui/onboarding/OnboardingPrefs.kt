package com.melodyflow.app.ui.onboarding

import android.content.Context
import android.provider.Settings
import com.melodyflow.app.BuildConfig

/**
 * 首次启动 / 版本更新引导 的状态管理。
 *
 * 与 View 版「功能导览」高亮层 (OnboardingOverlay) 相互独立：本类只管
 * “4 步欢迎流程(欢迎→条款→个性化→登录)” 是否应在本次启动展示，
 * 由 SplashActivity 在拉起 GlassHomeActivity 之前调用 [shouldShow]。
 *
 * 存储复用 App 统一的 "MelodyFlow" SharedPreferences 文件，键以 onboarding_ 前缀隔离，
 * 不污染功能导览的 onboarding_completed 等旧键。
 *
 * ⚠️ OnboardingOverlay 已于 2026-09-20 随旧 UI 清理归档（它按老首页 R.id 高亮，
 *    且全工程从未调用 show()）。下方仍读 onboarding_completed 仅用于识别「老用户升级」文案，
 *    勿据此恢复该高亮层；若需功能导览，请按新玻璃 UI 锚点重新实现。
 *
 * 版本真源 = [BuildConfig.VERSION_NAME]（build.gradle.kts 单一来源，符合 AGENTS.md 红线）。
 */
object OnboardingPrefs {

    private const val PREFS_NAME = "MelodyFlow"

    // —— 键（onboarding_ 前缀，与旧 OnboardingManager 隔离）——
    private const val KEY_VERSION = "onboarding_version"   // 已展示引导的版本号；null=从未展示
    private const val KEY_NICK = "onboarding_nickname"
    private const val KEY_GENDER = "onboarding_gender"
    private const val KEY_RESET = "onboarding_reset"       // 设置页「重新显示」置 true，闸门消费后清除

    /** 当前 App 版本（单一真源）。 */
    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /**
     * 是否曾完整展示过（用于欢迎页首启/更新文案区分）。
     * ponytail: 老用户升级时没有新 onboarding_version 键，但旧功能导览 onboarding_completed 已置位，
     * 需一并视为「老用户」→ 显示更新文案而非首启文案。
     */
    fun previouslyShown(context: Context): Boolean =
        OnboardingManager.isCompleted(context) ||
            prefs(context).getString(KEY_VERSION, null) != null

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 是否应展示 4 步引导。三态：
     * 1) 设置页显式请求重置 (reset=true) → 展示，并消费该标志；
     * 2) 从未展示过 (version=null) → 首启，展示；
     * 3) 已展示版本 ≠ 当前版本 → 版本更新，展示；
     * 否则不展示。
     */
    fun shouldShow(context: Context): Boolean {
        val p = prefs(context)
        if (p.getBoolean(KEY_RESET, false)) {
            p.edit().putBoolean(KEY_RESET, false).apply() // 消费重置标志
            return true
        }
        val shown = p.getString(KEY_VERSION, null)
        return shown == null || shown != currentVersion
    }

    /** 流程正常走完：记录当前版本 + 昵称/性别，并清除重置标志，闸门此后不再弹出。 */
    fun markCompleted(context: Context, nickname: String?, gender: String?) {
        prefs(context).edit().apply {
            putString(KEY_VERSION, currentVersion)
            if (!nickname.isNullOrBlank()) putString(KEY_NICK, nickname)
            if (!gender.isNullOrBlank()) putString(KEY_GENDER, gender)
            putBoolean(KEY_RESET, false) // 防止「设置页重显」标志残留导致下次正常启动又弹
            apply()
        }
    }

    /** 设置页「重新显示欢迎页」：下次启动展示。 */
    fun requestReshow(context: Context) {
        prefs(context).edit().putBoolean(KEY_RESET, true).apply()
    }

    fun getNickname(context: Context): String? =
        prefs(context).getString(KEY_NICK, null)?.takeIf { it.isNotBlank() }

    fun getGender(context: Context): String? =
        prefs(context).getString(KEY_GENDER, null)?.takeIf { it.isNotBlank() }

    // —— 无障碍 / 动效降级 ——
    /**
     * 系统「移除动画」(animator_duration_scale=0) 或「减弱动态效果」时返回 true，
     * 调用方据此跳过非必要动效，保证可读性与性能（对齐 LGA 验收铁律）。
     */
    fun isReducedMotion(context: Context): Boolean {
        return try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale == 0f
        } catch (_: Exception) {
            false
        }
    }
}
