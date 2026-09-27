package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfPageTransitions
import com.melodyflow.app.glass.GlassHomeActivity
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/**
 * v13 欢迎开屏（用户要求：开屏问候与首页打招呼文案**同池同时段联动**）。
 *
 *  - 蓝夜壁纸底（bg_default_night，centerCrop 适配横竖屏）
 *  - 居中品牌 + 时段问候（与 HomeFragmentV3 同一 16 条 C1 文案池、同一时段算法——
 *    同一分钟内启动，开屏与首页问候必然一致）
 *  - 版本更新公告（Changelog.SPLASH_ANNOUNCEMENT_*，按日期窗口显示）
 *  - 短暂停留后进主壳；后台恢复（isTaskRoot=false）直接让位
 */
class SplashActivity : AppCompatActivity() {

    private var launched = false

    /** C1 问候文案池（与 HomeFragmentV3 完全同源；修改需两处同步） */
    private val greetPool: List<String> = listOf(
        "早安，新的一天从旋律开始", "清晨的第一首歌，留给温柔", "朝阳正好，戴上耳机出发", "晨光里的你，值得好音乐",
        "午安，用一首歌给下午充电", "午后慢时光，听点轻盈的", "三点钟的困意，交给节奏", "忙碌间隙，让旋律松口气",
        "晚好，今天的歌单为你留着", "傍晚的风，配一首老歌刚好", "下班路上，让音乐陪你", "黄昏时分，听点治愈系",
        "夜深了，给耳朵一点安静", "睡前最后一首，轻一点", "星河低语，晚安曲已就绪", "深夜独处，让旋律接住情绪",
    )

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

        // V25 双开屏恢复：
        // ① 新用户 / 版本更新（OnboardingPrefs.shouldShow）→ 开屏后进 OnboardingActivity（新用户/升级引导）
        // ② 老用户升级（versionCode 变化）→ 开屏底部注入更新日志卡片（升级开屏）
        // ③ 普通启动 → 原开屏
        val prefs = getSharedPreferences("splash_version", MODE_PRIVATE)
        val lastSeenCode = prefs.getInt("last_version_code", 0)
        val isUpgrade = lastSeenCode in 1 until com.melodyflow.app.BuildConfig.VERSION_CODE
        // shouldShow 会消费「重新显示」标志，须与 OnboardingActivity 完成标记同一真源
        val showOnboarding = runCatching {
            com.melodyflow.app.ui.onboarding.OnboardingPrefs.shouldShow(this)
        }.getOrDefault(false)

        setContentView(buildSplashView(isUpgrade))
        prefs.edit().putInt("last_version_code", com.melodyflow.app.BuildConfig.VERSION_CODE).apply()

        if (showOnboarding) {
            // 新用户：开屏短暂停留后进新手引导，引导完成再进主壳
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (launched) return@postDelayed
                launched = true
                try {
                    startActivity(android.content.Intent(this, com.melodyflow.app.ui.onboarding.OnboardingActivity::class.java))
                    // 开屏 → 引导：同位换壳，只淡不位移（统一转场入口）
                    MfPageTransitions.fade(this)
                } catch (e: Exception) {
                    android.widget.Toast.makeText(this, "引导启动失败: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                    launchMain()
                }
                finish()
            }, 900L)
        } else {
            // 升级开屏（更新日志卡片可见）时延长停留到 4.5s，保证日志可读完；普通启动仍 900ms
            launchMainDelayed(if (isUpgrade) 4500L else 900L)
        }
    }

    /** 升级开屏：versionCode 变化后首启在开屏底部展示最新版本更新日志 */
    private fun buildSplashView(showChangelog: Boolean): android.view.View {
        val dp = resources.displayMetrics.density
        val root = android.widget.FrameLayout(this).apply {
            background = getDrawable(R.drawable.bg_app_gradient)
        }
        // 铺满真实蓝夜壁纸，centerCrop 同时适配横竖屏
        val bg = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.bg_default_night)
        }
        root.addView(bg, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT
        ))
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
            setShadowLayer(8f, 0f, 2f, android.graphics.Color.argb(36, 61, 46, 102))
        }, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (12 * dp).toInt() })

        // 时段问候（与首页同池同时段——开屏与首页文案联动）
        val cal = java.util.Calendar.getInstance()
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val slot = when {
            hour in 5..10 -> 0
            hour in 11..16 -> 1
            hour in 17..21 -> 2
            else -> 3
        }
        val idx = slot * 4 + (cal.get(java.util.Calendar.MINUTE) / 15 % 4)
        val line0 = greetPool[idx.coerceIn(0, greetPool.lastIndex)]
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
                    colors = intArrayOf(
                        android.graphics.Color.argb(112, 255, 255, 255),
                        android.graphics.Color.argb(58, 255, 255, 255)
                    )
                    cornerRadius = 24 * dp
                    setStroke(
                        (1.2f * dp).toInt().coerceAtLeast(1),
                        android.graphics.Color.argb(150, 255, 255, 255)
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
            val cal = java.util.Calendar.getInstance()
            // ponytail(2026-09-12): Calendar.MONTH 为 0 基（9 月=8），原写法 md=812 永远落不进 828..920 窗口
            val md = (cal.get(java.util.Calendar.MONTH) + 1) * 100 + cal.get(java.util.Calendar.DAY_OF_MONTH)
            val after = com.melodyflow.app.Changelog.SPLASH_ANNOUNCEMENT_AFTER
            val before = com.melodyflow.app.Changelog.SPLASH_ANNOUNCEMENT_BEFORE
            if (after.isBlank() && before.isBlank()) "" else if (md in 828..908) after else if (md in 909..920) before else ""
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
        val mainIntent = Intent(this, GlassHomeActivity::class.java)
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
