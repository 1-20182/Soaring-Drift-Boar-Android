package com.melodyflow.app.util

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate

/**
 * 三档主题（用户拍板口径：**跟随系统 / 浅色 / 深色，默认跟随系统**）。
 *
 * 为什么要有这个类（而不是各页面各判一次）：
 *  - 夜间态判定必须**唯一**。本项目已有同类教训（「今天」只由 `AppClock` 决定），
 *    分散判定必然在「系统深色 + 用户选浅色」这类组合上互相打架。
 *  - 深浅只走**资源限定符**（values-night 与 drawable-night 目录）+ 本类的判定，
 *    除窗口/WebView 底色这两个集中常量（见 `WebPlayerActivity`）外，Kotlin 里不散写颜色。
 *
 * 三档怎么落地（两条互不冲突的通道）：
 *  1. **AppCompatActivity**（开屏 / 网易云登录 / QQ 登录）：由
 *     [AppCompatDelegate.setDefaultNightMode] 在 `Application.onCreate` 读档设一次，
 *     AppCompat 自己给这些活动套 configuration override → 资源按档位解析。
 *     Application 里调用时**一个 Activity 都还没 attach**，因此 0 次 recreate。
 *  2. **非 AppCompat 活动**（`glass/WebPlayerActivity` 是 FragmentActivity，AppCompat 管不到它）：
 *     在 `attachBaseContext` 里用 [wrap] 把档位写进 uiMode，资源解析与档位一致。
 *     运行时切档**不重建**该活动（只改系统栏 + 底色 + 推 JS 钩子）。
 *
 * prefs：`melodyflow_settings` / 键 `theme_mode` / 值 `system|light|dark`，**缺省 = system**。
 * 备份（`BackupManager`）只导白名单键，缺键即默认＝跟随系统，天然向后兼容。
 */
enum class ThemeMode(val key: String) {

    /** 跟随系统（默认）。 */
    SYSTEM("system"),

    /** 强制浅色。 */
    LIGHT("light"),

    /** 强制深色。 */
    DARK("dark");

    companion object {

        /** 与项目其它设置项同源：`melodyflow_settings`（见 CacheManager / BackupManager / LocalScanService）。 */
        private const val PREFS = "melodyflow_settings"

        /** 档位键（snake_case，无前缀——沿用本项目既有键名风格）。 */
        private const val KEY_THEME_MODE = "theme_mode"

        /** 解析桥 → 档位；非法字符串返回 null（调用方据此拒绝写入）。 */
        fun parse(raw: String?): ThemeMode? {
            val v = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.key == v }
        }

        /** 读档（不做任何 IO 之外的推断；缺键/脏值一律回落 [SYSTEM]）。 */
        fun read(ctx: Context): ThemeMode =
            parse(prefs(ctx).getString(KEY_THEME_MODE, null)) ?: SYSTEM

        /** 落库（同步 commit 会卡调用线程，统一 apply；读档只在启动/切档时发生一次）。 */
        fun write(ctx: Context, mode: ThemeMode) {
            prefs(ctx).edit().putString(KEY_THEME_MODE, mode.key).apply()
        }

        /**
         * **唯一的夜间判定**（`true` = 当前应呈现深色）。
         *
         * - `LIGHT` → false；`DARK` → true；
         * - `SYSTEM` → 读**系统真实配置**（见 [systemIsDark]）。
         *
         * ⚠️ 为什么 SYSTEM 不读 `ctx.resources`：`WebPlayerActivity` 在
         * `attachBaseContext` 里用 [wrap] 把强制档写进过 configuration，那份 override 会
         * 一直粘在该活动上（不重建就换不掉）。若在这里读活动资源，
         * 「强制深色 → 改成跟随系统」会永远停在深色（2026-10-29 真机实测踩到）。
         *
         * @param config `onConfigurationChanged` 拿到的新配置（最准）；传 null 时回落到
         *   `applicationContext` 的系统配置（Application 不参与 [wrap]，不会被粘住）。
         */
        fun resolve(ctx: Context, config: Configuration? = null): Boolean = when (read(ctx)) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM -> systemIsDark(ctx, config)
        }

        /**
         * 系统层面的夜间态（忽略本 App 的档位）。
         *
         * 取值优先级：`config` 参数 → `applicationContext.resources` → `ctx.resources`。
         * 前两级都不受活动级 configuration override 影响。
         */
        fun systemIsDark(ctx: Context, config: Configuration? = null): Boolean {
            if (config != null) return isNightConfig(config)
            val appRes = runCatching { ctx.applicationContext?.resources }.getOrNull()
            if (appRes != null) return isNightConfig(appRes.configuration)
            return isNightConfig(ctx.resources.configuration)
        }

        private fun isNightConfig(cfg: Configuration): Boolean =
            (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES


        /** 档位 → `AppCompatDelegate.MODE_NIGHT_*`。 */
        fun toDelegateMode(mode: ThemeMode): Int = when (mode) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }

        /**
         * 按已存档位设定全局夜间档（AppCompat 活动下次创建即生效）。
         * 只允许在 `Application.onCreate`（此时无 Activity，0 次 recreate）或
         * `WebPlayerActivity` 的切档回调里调用。
         */
        fun applyDefaultNightMode(ctx: Context) {
            AppCompatDelegate.setDefaultNightMode(toDelegateMode(read(ctx)))
        }

        /**
         * 把档位写进 [base] 的 configuration（供非 AppCompat 活动的 `attachBaseContext`）。
         *
         * `SYSTEM` 档原样返回（系统 configuration 本来就是答案）；
         * 强制档则只改 `UI_MODE_NIGHT_MASK` 两位，其余配置原封不动。
         */
        fun wrap(base: Context): Context {
            val mode = read(base)
            val baseCfg = base.resources.configuration
            // 目标夜间位：强制档取档位；SYSTEM 取**系统真实值**（Application 不参与 wrap，
            // 不会被活动级 override 粘住）。这样「强制深色 → 跟随系统」时能把旧的
            // 深色 override 洗掉，否则识曲弹窗等宿主资源会一直停在夜间色。
            val targetNight = when (mode) {
                ThemeMode.DARK -> Configuration.UI_MODE_NIGHT_YES
                ThemeMode.LIGHT -> Configuration.UI_MODE_NIGHT_NO
                ThemeMode.SYSTEM -> {
                    val appCfg = runCatching { base.applicationContext?.resources?.configuration }.getOrNull()
                    ((appCfg?.uiMode ?: baseCfg.uiMode) and Configuration.UI_MODE_NIGHT_MASK)
                }
            }
            val want = (baseCfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or targetNight
            if (want == baseCfg.uiMode) return base
            val cfg = Configuration(baseCfg)
            cfg.uiMode = want
            return base.createConfigurationContext(cfg)
        }

        private fun prefs(ctx: Context) =
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}
