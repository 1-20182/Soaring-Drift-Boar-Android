package com.melodyflow.app.data

import android.content.Context

/**
 * 云备份本地状态：记录是否已绑定显示名称 / 是否已设置备份密码。
 * 名称即云端行主键；密码不落盘（仅内存用于本次加/解密，防明文泄露）。
 * 这样自动备份/找回时无需反复弹窗问名称。
 */
object CloudBackupStore {
    private const val PREFS_NAME = "cloud_backup"
    private const val KEY_NAME = "display_name"
    private const val KEY_PWD_SET = "password_set"

    fun getDisplayName(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_NAME, "") ?: ""

    /** 是否已绑定名称（用于判断能否直接自动备份） */
    fun isNameBound(ctx: Context): Boolean = getDisplayName(ctx).isNotBlank()

    fun bindName(ctx: Context, name: String) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_NAME, name.trim()).apply()
    }

    fun isPasswordSet(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PWD_SET, false)

    fun setPasswordSet(ctx: Context, set: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PWD_SET, set).apply()
    }

    fun isBound(ctx: Context): Boolean = isNameBound(ctx) && isPasswordSet(ctx)

    fun unbind(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }
}