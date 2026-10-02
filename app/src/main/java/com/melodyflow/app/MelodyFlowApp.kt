package com.melodyflow.app

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import android.widget.Toast
import com.google.android.material.color.DynamicColors
import com.melodyflow.app.data.CacheManager
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.glass.GlassBackdropCache
import com.melodyflow.app.glass.liquid.DeviceCapability
import com.melodyflow.app.model.UnplayableSongsHolder
import com.melodyflow.app.util.FontManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

class MelodyFlowApp : Application() {

    // ponytail: 受管 scope 替代 GlobalScope——Application 级生命周期，SupervisorJob 隔离子协程异常
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Application 级协程 scope，用于 Activity 销毁后仍需完成的操作（如自动备份） */
    fun appCoroutineScope(): CoroutineScope = appScope

    val repository by lazy { MusicRepository.getInstance(this) }
    val cacheManager by lazy { CacheManager.getInstance(this) }
    /** ponytail: 自定义歌单仓库——playlists/playlist_songs 封闭 DAO 封装，独立于播放解析层 */
    val customPlaylistRepository by lazy {
        com.melodyflow.app.data.CustomPlaylistRepository(
            com.melodyflow.app.db.MusicDatabase.getInstance(this)
        )
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // v19 玻璃体系冷启动优化：后台预热背景两件套，glass 首页首帧即可透明。
        // SplashActivity 展示期间即可完成，避免首帧纯色 fallback 闪烁。
        //
        // ⚠️ 背景源必须与主页 / 老层页面**完全同源**：GlassBackdropCache 的缓存 key 用
        // `System.identityHashCode(source)` 区分不同背景源。2026-09-28 起「默认壁纸」
        // （蓝夜钢琴 jpg）已退役，默认背景 = `source = null` 的**极浅冷白渐变**，
        // 因此这里也传 null —— 三处 key 一致（identity 均为 null）→ 首帧直接命中缓存。
        GlassBackdropCache.preload(this, appScope, source = null, vibrant = false)
        // 资料库计数预热：收藏 / 历史两个 COUNT。原先由资料库页自己查（且以 0 为初始值），
        // 冷启动进页必先看到「0 首」再跳成真实值。这里提前到 Splash 展示期算好。
        com.melodyflow.app.data.LibraryStatsCache.prewarm(this, appScope)
        // ponytail: 液态玻璃设备能力分级——**必须在 Compose 树挂载之前**算好。
        // 延迟到 Composable 里再判断会让子节点先按高端路径进入合成、随后降级，
        // 白白多一次离屏图层的分配与回收。这里算一次，进程内只读缓存。
        DeviceCapability.init(this)
        // 主线程：仅保留轻量且 UI 强依赖的初始化，绝不阻塞首帧
        // 全局字体注入（设置 → 外观 → 字体）：工厂 + 视图树遍历双保险，覆盖所有 Activity/Fragment/列表项
        FontManager.init(this)
        // ⑥ 无条件强制本进程动画时长缩放=1 —— 让动画在「系统移除动画」的设备上也能播。
        // 根因：Android 框架层按 ANIMATOR_DURATION_SCALE 把所有 ValueAnimator/ObjectAnimator 的时长乘到 0；
        // 一旦该值为 0，转场 / 共享元素 / 手写补间 / 按压弹簧全部瞬发，
        // 用户观感就是「整个 App 没有任何动效」——与动画代码质量无关。
        //
        // 历史写法是 `if (animScale != 0f) 才强制`（尊重系统开关）——那等于把「动画总闸」交给设备，
        // 系统一关就全站无动画。产品定调（2026-09-25 用户明确要求「要能感觉到动画」）：
        // 动画质量是本 App 的核心体验，**不再让设备设置决定有无动画**，始终强制为 1。
        // 无障碍仍保留：App 内「我的 → 减少动效」(pref_reduced_motion) 由 LgaMotion 自行跳过动画。
        // setDurationScale 属隐藏 API，用反射调用；失败则降级并打日志（见 forceAnimatorDurationScaleOne）。
        val sysAnimScale = try {
            android.provider.Settings.Global.getFloat(
                contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
            )
        } catch (_: Exception) { 1f }
        Log.i(TAG, "系统动画缩放=$sysAnimScale；无论其值，本进程强制为 1 以保证动画可见")
        forceAnimatorDurationScaleOne()
        // 强制浅色红线（用户拍板 2026-09-03：不启用暗色玻璃变体，MODE_NIGHT_NO 恒成立）。
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        // v13 品牌色红线：禁用 Material You 动态取色——壁纸色会顶掉 colorPrimary（滑块/开关
        // 变壁纸藏蓝，违背品牌紫 #6C4AB6 定稿）。品牌色必须全站稳定。
        // DynamicColors.applyToActivitiesIfAvailable(this)
        // Install crash handler as last resort
        installCrashHandler()
        Log.i(TAG, "MelodyFlow 主线程初始化完成，重活转入 IO 异步")

        // PERF: 冷启动优化——DB 预热 / 三端鉴权 / 设备ID / 不可播放清理 / 插件注册 / 缓存校验 / 特殊日期
        // 全部 IO 安全（SharedPreferences / 磁盘 / 网络），下沉到 appScope(Dispatchers.IO)，
        // 不阻塞 Splash→MainActivity 首帧。SupervisorJob 隔离子任务异常，单点失败不拖垮其余。
        appScope.launch { initHeavyWork() }

        // ponytail(2026-09-27)：自动备份**独立于 initHeavyWork** 启动。
        // 根因：initHeavyWork 内 9 步串行裸调用，任一步抛异常即中断后续 —— 备份原本排在链路中部，
        // 前面任何一步失败它就永不执行；而 appScope 是 SupervisorJob，子协程异常会被
        // installCrashHandler 当「子线程异常已吞掉」静默处理，排查线索几乎为零。
        // 备份是用户数据的最后一道保险，不能挂在别人的异常半径里，故单独 launch。
        appScope.launch {
            com.melodyflow.app.data.BackupManager.getInstance(this@MelodyFlowApp).autoBackup()
        }
    }

