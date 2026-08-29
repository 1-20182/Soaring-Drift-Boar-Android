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
import com.melodyflow.app.model.UnplayableSongsHolder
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
        // ponytail: 强制浅色模式，取消深色模式预设
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        Log.i(TAG, "MelodyFlow 初始化开始")
        Log.i(TAG, "版本: ${BuildConfig.VERSION_NAME ?: "unknown"}")

        // Enable Material You dynamic colors on Android 12+
        DynamicColors.applyToActivitiesIfAvailable(this)

        // Initialize repository (triggers lazy init)
        try {
            repository
            Log.i(TAG, "MusicRepository 初始化完成")
        } catch (e: Exception) {
            Log.e(TAG, "MusicRepository 初始化失败", e)
            // ponytail: 不再 re-throw，让应用继续启动（后续按需重试 lazy init）
        }

        // Initialize NetEase auth manager
        NeteaseAuthManager.init(this)
        QqAuthManager.init(this)
        com.melodyflow.app.data.KuGouApi.init(this)
        com.melodyflow.app.util.MelodyFlowAppProvider.init(this)
        Log.i(TAG, "Auth managers 初始化完成")

        // ponytail: 启动时自动刷新网易云 Cookie——163api 的 MUSIC_U 有时效性，
        // POST 接口（创建歌单等）过期后返回 code=301，需用保存的凭据重新登录
        refreshNeteaseCookieIfNeeded()

        // Initialize Qishui device ID
        repository.initQishuiDeviceId(this)

        // Initialize unplayable songs holder - CLEAR ALL previously saved unplayable songs
        UnplayableSongsHolder.clear()
        UnplayableSongsHolder.init(this)
        Log.i(TAG, "UnplayableSongsHolder 初始化完成，所有不可播放记录已清除")

        // Install crash handler as last resort
        installCrashHandler()

        Log.i(TAG, "MelodyFlow 初始化完成")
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

            // ponytail: 区分主线程和子线程异常——主线程异常只需 finish 当前 Activity，
            // 不再杀进程重启；子线程异常尽量吞掉让应用继续运行。
            if (thread == Looper.getMainLooper().thread) {
                // 主线程异常：尝试 finish 栈顶 Activity 而非杀进程
                val appRef = WeakReference(this)
                Handler(Looper.getMainLooper()).post {
                    val app = appRef.get()
                    if (app != null) {
                        try {
                            // 尝试获取当前前台 Activity 并 finish
                            val activity = currentActivity?.get()
                            if (activity != null && !activity.isFinishing) {
                                Toast.makeText(app, "程序发生异常，已自动恢复", Toast.LENGTH_SHORT).show()
                                activity.finish()
                            } else {
                                Toast.makeText(app, "程序发生异常，即将重启", Toast.LENGTH_LONG).show()
                                // 没有可用的 Activity，回退到默认处理（杀进程重启）
                                defaultHandler?.uncaughtException(thread, throwable)
                            }
                        } catch (e: Exception) {
                            // Ignore
                        }
                    }
                }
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
