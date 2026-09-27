package com.melodyflow.app.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.util.concurrent.ConcurrentHashMap

/**
 * ponytail: L6 — 登录凭据加密存储封装。
 *
 * 网易云 / QQ 的 Cookie、uid、保存的手机号密码 MD5 等敏感数据此前明文落在
 * SharedPreferences XML 里（data/data 可被 root/备份/备份工具读出）。本封装将其
 * 迁移到 Android Keystore 加密的 EncryptedSharedPreferences（AES256-GCM）。
 *
 * 兼容策略：
 * - API 23+（Android 6.0+）：使用 EncryptedSharedPreferences（Keystore 加密）；
 * - API < 23：Keystore AES-GCM 不可用，回退普通 SharedPreferences（保持原行为，不崩溃）；
 * - Keystore 异常（模拟器 / 个别 ROM 问题）：回退明文，保证登录可用性不因加密失败而丢失；
 * - 首次初始化自动把旧明文数据复制到加密文件，成功后清空明文文件（老用户不丢登录态）。
 */
object SecurePrefs {
    private const val TAG = "SecurePrefs"
    private val cache = ConcurrentHashMap<String, SharedPreferences>()

    fun get(context: Context, plainName: String): SharedPreferences {
        return cache.getOrPut(plainName) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    val masterKey = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
                    // 注意：security-crypto 1.0.0 的 create 参数顺序与 1.1.0 相反，经字节码验证：
                    // create(fileName, masterKeyAlias, context, ...) —— 第 1 参是加密文件名（withSharedPref 传入），
                    // 第 2 参是 Keystore 别名（拼到 android-keystore:// 后面）。
                    // 若调换，所有 prefs 会写到同一个文件名下互相覆盖。切勿改成 1.1.0 的 (Context, String, MasterKey, ...) 顺序。
                    val encrypted = EncryptedSharedPreferences.create(
                        "$plainName" + "_secure",
                        masterKey,
                        context,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                    )
                    // 迁移必须放在加密实例创建之后、并通过加密实例写入——
                    // 若用普通 SharedPreferences 写 secure 文件，明文 XML 会污染加密文件，
                    // 后续 create/load 时解密失败（或误判"加密侧已有数据"而直接清空明文），加密不生效。
                    migrateLegacyIfNeeded(context, plainName, encrypted)
                    encrypted
                } catch (e: Exception) {
                    Log.w(TAG, "Encrypted prefs 创建失败，回退明文（登录可用性优先）: ${e.message}")
                    context.getSharedPreferences(plainName, Context.MODE_PRIVATE)
                }
            } else {
                context.getSharedPreferences(plainName, Context.MODE_PRIVATE)
            }
        }
    }

    /**
     * 明文 → 加密一次性迁移：加密实例创建成功后才调用。
     * - 加密侧已有数据 → 迁移已完成，仅清明文残留（幂等）；
     * - 否则从明文 prefs 复制全部键值写入加密实例，commit 成功后清空明文。
     */
    private fun migrateLegacyIfNeeded(context: Context, plainName: String, encrypted: SharedPreferences) {
        val plain = context.getSharedPreferences(plainName, Context.MODE_PRIVATE)
        if (plain.all.isEmpty()) return
        if (encrypted.all.isNotEmpty()) {
            // 加密侧已有数据：明文是残留，清掉（幂等清理）
            plain.edit().clear().commit()
            return
        }
        val migrated = encrypted.edit().apply {
            plain.all.forEach { (k, v) ->
                when (v) {
                    is String -> putString(k, v)
                    is Long -> putLong(k, v)
                    is Int -> putInt(k, v)
                    is Boolean -> putBoolean(k, v)
                    is Float -> putFloat(k, v)
                    is Set<*> -> @Suppress("UNCHECKED_CAST") putStringSet(k, v as Set<String>)
                }
            }
        }.commit()
        if (migrated) {
            Log.i(TAG, "已迁移 $plainName 登录凭据到加密存储")
            plain.edit().clear().commit()
        }
    }
}