    /**
     * PERF: 冷启动重活集合。从主线程移出，避免首帧被 DB 打开 / 鉴权 / 插件注册同步阻塞。
     * 这些初始化与首屏渲染无强同步依赖（SplashActivity 直接 launchMain，不等待），
     * 后台完成即生效；UI 首次访问 repository 时若已预热则零成本，否则 lazy 兜底。
     *
     * ⚠️ 2026-09-27：本函数内每一步都必须经 [safeInitStep] 包裹。
     * appScope 是 SupervisorJob，但它只隔离 `launch` 出去的**子协程**，
     * **不隔离函数体内的串行调用** —— 原先 9 步裸调用中任一步抛异常，都会让排在后面的步骤
     * （含末位的桌面图标重断言）集体消失，而异常又被 installCrashHandler 当
     * 「子线程异常已吞掉」处理，排查时几乎无痕。这是「启动自动备份一次都没触发过」的成因之一。
     */
    private fun initHeavyWork() {
        Log.i(TAG, "版本: ${BuildConfig.VERSION_NAME ?: "unknown"}")
        // Initialize repository (triggers lazy init) —— 放在 IO 预热 DB 打开
        try {
            repository
            Log.i(TAG, "MusicRepository 初始化完成")
        } catch (e: Exception) {
            Log.e(TAG, "MusicRepository 初始化失败", e)
            // ponytail: 不再 re-throw，让应用继续启动（后续按需重试 lazy init）
        }

        // Initialize NetEase / QQ / KuGou auth managers + provider
        safeInitStep("NeteaseAuthManager") { NeteaseAuthManager.init(this) }
        safeInitStep("QqAuthManager") { QqAuthManager.init(this) }
        safeInitStep("KuGouApi") { com.melodyflow.app.data.KuGouApi.init(this) }
        safeInitStep("MelodyFlowAppProvider") { com.melodyflow.app.util.MelodyFlowAppProvider.init(this) }
        Log.i(TAG, "Auth managers 初始化完成")

        // ponytail: 启动时自动刷新网易云 Cookie——163api 的 MUSIC_U 有时效性，
        // POST 接口（创建歌单等）过期后返回 code=301，需用保存的凭据重新登录
        safeInitStep("refreshNeteaseCookie") { refreshNeteaseCookieIfNeeded() }

        // Initialize Qishui device ID
        safeInitStep("QishuiDeviceId") { repository.initQishuiDeviceId(this) }

        // Initialize unplayable songs holder - CLEAR ALL previously saved unplayable songs
        safeInitStep("UnplayableSongsHolder") {
            UnplayableSongsHolder.clear()
            UnplayableSongsHolder.init(this)
            Log.i(TAG, "UnplayableSongsHolder 初始化完成，所有不可播放记录已清除")
        }

        // 插件化：注册内置音源插件（只增不改，走 PluginRegistry）
        safeInitStep("PluginManager") { com.melodyflow.app.plugin.PluginManager.init(this) }

        // ponytail: 启动时异步校验缓存一致性——清扫 ghost entry + 孤立文件
        appScope.launch { cacheManager.verifyCacheConsistency() }

        // 注意：自动备份**已从此处移出**（2026-09-27）。它曾排在链路中部，前面任何一步抛异常
        // 都会把它连带阻断；现改为在 onCreate 中独立 launch，不再挂在别人的异常半径里。

        // ponytail: 特殊日期管理器初始化（生日/纪念日祝福系统）
        safeInitStep("SpecialDateManager") { com.melodyflow.app.data.SpecialDateManager.init(this) }

        // V24 彩蛋：启动时重断言桌面图标三选一（2026-09-26）。覆盖安装后系统保留各组件
        // 用户启停状态，旧版本可能残留「两个 enabled LAUNCHER」→ 桌面双图标；此处按
        // 已激活彩蛋模式归一（仅操作 alias，开销为 3 次 PM 调用，不触发进程重启）。
        safeInitStep("EggModeLauncherIcon") {
            com.melodyflow.app.util.EggModeManager.applyLauncherIcon(
                this, com.melodyflow.app.util.EggModeManager.getActive(this)
            )
        }

        Log.i(TAG, "MelodyFlow 异步初始化完成")
    }

