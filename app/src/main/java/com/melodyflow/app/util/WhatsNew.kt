package com.melodyflow.app.util

import android.content.Context
import com.melodyflow.app.BuildConfig

/**
 * 「版本更新要点」弹窗的判定与记忆（2026-10-29 新增）。
 *
 * 规则（用户口径）：**检测到版本号往上升，就自动弹一次本版本的更新要点**。
 *  - 升级（上次用过的 versionCode < 当前）：弹；同版本不再弹；降级不弹。
 *  - 首次安装：不弹（没有「上一个版本」可对比，弹出来只会让人困惑）。
 *  - 用户没关掉就被杀进程：标记仍在，下次启动继续弹（不会因为「升级后第一次启动被中断」而漏掉）。
 *
 * 之所以把判定做成纯函数（[pendingOnLaunch] / [decideShow]）：`SharedPreferences` 依赖 Android 运行时，
 * 纯逻辑才能用 JVM 单测钉死「什么情况下该弹、什么情况下不该弹」。
 */
object WhatsNew {

    private const val PREFS = "whats_new"
    private const val KEY_PENDING = "pending"
    private const val KEY_SHOWN_CODE = "shown_version_code"
    private const val KEY_SHOWN_NAME = "shown_version_name"

    /**
     * 每次冷启动调用一次（[com.melodyflow.app.ui.SplashActivity]），
     * 必须在写入「本次 versionCode」之前拿到 [previousVersionCode]（上次实际运行过的版本）。
     */
    fun onAppLaunched(context: Context, previousVersionCode: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val shownName = prefs.getString(KEY_SHOWN_NAME, "").orEmpty()
        if (pendingOnLaunch(previousVersionCode, BuildConfig.VERSION_CODE, shownName, BuildConfig.VERSION_NAME)) {
            prefs.edit().putBoolean(KEY_PENDING, true).apply()
        }
    }

    /** 前端问「要不要弹」：只读，不改状态（真正关掉时才 [markShown]）。 */
    fun shouldShow(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return decideShow(
            pending = prefs.getBoolean(KEY_PENDING, false),
            shownVersionName = prefs.getString(KEY_SHOWN_NAME, "").orEmpty(),
            currentVersionName = BuildConfig.VERSION_NAME,
        )
    }

    /** 用户在弹窗里点了「我知道了」（或主动关闭）→ 记下本版本已读，之后不再弹。 */
    fun markShown(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PENDING, false)
            .putInt(KEY_SHOWN_CODE, BuildConfig.VERSION_CODE)
            .putString(KEY_SHOWN_NAME, BuildConfig.VERSION_NAME)
            .apply()
    }

    // ============================================================
    // 纯判定（JVM 单测覆盖）
    // ============================================================

    /**
     * 本次启动要不要把「有待展示的更新要点」立起来。
     *
     * @param previousVersionCode 上次运行过的 versionCode；0/-1 表示没有历史（首次安装）
     */
    fun pendingOnLaunch(
        previousVersionCode: Int,
        currentVersionCode: Int,
        shownVersionName: String,
        currentVersionName: String,
    ): Boolean {
        if (previousVersionCode <= 0) return false            // 首次安装：不弹
        if (previousVersionCode >= currentVersionCode) return false // 同版本 / 降级：不弹
        return shownVersionName != currentVersionName         // 本版本要点还没被看过
    }

    /** 当前是否有「已立起、且本版本还没看过」的待展示标记。 */
    fun decideShow(
        pending: Boolean,
        shownVersionName: String,
        currentVersionName: String,
    ): Boolean = pending && shownVersionName != currentVersionName
}
