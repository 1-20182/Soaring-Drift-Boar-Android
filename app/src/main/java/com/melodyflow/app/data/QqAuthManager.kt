package com.melodyflow.app.data

import android.content.Context
import android.content.SharedPreferences
import com.melodyflow.app.util.SecurePrefs
import java.util.concurrent.CopyOnWriteArrayList

object QqAuthManager {
    private const val PREFS_NAME = "qq_auth"
    private const val KEY_COOKIE = "cookie"
    private const val KEY_UIN = "uin"
    private const val KEY_NICKNAME = "nickname"
    private const val KEY_AVATAR = "avatar"
    private const val KEY_LOGIN_TYPE = "login_type"

    private var prefs: SharedPreferences? = null
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun init(context: Context) {
        // ponytail: L6 — 切换为加密存储（API 23+），自动迁移旧明文登录凭据
        prefs = SecurePrefs.get(context, PREFS_NAME)
    }

    fun isLoggedIn(): Boolean = !prefs?.getString(KEY_COOKIE, "").isNullOrBlank()

    fun getCookie(): String = prefs?.getString(KEY_COOKIE, "") ?: ""

    fun getUin(): String = prefs?.getString(KEY_UIN, "") ?: ""

    fun getNickname(): String = prefs?.getString(KEY_NICKNAME, "") ?: ""

    fun getAvatar(): String = prefs?.getString(KEY_AVATAR, "") ?: ""

    fun getLoginType(): String = prefs?.getString(KEY_LOGIN_TYPE, "") ?: ""

    fun saveLogin(cookie: String, uin: String, nickname: String, avatar: String, type: String) {
        prefs?.edit()?.apply {
            putString(KEY_COOKIE, cookie)
            putString(KEY_UIN, uin)
            putString(KEY_NICKNAME, nickname)
            putString(KEY_AVATAR, avatar)
            putString(KEY_LOGIN_TYPE, type)
            apply()
        }
        notifyListeners(true)
    }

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
