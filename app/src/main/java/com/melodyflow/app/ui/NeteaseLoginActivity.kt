package com.melodyflow.app.ui

import android.app.Activity
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.animation.RotateAnimation
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.view.animation.Animation
import android.view.animation.Transformation
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.ui.view.lga.LgaMotion
import com.melodyflow.app.data.NeteaseAuthManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NeteaseLoginActivity : androidx.appcompat.app.AppCompatActivity() {

    companion object {
        private const val TAG = "NeteaseLogin"
        private val gson = Gson()
    }

    private lateinit var repository: com.melodyflow.app.data.MusicRepository

    // 折叠状态
    private val expandedCards = mutableSetOf<Int>(R.id.cardPhone)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_netease_login)
        // 三档主题（2026-10-29）：状态栏/导航栏**图标风格**必须与页面底色同侧 ——
        // 深色页（#131211）配浅色图标，浅色页配深色图标。原实现从未声明，
        // 「系统深色 + 用户选浅色」等组合下会出现浅底浅图标/深底深图标。
        val dark = com.melodyflow.app.util.ThemeMode.resolve(this)
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        repository = (application as MelodyFlowApp).repository

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        setupAccordion()
        setupPhoneLogin()
        setupCookieLogin()
        setupAnonymousLogin()
    }

    // ===== 折叠手风琴逻辑 =====
    private fun setupAccordion() {
        val cards = listOf(
            Triple(R.id.headerPhone, R.id.contentPhone, R.id.arrowPhone),
            Triple(R.id.headerCookie, R.id.contentCookie, R.id.arrowCookie),
            Triple(R.id.headerAnonymous, R.id.contentAnonymous, R.id.arrowAnonymous),
        )
        cards.forEach { (headerId, contentId, arrowId) ->
            findViewById<View>(headerId).setOnClickListener {
                val content = findViewById<View>(contentId)
                val arrow = findViewById<ImageView>(arrowId)
                if (expandedCards.contains(headerId)) {
                    expandedCards.remove(headerId)
                    content.visibility = View.GONE
                    arrow.animate().rotation(0f).setDuration(LgaMotion.DUR_FAST).start()
                } else {
                    expandedCards.add(headerId)
                    content.visibility = View.VISIBLE
                    arrow.animate().rotation(180f).setDuration(LgaMotion.DUR_FAST).start()
                }
            }
        }
        // 初始化箭头状态
        findViewById<ImageView>(R.id.arrowPhone).rotation = 180f
    }

    // ===== 手机号登录 =====
    private var isCaptchaMode = false
    private var countdownJob: Job? = null

    private fun setupPhoneLogin() {
        val tabMode = findViewById<TabLayout>(R.id.tabMode)
        val tilPassword = findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.tilPassword)
        val layoutCaptcha = findViewById<View>(R.id.layoutCaptcha)

        tabMode.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                isCaptchaMode = tab?.position == 1
                tilPassword.visibility = if (isCaptchaMode) View.GONE else View.VISIBLE
                layoutCaptcha.visibility = if (isCaptchaMode) View.VISIBLE else View.GONE
                findViewById<TextView>(R.id.tvErrorPhone)?.apply { visibility = View.GONE }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        findViewById<MaterialButton>(R.id.btnSendCaptcha).setOnClickListener {
            val phone = findViewById<EditText>(R.id.etPhone).text.toString().trim()
            if (phone.isBlank()) {
                Toast.makeText(this, "请输入手机号", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            sendCaptcha(phone)
        }

        findViewById<MaterialButton>(R.id.btnPhoneLogin).setOnClickListener {
            val phone = findViewById<EditText>(R.id.etPhone).text.toString().trim()
            if (phone.isBlank()) {
                Toast.makeText(this, "请输入手机号", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (isCaptchaMode) {
                val captcha = findViewById<EditText>(R.id.etCaptcha).text.toString().trim()
                if (captcha.isBlank()) {
                    Toast.makeText(this, "请输入验证码", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                doCaptchaLogin(phone, captcha)
            } else {
                val password = findViewById<EditText>(R.id.etPassword).text.toString().trim()
                if (password.isBlank()) {
                    Toast.makeText(this, "请输入密码", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                doPhoneLogin(phone, password)
            }
        }
    }

    private fun sendCaptcha(phone: String) {
        val btnSend = findViewById<MaterialButton>(R.id.btnSendCaptcha) ?: return
        val tvError = findViewById<TextView>(R.id.tvErrorPhone) ?: return

        lifecycleScope.launch {
            try {
                val result = repository.sendCaptchaWeapi(phone)
                val obj = parseJson(result)
                val code = obj?.get("code")?.asInt ?: -1
                if (code == 200) {
                    tvError.visibility = View.GONE
                    startCountdown(btnSend)
                    Toast.makeText(this@NeteaseLoginActivity, "验证码已发送", Toast.LENGTH_SHORT).show()
                } else {
                    val msg = obj?.get("msg")?.asString ?: obj?.get("message")?.asString ?: "发送失败"
                    tvError.text = msg
                    tvError.visibility = View.VISIBLE
                }
            } catch (e: Exception) {
                tvError.text = "网络错误: ${e.message}"
                tvError.visibility = View.VISIBLE
            }
        }
    }

    private fun startCountdown(btn: MaterialButton) {
        btn.isEnabled = false
        countdownJob?.cancel()
        countdownJob = lifecycleScope.launch {
            for (i in 60 downTo 1) {
                withContext(Dispatchers.Main) { btn.text = "${i}s" }
                delay(1000)
            }
            withContext(Dispatchers.Main) {
                btn.text = "发送验证码"
                btn.isEnabled = true
            }
        }
    }

    private fun doPhoneLogin(phone: String, password: String) {
        val progress = findViewById<ProgressBar>(R.id.progressBarPhone) ?: return
        val tvError = findViewById<TextView>(R.id.tvErrorPhone) ?: return
        progress.visibility = View.VISIBLE
        tvError.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val result = repository.loginByPhoneWeapi(phone, password)
                handleLoginResult(result, tvError)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvError.text = "网络错误: ${e.message}"
                    tvError.visibility = View.VISIBLE
                }
            } finally {
                withContext(Dispatchers.Main) { progress.visibility = View.GONE }
            }
        }
    }

    private fun doCaptchaLogin(phone: String, captcha: String) {
        val progress = findViewById<ProgressBar>(R.id.progressBarPhone) ?: return
        val tvError = findViewById<TextView>(R.id.tvErrorPhone) ?: return
        progress.visibility = View.VISIBLE
        tvError.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val result = repository.loginByCaptchaWeapi(phone, captcha)
                handleLoginResult(result, tvError)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvError.text = "网络错误: ${e.message}"
                    tvError.visibility = View.VISIBLE
                }
            } finally {
                withContext(Dispatchers.Main) { progress.visibility = View.GONE }
            }
        }
    }

    private suspend fun handleLoginResult(result: String, tvError: TextView) {
        val obj = parseJson(result)
        if (obj == null) {
            withContext(Dispatchers.Main) {
                tvError.text = "服务器返回格式异常"
                tvError.visibility = View.VISIBLE
            }
            return
        }
        val code = obj.get("code")?.asInt ?: -1
        if (code == 200) {
            val cookie = obj.get("cookie")?.asString ?: ""
            val account = obj.getAsJsonObject("account")
            val profile = obj.getAsJsonObject("profile")

            if (account == null && profile == null && cookie.isNotBlank()) {
                try {
                    val accountResult = repository.getNeteaseAccountWeapi(cookie)
                    val accountObj = parseJson(accountResult)
                    val acc = accountObj?.getAsJsonObject("account")
                    val prof = accountObj?.getAsJsonObject("profile")
                    val uid = acc?.get("id")?.asLong ?: prof?.get("userId")?.asLong ?: 0L
                    val nickname = prof?.get("nickname")?.asString ?: "网易云音乐用户"
                    val avatar = prof?.get("avatarUrl")?.asString ?: ""
                    withContext(Dispatchers.Main) { onLoginSuccess(cookie, uid, nickname, avatar, "phone") }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) { onLoginSuccess(cookie, 0L, "网易云音乐用户", "", "phone") }
                }
            } else {
                val uid = account?.get("id")?.asLong ?: profile?.get("userId")?.asLong ?: 0L
                val nickname = profile?.get("nickname")?.asString ?: "网易云音乐用户"
                val avatar = profile?.get("avatarUrl")?.asString ?: ""
                onLoginSuccess(cookie, uid, nickname, avatar, "phone")
            }
        } else {
            val msg = obj.get("msg")?.asString ?: obj.get("message")?.asString ?: "登录失败(code=$code)"
            withContext(Dispatchers.Main) {
                tvError.text = msg
                tvError.visibility = View.VISIBLE
            }
        }
    }

    // ===== Cookie 登录 =====
    private fun setupCookieLogin() {
        findViewById<MaterialButton>(R.id.btnCookieLogin).setOnClickListener {
            val cookie = findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etCookie)
                .text.toString().trim()
            if (cookie.isBlank()) {
                Toast.makeText(this, "请输入 Cookie", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            doCookieLogin(cookie)
        }
    }

    private fun doCookieLogin(cookie: String) {
        val progress = findViewById<ProgressBar>(R.id.progressBarCookie) ?: return
        val tvError = findViewById<TextView>(R.id.tvErrorCookie) ?: return
        progress.visibility = View.VISIBLE
        tvError.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val accountResult = repository.getNeteaseAccountWeapi(cookie)
                val obj = parseJson(accountResult)
                if (obj == null) {
                    withContext(Dispatchers.Main) {
                        tvError.text = "服务器返回格式异常"
                        tvError.visibility = View.VISIBLE
                    }
                    return@launch
                }
                val code = obj.get("code")?.asInt ?: -1
                if (code != 200) {
                    val msg = obj.get("msg")?.asString ?: obj.get("message")?.asString ?: "Cookie 无效(code=$code)"
                    withContext(Dispatchers.Main) {
                        tvError.text = msg
                        tvError.visibility = View.VISIBLE
                    }
                    return@launch
                }
                val account = obj.getAsJsonObject("account")
                val profile = obj.getAsJsonObject("profile")
                val uid = account?.get("id")?.asLong ?: profile?.get("userId")?.asLong ?: 0L
                val nickname = profile?.get("nickname")?.asString ?: "网易云音乐用户"
                val avatar = profile?.get("avatarUrl")?.asString ?: ""
                withContext(Dispatchers.Main) { onLoginSuccess(cookie, uid, nickname, avatar, "cookie") }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvError.text = "登录失败: ${e.message}"
                    tvError.visibility = View.VISIBLE
                }
            } finally {
                withContext(Dispatchers.Main) { progress.visibility = View.GONE }
            }
        }
    }

    // ===== 游客登录 =====
    private fun setupAnonymousLogin() {
        findViewById<MaterialButton>(R.id.btnAnonymousLogin).setOnClickListener { doAnonymousLogin() }
    }

    private fun doAnonymousLogin() {
        val progress = findViewById<ProgressBar>(R.id.progressBarAnonymous) ?: return
        val tvError = findViewById<TextView>(R.id.tvErrorAnonymous) ?: return
        progress.visibility = View.VISIBLE
        tvError.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val result = repository.loginAnonymous()
                val obj = parseJson(result)
                if (obj == null) {
                    withContext(Dispatchers.Main) {
                        tvError.text = "服务器返回格式异常"
                        tvError.visibility = View.VISIBLE
                    }
                    return@launch
                }
                val code = obj.get("code")?.asInt ?: -1
                if (code != 200) {
                    val msg = obj.get("msg")?.asString ?: obj.get("message")?.asString ?: "登录失败(code=$code)"
                    withContext(Dispatchers.Main) {
                        tvError.text = msg
                        tvError.visibility = View.VISIBLE
                    }
                    return@launch
                }
                val cookie = obj.get("cookie")?.asString ?: ""
                val userId = obj.get("userId")?.asLong ?: 0L
                onLoginSuccess(cookie, userId, "游客用户", "", "anonymous")
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvError.text = "游客登录失败: ${e.message}"
                    tvError.visibility = View.VISIBLE
                }
            } finally {
                withContext(Dispatchers.Main) { progress.visibility = View.GONE }
            }
        }
    }

    // ===== 公共方法 =====

    private fun onLoginSuccess(cookie: String, uid: Long, nickname: String, avatar: String, type: String) {
        Log.i(TAG, "onLoginSuccess: type=$type uid=$uid cookieLen=${cookie.length} cookiePreview=${cookie.take(80)}")
        NeteaseAuthManager.saveLogin(cookie, uid, nickname, avatar, type)
        // ponytail: 保存手机号+密码凭据，用于Cookie过期时自动刷新
        if (type == "phone") {
            val phone = findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etPhone)?.text?.toString()?.trim() ?: ""
            val password = findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etPassword)?.text?.toString()?.trim() ?: ""
            if (phone.isNotBlank() && password.isNotBlank()) {
                val md5 = java.security.MessageDigest.getInstance("MD5").digest(password.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                NeteaseAuthManager.savePhoneCredentials(phone, md5)
            }
        }
        setResult(Activity.RESULT_OK)
        finish()
    }

    private fun parseJson(raw: String): JsonObject? {
        return try {
            gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
        } catch (e: Exception) {
            Log.e(TAG, "JSON parse failed: ${e.message}")
            null
        }
    }

    override fun onDestroy() {
        countdownJob?.cancel()
        super.onDestroy()
    }
}
