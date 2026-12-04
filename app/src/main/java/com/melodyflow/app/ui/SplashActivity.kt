package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfPageTransitions
import com.melodyflow.app.util.ThemeMode
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsControllerCompat

/**
 * v13 欢迎开屏（用户要求：开屏问候与首页打招呼文案**同池同时段联动**）。
 *
 *  - 极浅冷白渐变底（bg_default_light，与冷启动窗口 / 引导页 / 主页同源；
 *    2026-09-28 由蓝夜壁纸 bg_default_night 换成纯 XML 渐变，零解码零 IO）
 *  - 居中品牌 + 时段问候（与 HomeFragmentV3 同一 16 条 C1 文案池、同一时段算法——
 *    同一分钟内启动，开屏与首页问候必然一致）
 *  - 版本更新公告（Changelog.SPLASH_ANNOUNCEMENT_*，按日期窗口显示）
 *  - 短暂停留后进主壳；后台恢复（isTaskRoot=false）直接让位
 */
class SplashActivity : AppCompatActivity() {

    private var launched = false

    // 问候文案池 2026-10-29 迁到 AppClock.GREETING_POOL（首页复用同一池、同一时段算法）。

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 开屏期间屏蔽返回键（原 onBackPressed(){} 空实现）。
        // 注意：manifest 的 android:enableOnBackInvokedCallback="true" 会让 API 33+ 框架
        // 绕过 onBackPressed() 覆写 → 必须注册到 onBackPressedDispatcher 才能真正拦住。
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { /* 刻意吞掉：开屏停留期内不允许返回 */ }
            }
        )

        // 后台恢复：让系统还原已有 Task 栈，不重走启动流程
        if (!isTaskRoot) {
            val intent = intent
            if (intent?.action == Intent.ACTION_MAIN || intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true) {
                finish()
                return
            }
        }

        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        // 三档主题（2026-10-29）：状态栏/导航栏图标风格必须与开屏背景同侧。
        // 深色开屏（前两层深灰渐变）配浅色图标，浅色开屏配深色图标；
        // 不显式声明时全靠 DayNight 父主题推导，运行时切档（AppCompat 重建页面）会短暂错位。
        applySystemBarIconStyle()

        // 2026-10-28：新手引导与「版本升级公告」两套流程暂时下线（后续重新设计）。
        // 现在启动链路只剩一条：开屏 → Web 主界面。
        //
        // 2026-10-29：版本更新要点弹窗改由 Web 首页呈现（玻璃弹窗，见 WebPlayerActivity.Bridge.whatsNew）。
        // 这里只在**写入本次 versionCode 之前**把「上次运行过的版本」交给 WhatsNew 判断是否升级，
        // 由它立起 pending 标记；真正的展示与「已读」记忆都在前端/桥接层完成。
        val prefs = getSharedPreferences("splash_version", MODE_PRIVATE)
        val previousVersionCode = prefs.getInt("last_version_code", 0)
        runCatching { com.melodyflow.app.util.WhatsNew.onAppLaunched(this, previousVersionCode) }
        setContentView(buildSplashView(false))
        prefs.edit().putInt("last_version_code", com.melodyflow.app.BuildConfig.VERSION_CODE).apply()
        launchMainDelayed(900L)
    }

    /**
     * 系统栏图标风格跟随解析后的主题：深色背景 → 浅色图标（false），浅色背景 → 深色图标（true）。
     * 判据统一走 [ThemeMode.resolve]，不在本页自己读 uiMode/prefs。
     */
    private fun applySystemBarIconStyle() {
        val dark = ThemeMode.resolve(this)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    /** 升级开屏：versionCode 变化后首启在开屏底部展示最新版本更新日志 */
    private fun buildSplashView(showChangelog: Boolean): android.view.View {
        val dp = resources.displayMetrics.density
        // 三档主题：本页多处装饰色（影色 / 玻璃卡）随主题走，判据统一 ThemeMode.resolve
        val darkTheme = ThemeMode.resolve(this)
        // 2026-09-28：默认背景换成极浅冷白渐变（用户口径「不花哨的浅色」）。
        // 原先此处铺一张蓝夜壁纸（bg_default_night，940×1672 jpg）+ 深色根背景，
        // 现在直接以同源的纯 XML 渐变为根背景 —— 少一次位图解码，且与冷启动窗口、
        // 引导页、主页背景同源，开机全程无跳变帧。
        val root = android.widget.FrameLayout(this).apply {
            background = getDrawable(R.drawable.bg_default_light)
        }
        val column = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
        }
        root.addView(column, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.CENTER
        ))

        val icon = android.widget.ImageView(this).apply {
            // V24 彩蛋：彩蛋模式激活时开屏图标替换为对应表情包
            val egg = com.melodyflow.app.util.EggModeManager.getActive(this@SplashActivity)
            val eggRes = com.melodyflow.app.util.EggModeManager.memeRes(egg)
            setImageResource(if (eggRes != 0) eggRes else R.drawable.app_icon)
        }
        column.addView(icon, android.widget.LinearLayout.LayoutParams((84 * dp).toInt(), (84 * dp).toInt()).apply {
            gravity = android.view.Gravity.CENTER
        })
        column.addView(android.widget.TextView(this).apply {
            text = "悠音流"
            textSize = 30f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.lga_text_primary))
            gravity = android.view.Gravity.CENTER
            // V26：玻璃语言——柔和投影让品牌字浮在光斑上
            // 三档主题（2026-10-29）：影色随主题，深色用中性黑影（原来的紫影 #3D2E66 压在深灰上会发灰发脏）
            setShadowLayer(
                8f, 0f, 2f,
                if (darkTheme) android.graphics.Color.argb(48, 0, 0, 0)
                else android.graphics.Color.argb(36, 61, 46, 102)
            )
        }, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (12 * dp).toInt() })

        // 时段问候（与首页同池同时段——统一走 AppClock，开屏 / 首页互相对得上）
        val line0 = com.melodyflow.app.util.AppClock.greetingLine()
        // V24 彩蛋：彩蛋模式激活时开屏问候替换为对应词库（喵言喵语 / 鸣潮梗）
        val eggMode = com.melodyflow.app.util.EggModeManager.getActive(this)
        val line = if (eggMode != com.melodyflow.app.util.EggModeManager.EggMode.NONE) {
            com.melodyflow.app.util.EggModeManager.randomQuote(eggMode)
        } else line0
        column.addView(android.widget.TextView(this).apply {
            text = line
            textSize = 14f
            setTextColor(getColor(R.color.lga_text_secondary))
            gravity = android.view.Gravity.CENTER
        }, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (10 * dp).toInt() })

        // 版本更新公告（日期窗口内显示）
        val announcement = currentSplashAnnouncement()
        if (announcement.isNotBlank()) {
            column.addView(android.widget.TextView(this).apply {
                text = announcement
                textSize = 12f
                setTextColor(getColor(R.color.lga_text_tertiary))
                gravity = android.view.Gravity.CENTER
                setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0)
            }, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (16 * dp).toInt() })
        }

        // V25 升级开屏：展示最新版本更新日志（滚动可读，不遮挡品牌区）
        // V26：卡片玻璃化——与全站液态玻璃语言统一：低透白渐变填充 + 细白描边 + 24dp 大圆角
        if (showChangelog) {
            column.addView(android.widget.ScrollView(this).apply {
                clipToOutline = true
                background = android.graphics.drawable.GradientDrawable().apply {
                    orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
                    // 三档主题（2026-10-29）：半透白换主题无关的「中性玻璃」令牌——
                    // 深色下白卡 = 白块，故改走 mf_glass_bg / mf_glass_brd（夜里自动变低透白）。
                    colors = intArrayOf(
                        getColor(R.color.mf_glass_bg),
                        getColor(R.color.mf_glass_brd)
                    )
                    cornerRadius = 24 * dp
                    setStroke(
                        (1.2f * dp).toInt().coerceAtLeast(1),
                        getColor(R.color.mf_glass_brd)
                    )
                }
                addView(android.widget.TextView(this@SplashActivity).apply {
                    text = com.melodyflow.app.Changelog.LATEST_RELEASE
                    textSize = 12f
                    setTextColor(getColor(R.color.lga_text_secondary))
                    setPadding((18 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
                })
            }, android.widget.LinearLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                (230 * dp).toInt()
            ).apply {
                topMargin = (18 * dp).toInt()
                marginStart = (22 * dp).toInt()
                marginEnd = (22 * dp).toInt()
            })
        }
        return root
    }

    /** Changelog.SPLASH_ANNOUNCEMENT_*：开屏日期窗口内的公告（窗口外返回空） */
    private fun currentSplashAnnouncement(): String {
        return try {
            // 2026-10-29 v2.3.0：日期统一走 AppClock（和首页「今天」标签同一个时区/同一套判断）
            val md = com.melodyflow.app.util.AppClock.monthDayKey()
            val after = com.melodyflow.app.Changelog.SPLASH_ANNOUNCEMENT_AFTER
            val before = com.melodyflow.app.Changelog.SPLASH_ANNOUNCEMENT_BEFORE
            // 发版日（10/29）起 10 天「今日更新」，随后 12 天「版本更新」
            if (after.isBlank() && before.isBlank()) "" else if (md in 1029..1107) after else if (md in 1108..1120) before else ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun launchMainDelayed(dwell: Long = 900L) {
        // 短停留展示品牌与问候，不拖慢可用性；升级开屏由调用方传入更长停留
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            launchMain()
        }, dwell)
    }

    private fun launchMain() {
        if (launched) return
        launched = true
        // 最新玻璃版布局为正式入口；功能按旧版补齐（真数据+点击）。
        val mainIntent = com.melodyflow.app.glass.WebEntry.homeIntent(this, "splash")
        // 转发 deep link（melodyflow://listen?...），由玻璃首页后续消费
        val original = intent
        if (original?.action == Intent.ACTION_VIEW && original.data != null) {
            mainIntent.action = original.action
            mainIntent.data = original.data
        }
        startActivity(mainIntent)
        // 开屏 → 玻璃主壳：同位换壳，只淡不位移（统一转场入口）
        MfPageTransitions.fade(this)
        finish()
    }
}
