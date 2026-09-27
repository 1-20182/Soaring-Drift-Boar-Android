package com.melodyflow.app.data

import android.content.Context
import android.content.SharedPreferences
import com.melodyflow.app.util.SecurePrefs
import java.util.concurrent.CopyOnWriteArrayList

/**
 * ponytail: 网易云音乐认证管理，复用 MusicSourceManager 的 SharedPreferences + 监听器模式。
 * Cookie 是 163api 认证核心，通过 OkHttp Interceptor 自动注入。
 */
object NeteaseAuthManager {
    private const val PREFS_NAME = "netease_auth"
    private const val KEY_COOKIE = "cookie"
    private const val KEY_UID = "uid"
    private const val KEY_NICKNAME = "nickname"
    private const val KEY_AVATAR = "avatar"
    private const val KEY_LOGIN_TYPE = "login_type" // "phone" | "qr" | "anonymous" | ""
    private const val KEY_SAVED_PHONE = "saved_phone"
    private const val KEY_SAVED_PASSWORD_MD5 = "saved_password_md5"

    private var prefs: SharedPreferences? = null
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun init(context: Context) {
        // ponytail: L6 — 切换为加密存储（API 23+），自动迁移旧明文登录凭据
        prefs = SecurePrefs.get(context, PREFS_NAME)
    }

    fun isLoggedIn(): Boolean = !prefs?.getString(KEY_COOKIE, "").isNullOrBlank()

    fun getCookie(): String = prefs?.getString(KEY_COOKIE, "") ?: ""

    fun getUid(): Long = prefs?.getLong(KEY_UID, 0L) ?: 0L

    fun getNickname(): String = prefs?.getString(KEY_NICKNAME, "") ?: ""

    fun getAvatar(): String = prefs?.getString(KEY_AVATAR, "") ?: ""

    fun getLoginType(): String = prefs?.getString(KEY_LOGIN_TYPE, "") ?: ""

    fun saveLogin(cookie: String, uid: Long, nickname: String, avatar: String, type: String) {
        // ponytail: Cookie 去重——weapi 直连 Set-Cookie 可能多次返回同名 cookie（MUSIC_R_T 等）
        val deduped = cookie.split(";")
            .map { it.trim() }
            .filter { it.contains("=") }
            .groupBy { it.substringBefore("=") }
            .mapValues { (_, values) -> values.last() }  // 保留最后出现的值
            .values
            .joinToString("; ")
        prefs?.edit()?.apply {
            putString(KEY_COOKIE, deduped)
            putLong(KEY_UID, uid)
            putString(KEY_NICKNAME, nickname)
            putString(KEY_AVATAR, avatar)
            putString(KEY_LOGIN_TYPE, type)
            apply()
        }
        notifyListeners(true)
    }

    /** 保存手机号登录凭据（用于Cookie过期时自动重新登录） */
    fun savePhoneCredentials(phone: String, passwordMd5: String) {
        prefs?.edit()?.apply {
            putString(KEY_SAVED_PHONE, phone)
            putString(KEY_SAVED_PASSWORD_MD5, passwordMd5)
            apply()
        }
    }

    fun getSavedPhone(): String = prefs?.getString(KEY_SAVED_PHONE, "") ?: ""

    fun getSavedPasswordMd5(): String = prefs?.getString(KEY_SAVED_PASSWORD_MD5, "") ?: ""

    fun hasSavedCredentials(): Boolean = getSavedPhone().isNotBlank() && getSavedPasswordMd5().isNotBlank()

    fun clearLogin() {
        prefs?.edit()?.clear()?.apply()
        notifyListeners(false)
    }

    fun addListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners(loggedIn: Boolean) {
        listeners.forEach { it(loggedIn) }
    }
}
