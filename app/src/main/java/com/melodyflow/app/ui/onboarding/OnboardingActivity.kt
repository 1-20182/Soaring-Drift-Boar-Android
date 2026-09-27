package com.melodyflow.app.ui.onboarding

import android.animation.ObjectAnimator
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfPageTransitions
import com.melodyflow.app.databinding.ActivityOnboardingBinding
import com.melodyflow.app.ui.NeteaseLoginActivity
import com.melodyflow.app.ui.QqLoginActivity
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * 首次启动 / 版本更新 4 步引导：欢迎 → 条款 → 个性化 → 登录/跳过。
 * 接在 SplashActivity 之后作为首启闸门；完成后进入玻璃新首页 GlassHomeActivity。
 *
 * 视觉/动效对齐 design-glass 原型与 ONBOARDING-IMPLEMENTATION.md：
 *  - 蓝夜壁纸根 + 6 柔光球体浮动（ObjectAnimator 循环）
 *  - 步间转场（alpha + translateY，弹性），子元素错峰入场
 *  - 尊重系统「移除动画 / 减弱动态」(OnboardingPrefs.isReducedMotion)
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding

    private val STEP_WELCOME = 0
    private val STEP_TERMS = 1
    private val STEP_PROFILE = 2
    private val STEP_LOGIN = 3
    private var currentStep = STEP_WELCOME

    private var selectedGender: String? = null
    private val reducedMotion by lazy { OnboardingPrefs.isReducedMotion(this) }

    // ponytail: 版本显示单一真源 = BuildConfig，避免像历史那样硬编码脱节
    private val versionNameCompat: String
        get() = runCatching { com.melodyflow.app.BuildConfig.VERSION_NAME }.getOrElse { "1.5.0" }

    private val orbAnimators = mutableListOf<ObjectAnimator>()
    private var logoTapCount = 0
    private var logoTapTime = 0L

    // —— 文案（对齐原型）——
    private val WELCOME_FIRST_TITLE = "欢迎来到悠音流"
    private val WELCOME_FIRST_SUB = "一个简单听歌的地方，不用太严肃。"
    private val WELCOME_UPDATE_TITLE = "悠音流更新了"
    private val WELCOME_UPDATE_SUB = "顺手看一眼，新东西都在这。"
    private val RANDOM_START = listOf("走着", "开整", "启动", "冲", "来都来了", "上车", "开听")

    private val RANDOM_NICKS = listOf(
        "宝子", "老铁", "在逃公主", "退堂鼓表演艺术家", "脆皮打工人",
        "精神股东", "干饭人", "尾款人", "人形播放器", "歌单收藏家",
        "网易云病患者", "村口大喇叭", "DJ痿", "神秘听众", "听歌搭子"
    )

    private val GENDER_FEEDBACK = mapOf(
        "male" to "爷们儿好，这首歌送你。",
        "female" to "姐们儿好，今天想听点啥？",
        "nb" to "非二元也好，音乐不分性别。",
        "cat" to "喵。欢迎加入猫科。",
        "boy" to "男娘你好呀，一起听歌～",
        "grandpa" to "俺爷爷好，给您请安了。",
        "mystery" to "保密也好，神秘感拉满。",
        "pass" to "不方便说没关系，咱不勉强。",
        "alien" to "已接收指令：开始播放。哔。",
        "robot" to "你好，人类。正在加载歌单…",
        "dog" to "修勾你好！汪汪汪～",
        "fish" to "锦鲤附体，今年必听好歌。",
        "unicorn" to "神兽降临，赐你一首神曲。",
        "fairy" to "小仙女好，音乐飞起来啦～"
    )

    private val TERMS_TEXTS = listOf(
        "欢迎使用悠音流。我们用聚合的方式，把网易云、QQ 音乐等平台的歌源接到一起，让你少装几个 App。\n\n" +
            "【你能做什么】\n" +
            "· 免费搜索、试听和播放各平台的歌曲；\n" +
            "· 登录后同步收藏与歌单，多设备随时接着听；\n" +
            "· 本地歌曲扫描、歌词、均衡器、睡眠定时等功能全部可用；\n" +
            "· 在设置里随时注销账号或清除本地数据。\n\n" +
            "【我们保证】\n" +
            "· 我们不偷偷上传你的本地文件，也不卖你的听歌记录；\n" +
            "· 我们用聚合方式对接开放音源，本应用不自行存储、传播任何音乐文件；\n" +
            "· 简单听歌，说到做到。\n\n" +
            "使用本应用即表示你同意这些约定。不同意？那你大概也看不到这里——来都来了，一起听首歌吧。",
        "我们非常在意你的隐私，写在这儿，明明白白。\n\n" +
            "【收集什么】\n" +
            "· 功能数据：收藏、播放历史、歌词/均衡器/语音反馈等设置，只保存在你本机；\n" +
            "· 登录凭证：你在设置里主动登录网易云 / QQ 音乐时，我们向对应平台换取播放所需的临时凭证，保存在本机加密存储；\n" +
            "· 个性化昵称 / 性别：由你在欢迎页随手填的彩蛋，仅用于本地问候文案，不会上传或推送给任何第三方。\n\n" +
            "【不做什么】\n" +
            "· 我们不收集你的姓名、手机号、位置、通讯录等任何隐私信息；\n" +
            "· 我们不用你的听歌习惯做广告投喂；\n" +
            "· 我们不把昵称 / 性别 / 听歌记录传给任何第三方。\n\n" +
            "【你可以随时】\n" +
            "· 在设置 → 账号 里清除登录状态；\n" +
            "· 在设置里清除缓存、注销账号、清空本地数据，一次清光。\n\n" +
            "你的数据你做主，我们只在你设备上为你打工。",
        // ponytail(2026-09-12): 更新日志 tab 单一真源 = Changelog.LATEST_RELEASE，禁止引用历史版本常量
        com.melodyflow.app.Changelog.LATEST_RELEASE
    )

    // ponytail: 更新用户跳过服务条款/隐私政策，直接展示更新日志
    private val isUpgradeUser: Boolean by lazy { OnboardingPrefs.previouslyShown(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 分步向导的「返回 = 回退一步」必须走 onBackPressedDispatcher：
        // manifest 的 android:enableOnBackInvokedCallback="true" 会让 API 33+ 框架**绕过**
        // onBackPressed() 覆写，原先的覆写已成死代码（返回键会直接退出引导）。
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = handleBackNavigation()
            }
        )
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 欢迎文案：首启 vs 更新
        val isUpdate = OnboardingPrefs.previouslyShown(this)
        binding.incWelcome.welcomeTitle.text = if (isUpdate) WELCOME_UPDATE_TITLE else WELCOME_FIRST_TITLE
        binding.incWelcome.welcomeSub.text = if (isUpdate) WELCOME_UPDATE_SUB else WELCOME_FIRST_SUB
        binding.incWelcome.welcomeStart.text = RANDOM_START.random()

        setupWelcome()
        setupTerms()
        setupProfile()
        setupLogin()
        updateDots()

        // ponytail: 更新用户跳过欢迎页，直接展示更新日志
        if (isUpdate) {
            currentStep = STEP_TERMS
            stepView(STEP_WELCOME).visibility = View.GONE
            stepView(STEP_TERMS).visibility = View.VISIBLE
            updateDots()
            onEnterStep(STEP_TERMS)
            // 自动选中更新日志标签页
            selectTab(2)
            // 跳过服务条款和隐私政策勾选
            binding.incTerms.termsCheck.isChecked = true
            setTermsNext(true)
        } else {
            // 初始仅欢迎可见（其余 include 在 XML 已 gone）
            binding.incWelcome.welcomeVersion.text = "version $versionNameCompat"
            animateWelcomeEntrance()
            if (!reducedMotion) startOrbs()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!reducedMotion && orbAnimators.isEmpty()) startOrbs()
    }

    override fun onPause() {
        super.onPause()
        stopOrbs()
    }

    // ===================== 步骤切换 =====================
    private fun stepView(step: Int): View = when (step) {
        STEP_WELCOME -> binding.incWelcome.root
        STEP_TERMS -> binding.incTerms.root
        STEP_PROFILE -> binding.incProfile.root
        else -> binding.incLogin.root
    }

    private fun goToStep(target: Int, forward: Boolean) {
        if (target == currentStep) return
        if (reducedMotion) {
            stepView(currentStep).visibility = View.GONE
            val inv = stepView(target)
            inv.visibility = View.VISIBLE
            inv.alpha = 1f
            currentStep = target
            updateDots()
            onEnterStep(target)
            return
        }
        val out = stepView(currentStep)
        val inv = stepView(target)
        val dir = if (forward) 1 else -1
        out.animate().alpha(0f).translationY((-50 * dir).toFloat()).setDuration(LgaMotion.DUR_MEDIUM)
            .setInterpolator(LgaMotion.accelerate(this))
            .withEndAction {
                out.visibility = View.GONE
                out.alpha = 1f
                out.translationY = 0f
                inv.visibility = View.VISIBLE
                enterStepContent(inv, forward)
                currentStep = target
                updateDots()
                onEnterStep(target)
            }.start()
    }

    /** 子元素错峰入场（透明 + 轻微上移） */
    private fun enterStepContent(view: View, forward: Boolean) {
        view.alpha = 1f
        view.translationY = 0f
        if (reducedMotion) return
        val dir = if (forward) 1 else -1
        val grp = view as? android.view.ViewGroup ?: return
        for (i in 0 until grp.childCount) {
            val c = grp.getChildAt(i)
            c.alpha = 0f
            c.translationY = (24 * dir).toFloat()
            c.animate().alpha(1f).translationY(0f)
                .setStartDelay(LgaMotion.stagger(i, step = 55L))
                .setDuration(LgaMotion.DUR_MEDIUM)
                .setInterpolator(LgaMotion.decelerate(this))
                .start()
        }
    }

    /** 欢迎步入场：Logo 缩放弹入 + 常驻轻浮，标题/副标题/按钮依次上浮淡入 */
    private fun animateWelcomeEntrance() {
        if (reducedMotion) return

        val logo = binding.incWelcome.welcomeLogoWrap
        logo.alpha = 0f
        logo.scaleX = 0.7f
        logo.scaleY = 0.7f
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(LgaMotion.DUR_SLOW).setInterpolator(LgaMotion.springBouncy(this)).start()
        // 常驻轻柔浮动（上下起伏，营造呼吸感）—— L4 循环层，只把节拍与曲线并入统一令牌
        logo.animate().translationY(-8f).setDuration(LgaMotion.DUR_LOOP_BOB).setInterpolator(LgaMotion.standard(this)).setStartDelay(750)
            .withEndAction {
                logo.animate().translationY(0f).setDuration(LgaMotion.DUR_LOOP_BOB).setInterpolator(LgaMotion.standard(this)).start()
            }.start()

        val elems = listOf(
            binding.incWelcome.welcomeTitle,
            binding.incWelcome.welcomeSub,
            binding.incWelcome.welcomeStart,
            binding.incWelcome.welcomeSkip
        )
        elems.forEachIndexed { i, v ->
            v.alpha = 0f
            v.translationY = 26f
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay((220L + i * 90L))
                .setDuration(LgaMotion.DUR_SLOW)
                .setInterpolator(LgaMotion.standard(this))
                .start()
        }

        binding.incWelcome.welcomeVersion.alpha = 0f
        binding.incWelcome.welcomeVersion.animate().alpha(1f).setStartDelay(700)
            .setDuration(LgaMotion.DUR_SLOW).setInterpolator(LgaMotion.standard(this)).start()
    }

    private fun onEnterStep(step: Int) {
        if (step == STEP_TERMS) {
            selectTab(0)
            // ponytail: 更新用户免勾选，按钮始终可用
            if (isUpgradeUser) {
                setTermsNext(true)
            } else {
                setTermsNext(binding.incTerms.termsCheck.isChecked)
            }
        }
    }

    private fun updateDots() {
        val dots = listOf(binding.dot0, binding.dot1, binding.dot2, binding.dot3)
        dots.forEachIndexed { i, d ->
            val active = i == currentStep
            d.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (active) getColor(R.color.mf_primary) else getColor(R.color.mf_outline_variant)
            )
            d.scaleX = if (active) 1.5f else 1f
            d.scaleY = if (active) 1.5f else 1f
        }
    }

    // ===================== 步① 欢迎 =====================
    private fun setupWelcome() {
        binding.incWelcome.welcomeStart.setOnClickListener {
            goToStep(STEP_TERMS, true)
        }
        binding.incWelcome.welcomeSkip.setOnClickListener {
            finishOnboarding()
        }
        // Logo 连点 3 次彩蛋
        binding.incWelcome.welcomeLogoWrap.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - logoTapTime > 1200) logoTapCount = 0
            logoTapTime = now
            logoTapCount++
            // 连点 nudge：0.08s 微旋（DUR_INSTANT 档，纯触感 < 视觉）
            it.animate().rotationBy(8f).setDuration(LgaMotion.DUR_INSTANT).withEndAction {
                it.animate().rotationBy(-8f).setDuration(LgaMotion.DUR_INSTANT).start()
            }.start()
            if (logoTapCount >= 3) {
                logoTapCount = 0
                Toast.makeText(this, "你发现啦！🎉 机密：开发小哥也爱听歌", Toast.LENGTH_SHORT).show()
            }
        }
        // 版本号彩蛋
        binding.incWelcome.welcomeVersion.setOnClickListener {
            Toast.makeText(this, "内部代号：粉红泡泡 🫧", Toast.LENGTH_SHORT).show()
        }
    }

    // ===================== 步② 条款 =====================
    private fun setupTerms() {
        val tabs = listOf(
            binding.incTerms.termsTab0 to 0,
            binding.incTerms.termsTab1 to 1,
            binding.incTerms.termsTab2 to 2
        )
        tabs.forEach { (tv, idx) -> tv.setOnClickListener { selectTab(idx) } }

        // ponytail: 更新用户只显示更新日志 tab，隐藏服务条款/隐私政策
        if (isUpgradeUser) {
            binding.incTerms.termsTitle.text = "更新内容"
            binding.incTerms.termsTab0.visibility = View.GONE
            binding.incTerms.termsTab1.visibility = View.GONE
            binding.incTerms.termsAgree.visibility = View.GONE
            // 没有返回按钮，直接下一步
            binding.incTerms.termsBack.visibility = View.GONE
        }

        binding.incTerms.termsCheck.setOnCheckedChangeListener { _, checked ->
            setTermsNext(checked)
        }
        binding.incTerms.termsAgree.setOnClickListener {
            binding.incTerms.termsCheck.isChecked = !binding.incTerms.termsCheck.isChecked
        }
        binding.incTerms.termsBack.setOnClickListener { goToStep(STEP_WELCOME, false) }
        binding.incTerms.termsNext.setOnClickListener {
            // ponytail: 更新用户免勾选，直接进个性化步骤
            if (isUpgradeUser || binding.incTerms.termsCheck.isChecked) goToStep(STEP_PROFILE, true)
        }
    }

    private fun selectTab(i: Int) {
        val tabs = listOf(binding.incTerms.termsTab0, binding.incTerms.termsTab1, binding.incTerms.termsTab2)
        tabs.forEachIndexed { idx, t ->
            if (idx == i) {
                t.background = getDrawable(R.drawable.ob_tab_selected)
                t.setTextColor(getColor(R.color.mf_primary))
            } else {
                t.background = null
                t.setTextColor(getColor(R.color.mf_text_3))
            }
        }
        binding.incTerms.termsContent.text = TERMS_TEXTS[i]
    }

    private fun setTermsNext(checked: Boolean) {
        val btn = binding.incTerms.termsNext
        if (checked) {
            btn.background = getDrawable(R.drawable.ob_btn_primary)
            btn.setTextColor(Color.WHITE)
            btn.text = "✓ 下一步 →"
            if (!reducedMotion) {
                // 解锁脉冲：物理弹簧链（峰值 1.045 → 自动回 1.0），连点可中断
                LgaMotion.punch(btn, peak = 1.045f)
            }
        } else {
            btn.background = getDrawable(R.drawable.ob_btn_next_locked)
            btn.setTextColor(getColor(R.color.mf_text_3))
            btn.text = "🔒 先勾一下"
        }
    }

    // ===================== 步③ 个性化 =====================
    private fun setupProfile() {
        binding.incProfile.profileDice.setOnClickListener {
            val n = RANDOM_NICKS.random()
            binding.incProfile.profileNick.setText(n)
            it.animate().rotationBy(360f).setDuration(LgaMotion.DUR_SLOW).start()
        }
        // 性别 chip
        val grp = binding.incProfile.profileChips
        for (ri in 0 until grp.childCount) {
            val row = grp.getChildAt(ri) as? android.view.ViewGroup ?: continue
            for (ci in 0 until row.childCount) {
                val c = row.getChildAt(ci)
                if (c.tag?.toString() == "__spacer") continue
                c.setOnClickListener { onChipClick(c) }
            }
        }
        binding.incProfile.profileBack.setOnClickListener { goToStep(STEP_TERMS, false) }
        binding.incProfile.profileNext.setOnClickListener { goToStep(STEP_LOGIN, true) }

        // ponytail: 更新用户预填已保存的昵称和性别，无需重新输入
        OnboardingPrefs.getNickname(this)?.let { nick ->
            binding.incProfile.profileNick.setText(nick)
            binding.incProfile.profileNick.setSelection(nick.length)
        }
        OnboardingPrefs.getGender(this)?.let { gender ->
            val grp = binding.incProfile.profileChips
            for (ri in 0 until grp.childCount) {
                val row = grp.getChildAt(ri) as? android.view.ViewGroup ?: continue
                for (ci in 0 until row.childCount) {
                    val c = row.getChildAt(ci)
                    if (c.tag == gender) {
                        onChipClick(c)
                        break
                    }
                }
            }
        }
    }

    private fun onChipClick(v: View) {
        val tag = v.tag?.toString() ?: return
        val grp = binding.incProfile.profileChips
        // 重置全部
        for (ri in 0 until grp.childCount) {
            val row = grp.getChildAt(ri) as? android.view.ViewGroup ?: continue
            for (ci in 0 until row.childCount) {
                val c = row.getChildAt(ci)
                if (c.tag?.toString() == "__spacer") continue
                c.background = getDrawable(R.drawable.bg_ob_glass)
                (c as TextView).setTextColor(getColor(R.color.mf_text_2))
            }
        }
        if (selectedGender == tag) {
            selectedGender = null
            return
        }
        selectedGender = tag
        v.background = getDrawable(R.drawable.ob_chip_sel)
        (v as TextView).setTextColor(getColor(R.color.mf_primary))
        if (!reducedMotion) {
            // 选中脉冲：物理弹簧链（峰值 1.06 → 自动回 1.0）
            LgaMotion.punch(v, peak = 1.06f)
        }
        GENDER_FEEDBACK[tag]?.let { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
    }

    // ===================== 步④ 登录 =====================
    private fun setupLogin() {
        binding.incLogin.loginCardNetease.setOnClickListener {
            Toast.makeText(this, "正在打开网易云登录…", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, NeteaseLoginActivity::class.java))
        }
        binding.incLogin.loginCardQq.setOnClickListener {
            Toast.makeText(this, "正在打开 QQ 音乐登录…", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, QqLoginActivity::class.java))
        }
        binding.incLogin.loginCardPhone.setOnClickListener {
            Toast.makeText(this, "手机号登录即将上线，先跳过也能听～", Toast.LENGTH_SHORT).show()
        }
        binding.incLogin.loginBack.setOnClickListener { goToStep(STEP_PROFILE, false) }
        binding.incLogin.loginSkip.setOnClickListener { finishOnboarding() }
    }

    // ===================== 完成 =====================
    private fun finishOnboarding() {
        val nick = binding.incProfile.profileNick.text?.toString()?.trim()
        OnboardingPrefs.markCompleted(this, nick, selectedGender)
        // ponytail(2026-09-12)：完成引导后集中申请基础权限（通知 + 音频库），再进主壳
        requestEssentialPermissionsThenEnter()
    }

    /**
     * 首启集中权限申请（用户反馈：初次启动什么权限都不弹）。
     * 只申请两类「基础设施」权限：通知（Android 13+ 播放器常驻通知/歌词悬浮通知必需，
     * 此前从未申请）与音频库读取（本地扫描/下载/缓存）。录音与悬浮窗属敏感权限，
     * 保持功能点用时申请。无论用户允许与否都进主壳，绝不阻塞启动。
     */
    private val permLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { requestAllFilesAccessThenEnter() }

    /**
     * ponytail(2026-09-13)：Android 11+ 补「所有文件访问」(MANAGE_EXTERNAL_STORAGE) 引导。
     * 缓存（悠音流/cache）与备份（悠音流/悠音流备份）都落在外置公共目录，
     * 无此权限时 CacheManager 写盘全部静默失败 → 缓存占用恒 0、备份文件写不出
     * （用户反馈「缓存显示不是真实的」的根因）。此权限只能跳系统设置页授予，
     * 弹说明框后跳转，用户取消也不阻塞进主壳。
     */
    private val allFilesLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { enterMain() }

    private fun requestAllFilesAccessThenEnter() {
        if (android.os.Build.VERSION.SDK_INT >= 30 &&
            !android.os.Environment.isExternalStorageManager()) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("开启文件访问")
                .setMessage("缓存歌曲、封面歌词与本地备份都保存在设备的「悠音流」文件夹，需要「所有文件访问」权限。\n\n下一页请点击开关允许，然后返回。")
                .setPositiveButton("去开启") { _, _ ->
                    val i = Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    i.data = android.net.Uri.parse("package:$packageName")
                    runCatching { allFilesLauncher.launch(i) }
                        .onFailure { enterMain() }  // 个别 ROM 无此页面时直接进主壳
                }
                .setNegativeButton("暂不") { _, _ -> enterMain() }
                .setOnCancelListener { enterMain() }
                .show()
        } else {
            enterMain()
        }
    }

    private fun requestEssentialPermissionsThenEnter() {
        val needed = mutableListOf<String>()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            needed.add(android.Manifest.permission.POST_NOTIFICATIONS)
            needed.add(android.Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            needed.add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val toAsk = needed.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(this, it) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (toAsk.isEmpty()) enterMain() else permLauncher.launch(toAsk.toTypedArray())
    }

    private fun enterMain() {
        // V25：玻璃新 UI 定稿后，引导完成进 GlassHomeActivity（原 MainActivity 老壳已非主入口）
        val i = Intent(this, com.melodyflow.app.glass.GlassHomeActivity::class.java)
        i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(i)
        finish()
        // 引导 → 玻璃主壳：同位换壳，只淡不位移（统一转场入口）
        MfPageTransitions.fade(this)
    }

    // ponytail: 分步向导——返回按步骤回退，全接管无默认返回。
    // ⚠️ 不要改回覆写 onBackPressed()（enableOnBackInvokedCallback=true 会让框架绕过它）；
    // 注册见 onCreate 的 onBackPressedDispatcher.addCallback。
    private fun handleBackNavigation() {
        when (currentStep) {
            STEP_WELCOME -> finishOnboarding()
            STEP_TERMS -> goToStep(STEP_WELCOME, false)
            STEP_PROFILE -> goToStep(STEP_TERMS, false)
            STEP_LOGIN -> goToStep(STEP_PROFILE, false)
        }
    }

    // ===================== 球体浮动 =====================
    private fun startOrbs() {
        val orbs = listOf(
            binding.orb1, binding.orb2, binding.orb3,
            binding.orb4, binding.orb5, binding.orb6
        )
        orbs.forEachIndexed { i, orb ->
            val amp = (20 + i * 6).toFloat()
            val dur = 4000L + i * 700
            val a = ObjectAnimator.ofFloat(orb, "translationY", 0f, -amp).apply {
                duration = dur
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                interpolator = LgaMotion.standard(this@OnboardingActivity)
                start()
            }
            orbAnimators.add(a)
            if (i % 2 == 0) {
                val a2 = ObjectAnimator.ofFloat(orb, "translationX", 0f, (12 + i * 3).toFloat()).apply {
                    duration = dur + 500
                    repeatCount = ObjectAnimator.INFINITE
                    repeatMode = ObjectAnimator.REVERSE
                    interpolator = LgaMotion.standard(this@OnboardingActivity)
                    start()
                }
                orbAnimators.add(a2)
            }
        }
    }

    private fun stopOrbs() {
        orbAnimators.forEach { it.cancel() }
        orbAnimators.clear()
    }
}