    /**
     * 初始化单步守卫：某一步失败只记日志并跳过，绝不阻断后续步骤。
     * 见 [initHeavyWork] 头部说明——SupervisorJob 不隔离函数体内的串行调用，
     * 故这里需要显式的一步一护栏。
     */
    private fun safeInitStep(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "初始化步骤失败[$name]，已跳过以保护后续步骤", e)
        }
    }

    /** 强制本进程动画时长缩放=1，绕过系统「移除动画」(ANIMATOR_DURATION_SCALE=0)。
     *  setDurationScale 是隐藏 API，用反射调用；同时尝试 getMethod/getDeclaredMethod 两种取法，
     *  并回读 getDurationScale 确认生效。失败时降级为不强制（系统若开了移除动画则该设备无动画）。 */
    private fun forceAnimatorDurationScaleOne() {
        try {
            val clazz = android.animation.ValueAnimator::class.java
            val m = try {
                clazz.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
            } catch (_: NoSuchMethodException) {
                clazz.getMethod("setDurationScale", Float::class.javaPrimitiveType)
            }
            m.isAccessible = true
            m.invoke(null, 1f)
            val cur = try {
                val gm = clazz.getDeclaredMethod("getDurationScale")
                gm.isAccessible = true
                gm.invoke(null) as? Float
            } catch (_: Exception) { null }
            Log.i(TAG, "已强制本进程动画时长缩放=1（当前生效值=${cur}）")
        } catch (e: Exception) {
            Log.w(TAG, "强制动画时长缩放失败（隐藏 API 限制?）: ${e.message}")
        }
    }

    /**
     * ponytail: 启动时用保存的凭据刷新网易云 Cookie（异步，不阻塞启动）。
     * 同步逻辑使用 refreshNeteaseCookieSync() 等待完成后再操作。
     */
    private fun refreshNeteaseCookieIfNeeded() {
        if (!NeteaseAuthManager.isLoggedIn()) return
        if (!NeteaseAuthManager.hasSavedCredentials()) {
            Log.d(TAG, "No saved phone credentials, skipping cookie refresh")
            return
        }
        appScope.launch {
            refreshNeteaseCookieSync()
        }
    }

    private fun installCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e(TAG, "未捕获异常 [${thread.name}]", throwable)

            // ponytail: 主线程异常绝不能吞掉——异常发生时主线程 Looper/LooperMessage 状态可能已坏
            //（如 Canvas too large 会破坏绘制栈），只 finish 不调 defaultHandler 会让主线程"逃逸"到
            // destroy-JavaVM 时死锁，进程僵尸化。正确做法：Toast 提示后必须把异常交给 defaultHandler，
            // 让系统干净退出并重启进程，避免僵尸 ANR。子线程异常则尽量吞掉让应用继续运行。
            if (thread == Looper.getMainLooper().thread) {
                val appRef = WeakReference(this)
                try {
                    Toast.makeText(appRef.get(), "程序发生异常，即将重启", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    // Ignore——Toast 失败不影响崩溃重启
                }
                defaultHandler?.uncaughtException(thread, throwable)
            } else {
                // 子线程异常：记录日志，不杀进程（子线程异常通常不影响 UI）
                Log.w(TAG, "子线程异常已吞掉，应用继续运行", throwable)
            }
        }
    }

    // ponytail: 跟踪当前前台 Activity，供崩溃处理器 finish
    @Volatile
    private var currentActivity: WeakReference<android.app.Activity>? = null

    fun onActivityResumed(activity: android.app.Activity) {
        currentActivity = WeakReference(activity)
    }

    fun onActivityPaused(activity: android.app.Activity) {
        if (currentActivity?.get() == activity) {
            currentActivity = null
        }
    }

    companion object {
        private const val TAG = "MelodyFlow"

        @Volatile
        private var instance: MelodyFlowApp? = null

        fun getInstance(): MelodyFlowApp {
            return instance ?: throw IllegalStateException("MelodyFlowApp 未初始化")
        }

        fun getInstance(context: Context): MelodyFlowApp {
            return context.applicationContext as? MelodyFlowApp
                ?: instance
                ?: throw IllegalStateException("MelodyFlowApp 未初始化")
        }

        /**
         * ponytail: 同步刷新网易云 Cookie — 供 FavoriteSyncManager 在同步前调用，
         * 确保刷新完成后再执行 POST 操作。
         * 返回 true 表示 Cookie 有效（刷新成功或无需刷新）。
         */
        suspend fun refreshNeteaseCookieSync(): Boolean = withContext(Dispatchers.IO) {
            if (!NeteaseAuthManager.isLoggedIn()) return@withContext false
            if (!NeteaseAuthManager.hasSavedCredentials()) {
                // ponytail: QR/Cookie 登录无凭据，无法自动刷新
                // 用 getUserAccount 验证 Cookie 有效性——注意 GET 接口比 POST 宽容，
                // 可能出现 GET 通过但 POST 失败的情况，但这是唯一能做的检查
                val repo = MusicRepository.getInstance(
                    com.melodyflow.app.util.MelodyFlowAppProvider.context ?: return@withContext false
                )
                val uid = repo.getNeteaseUid()
                if (uid != null) {
                    Log.d(TAG, "QR/Cookie login: cookie appears valid (uid=$uid)")
                    return@withContext true
                }
                Log.w(TAG, "QR/Cookie login: cookie expired, need re-login")
                return@withContext false
            }
            try {
                val phone = NeteaseAuthManager.getSavedPhone()
                val passwordMd5 = NeteaseAuthManager.getSavedPasswordMd5()
                Log.i(TAG, "Refreshing Netease cookie before sync")
                val repo = MusicRepository.getInstance(
                    com.melodyflow.app.util.MelodyFlowAppProvider.context ?: return@withContext false
                )
                val result = repo.loginByPhoneWithMd5(phone, passwordMd5)
                val gson = com.google.gson.Gson()
                val body = result.trimStart('\uFEFF', '\uFFFD', ' ')
                val json = gson.fromJson(body, com.google.gson.JsonObject::class.java)
                val code = json?.get("code")?.asInt ?: -1
                if (code == 200) {
                    val cookie = json.get("cookie")?.asString ?: ""
                    val account = json.getAsJsonObject("account")
                    val profile = json.getAsJsonObject("profile")
                    val newUid = account?.get("id")?.asLong ?: profile?.get("userId")?.asLong ?: 0L
                    val nickname = profile?.get("nickname")?.asString ?: "网易云音乐用户"
                    val avatar = profile?.get("avatarUrl")?.asString ?: ""
                    NeteaseAuthManager.saveLogin(cookie, newUid, nickname, avatar, "phone")
                    Log.i(TAG, "Netease cookie refreshed successfully: uid=$newUid")
                    true
                } else {
                    Log.w(TAG, "Netease cookie refresh failed: code=$code")
                    false
                }
            } catch (e: Exception) {
                Log.w(TAG, "Netease cookie refresh error: ${e.message}")
                false
            }
        }
    }
}
