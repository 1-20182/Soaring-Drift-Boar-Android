package com.melodyflow.app.ui

import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melodyflow.app.R
import com.melodyflow.app.data.BackupManager
import com.melodyflow.app.data.CloudBackupManager
import com.melodyflow.app.data.CloudBackupStore
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.ui.onboarding.OnboardingPrefs
import kotlinx.coroutines.launch
import java.io.File

/**
 * 「云备份与找回」弹层：显示名称 + 备份密码。
 * - 备份到云端：加密(网易云/QQ 凭据 + 本地收藏历史等) 上传，按名称覆盖。
 * - 从云端恢复：下载对应行 → 解密 → 写回凭据 + 导入本地数据。
 */
object CloudBackupDialog {

    /** @param onDone 完成后回调（用于刷新登录态 UI），可空 */
    fun show(activity: AppCompatActivity, onDone: (() -> Unit)? = null) {
        val margin = (activity.resources.displayMetrics.density * 20).toInt()

        val nameInput = styledEditText(activity).apply {
            hint = "显示名称（开屏时填写的名称）"
            setText(CloudBackupStore.getDisplayName(activity).ifBlank { OnboardingPrefs.getNickname(activity) ?: "" })
        }
        val pwdInput = styledEditText(activity).apply {
            hint = "备份密码（请牢记，找回时需用到）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, 0)
            addView(nameInput)
            addView(pwdInput)
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle("云备份与找回")
            .setMessage("凭据与收藏会加密后保存到云端，换机/重装后凭「名称+密码」找回")
            .setView(layout)
            .setNegativeButton("取消", null)
            .setPositiveButton("从云端恢复") { _, _ ->
                restore(activity, nameInput.text.toString(), pwdInput.text.toString(), onDone)
            }
            .setNeutralButton("备份到云端") { _, _ ->
                backup(activity, nameInput.text.toString(), pwdInput.text.toString())
            }
            .show()
    }

    private fun styledEditText(activity: AppCompatActivity) = EditText(activity).apply {
        textSize = 16f
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine(true)
        // ponytail: 复用项目统一定义的主次文字色，保证深浅主题下都清晰
        setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.text_primary))
        setHintTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.text_secondary))
        isFocusableInTouchMode = true
    }

    private fun backup(activity: AppCompatActivity, name: String, pwd: String) {
        if (!validate(activity, name, pwd)) return
        activity.lifecycleScope.launch {
            try {
                // ponytail: 云端按 display_name 寻址、同名直接覆盖（merge-duplicates）。
                // 上传前先探测同名备份，存在则弹「将覆盖」确认，防止静默覆盖自己/他人的备份。
                val hasExisting = runCatching {
                    CloudBackupManager.fetchCiphertext(activity, name) != null
                }.getOrDefault(false)
                if (hasExisting) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("此名字已经重复")
                        .setMessage("云端已存在「$name」的备份，继续将覆盖它。确定覆盖吗？")
                        .setPositiveButton("覆盖备份") { _, _ ->
                            activity.lifecycleScope.launch { doBackup(activity, name, pwd) }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                } else {
                    doBackup(activity, name, pwd)
                }
            } catch (e: Exception) {
                toast(activity, "备份失败：${e.message}")
            }
        }
    }

    private suspend fun doBackup(activity: AppCompatActivity, name: String, pwd: String) {
        try {
            val plaintext = collectPlaintext(activity)
            val encrypted = CloudBackupManager.encrypt(plaintext, pwd)
            CloudBackupManager.pushCiphertext(activity, name, encrypted)
            CloudBackupStore.bindName(activity, name)
            CloudBackupStore.setPasswordSet(activity, true)
            toast(activity, "已备份到云端")
        } catch (e: Exception) {
            toast(activity, "备份失败：${e.message}")
        }
    }

    /** ponytail: 公开给 CloudRestoreSenderActivity 复用（adb 自动化云恢复，无 UI）。 */
    fun restore(activity: AppCompatActivity, name: String, pwd: String, onDone: (() -> Unit)?) {
        if (!validate(activity, name, pwd)) return
        activity.lifecycleScope.launch {
            try {
                val cipher = CloudBackupManager.fetchCiphertext(activity, name)
                    ?: return@launch toast(activity, "云端没有「$name」的备份")
                val plaintext = CloudBackupManager.decrypt(cipher, pwd)
                    ?: return@launch toast(activity, "密码错误，无法解密")
                applyPlaintext(activity, plaintext)
                CloudBackupStore.bindName(activity, name)
                CloudBackupStore.setPasswordSet(activity, true)
                toast(activity, "已从云端恢复")
                onDone?.invoke()
            } catch (e: Exception) {
                toast(activity, "恢复失败：${e.message}")
            }
        }
    }

    private fun validate(activity: AppCompatActivity, name: String, pwd: String): Boolean {
        if (name.isBlank()) { toast(activity, "请填写显示名称"); return false }
        if (pwd.isBlank()) { toast(activity, "请填写备份密码"); return false }
        return true
    }

    /** 组装待加密明文：网易云/QQ 凭据 + BackupData。 */
    private suspend fun collectPlaintext(ctx: AppCompatActivity): String {
        val root = JsonObject()
        root.add("netease", JsonObject().apply {
            addProperty("cookie", NeteaseAuthManager.getCookie())
            addProperty("uid", NeteaseAuthManager.getUid())
            addProperty("nickname", NeteaseAuthManager.getNickname())
            addProperty("avatar", NeteaseAuthManager.getAvatar())
            addProperty("loginType", NeteaseAuthManager.getLoginType())
        })
        root.add("qq", JsonObject().apply {
            addProperty("cookie", QqAuthManager.getCookie())
            addProperty("uin", QqAuthManager.getUin())
            addProperty("nickname", QqAuthManager.getNickname())
            addProperty("avatar", QqAuthManager.getAvatar())
            addProperty("loginType", QqAuthManager.getLoginType())
        })
        root.add("data", JsonParser.parseString(BackupManager.getInstance(ctx).collectBackupJson()))
        return root.toString()
    }

    /** 恢复：先写回凭据，再把 data 落临时文件复用本地导入。 */
    private suspend fun applyPlaintext(ctx: AppCompatActivity, plaintext: String) {
        val root = JsonParser.parseString(plaintext).asJsonObject

        val n = root.getAsJsonObject("netease")
        val neteaseCookie = n?.get("cookie")?.asString ?: ""
        if (neteaseCookie.isNotBlank()) {
            NeteaseAuthManager.saveLogin(
                neteaseCookie,
                n.get("uid")?.asLong ?: 0L,
                n.get("nickname")?.asString ?: "",
                n.get("avatar")?.asString ?: "",
                n.get("loginType")?.asString ?: ""
            )
        }
        val q = root.getAsJsonObject("qq")
        val qqCookie = q?.get("cookie")?.asString ?: ""
        if (qqCookie.isNotBlank()) {
            QqAuthManager.saveLogin(
                qqCookie,
                q.get("uin")?.asString ?: "",
                q.get("nickname")?.asString ?: "",
                q.get("avatar")?.asString ?: "",
                q.get("loginType")?.asString ?: ""
            )
        }

        val dataJson = root.getAsJsonObject("data")
        if (dataJson != null) {
            val tmp = File(ctx.cacheDir, "cloud_restore.json")
            tmp.writeText(dataJson.toString())
            BackupManager.getInstance(ctx).importBackup(tmp, BackupManager.ImportOptions())
        }
    }

    private fun toast(activity: AppCompatActivity, msg: String) {
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }
}