package com.melodyflow.app.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.ui.view.lga.LgaMotion
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.data.QqMusicApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QqLoginActivity : androidx.appcompat.app.AppCompatActivity() {

    companion object {
        private const val TAG = "QqLogin"
    }

    private val repository by lazy { (application as MelodyFlowApp).repository }
    // ponytail: 扫码登录设为默认展开，WebView/Cookie 折叠兜底
    private val expandedCards = mutableSetOf<Int>(R.id.headerQr)
    private var webViewDialog: Dialog? = null

    // 扫码登录状态
    private var currentQrsig: String? = null
    private var pollJob: kotlinx.coroutines.Job? = null
    // ponytail: 后台扫码成功后保存 callbackUrl，等回前台再换 cookie——Android 后台网络受限会导致 exchangeForCookie 失败
    private var pendingCallbackUrl: String? = null
    private var cookieExchangeDone = false
    // ponytail: cookie 重试计数——callbackUrl 有时效，无限重试会让用户每次切前后台都看到失败提示
    // Ceiling: 上限 3 次（约 3 次 onResume 触发）；升级路径：服务端下发 callbackUrl TTL
    private var cookieRetryCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qq_login)

        // 三档主题（2026-10-29）：系统栏图标风格跟随解析后的主题（深色页配浅色图标）。
        // 本页内嵌的 y.qq.com 网页登录 Dialog 属第三方页面，不跟随本 App 主题（已知例外）。
        val dark = com.melodyflow.app.util.ThemeMode.resolve(this)
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        setupAccordion()
        setupQrLogin()
        setupWebviewLogin()
        setupCookieLogin()
    }

    private fun setupAccordion() {
        val cards = listOf(
            Triple(R.id.headerQr, R.id.contentQr, R.id.arrowQr),
            Triple(R.id.headerWebview, R.id.contentWebview, R.id.arrowWebview),
            Triple(R.id.headerCookie, R.id.contentCookie, R.id.arrowCookie),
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
        findViewById<ImageView>(R.id.arrowQr).rotation = 180f
    }

    // ===== 扫码登录 =====
    private fun setupQrLogin() {
        findViewById<MaterialButton>(R.id.btnGetQr).setOnClickListener { startQrLogin() }
        findViewById<MaterialButton>(R.id.btnRefreshQr).setOnClickListener { startQrLogin() }
    }

    private fun startQrLogin() {
        val ivQr = findViewById<ImageView>(R.id.ivQrCode)
        val progressBar = findViewById<ProgressBar>(R.id.progressBarQr)
        val tvTip = findViewById<TextView>(R.id.tvQrTip)
        val tvError = findViewById<TextView>(R.id.tvErrorQr)
        val btnGetQr = findViewById<MaterialButton>(R.id.btnGetQr)
        val btnRefreshQr = findViewById<MaterialButton>(R.id.btnRefreshQr)

        pollJob?.cancel()
        progressBar.visibility = View.VISIBLE
        ivQr.visibility = View.GONE
        tvError.visibility = View.GONE
        btnGetQr.visibility = View.GONE
        btnRefreshQr.visibility = View.GONE
        tvTip.text = "正在获取二维码..."

        lifecycleScope.launch {
            try {
                val result = QqMusicApi.requestQrCode(repository.getOkClient())
                if (result == null) {
                    withContext(Dispatchers.Main) {
                        progressBar.visibility = View.GONE
                        tvError.text = "获取二维码失败，请重试"
                        tvError.visibility = View.VISIBLE
                        btnGetQr.visibility = View.VISIBLE
                    }
                    return@launch
                }
                val (pngBytes, qrsig) = result
                currentQrsig = qrsig
                val bitmap = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    ivQr.setImageBitmap(bitmap)
                    ivQr.visibility = View.VISIBLE
                    tvTip.text = "请使用手机 QQ 扫描二维码"
                    btnRefreshQr.visibility = View.VISIBLE
                }
                // 开始轮询扫码状态
                startPolling(qrsig)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvError.text = "获取二维码失败: ${e.message}"
                    tvError.visibility = View.VISIBLE
                    btnGetQr.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun startPolling(qrsig: String) {
        val tvTip = findViewById<TextView>(R.id.tvQrTip)
        val tvError = findViewById<TextView>(R.id.tvErrorQr)
        pollJob = lifecycleScope.launch {
            var attempts = 0
            while (isActive && attempts < 90) {
                delay(2000)
                attempts++
                val status = QqMusicApi.pollQrStatus(repository.getOkClient(), qrsig)
                when (status) {
                    is QqMusicApi.QrStatus.WAITING -> {
                        // 继续等待
                    }
                    is QqMusicApi.QrStatus.SCANNED -> {
                        withContext(Dispatchers.Main) {
                            tvTip.text = "已扫码，请在手机上确认登录"
                        }
                    }
                    is QqMusicApi.QrStatus.EXPIRED -> {
                        withContext(Dispatchers.Main) {
                            tvTip.text = "二维码已过期，请刷新"
                            tvError.text = "二维码过期"
                            tvError.visibility = View.VISIBLE
                        }
                        return@launch
                    }
                    is QqMusicApi.QrStatus.SUCCESS -> {
                        // ponytail: 保存 callbackUrl——后台换 cookie 可能失败，onResume 时重试
                        pendingCallbackUrl = status.callbackUrl
                        cookieExchangeDone = false
                        cookieRetryCount = 0  // 新 callbackUrl 重置重试计数
                        val cookie = QqMusicApi.authorizeQqLogin(repository.getOkClient(), status.callbackUrl)
                        withContext(Dispatchers.Main) {
                            if (cookie != null) {
                                cookieExchangeDone = true
                                tvTip.text = "登录成功，正在验证..."
                                validateQrAndSave(cookie)
                            } else {
                                // ponytail: 后台网络受限时失败，不报错——等 onResume 重试
                                tvTip.text = "扫码成功，正在获取登录信息..."
                            }
                        }
                        return@launch
                    }
                }
            }
            // 超时
            withContext(Dispatchers.Main) {
                tvTip.text = "登录超时，请刷新二维码重试"
            }
        }
    }

    private fun validateQrAndSave(cookie: String) {
        val tvError = findViewById<TextView>(R.id.tvErrorQr)
        val tvTip = findViewById<TextView>(R.id.tvQrTip)

        lifecycleScope.launch {
            try {
                val numericUin = QqMusicApi.extractUinFromCookie(cookie)
                val account = repository.getQqUserAccount(cookie)
                if (account != null) {
                    val (_, nickname, avatar) = account
                    withContext(Dispatchers.Main) {
                        QqAuthManager.saveLogin(cookie, numericUin, nickname, avatar, "qq_qrcode")
                        setResult(Activity.RESULT_OK)
                        finish()
                    }
                } else if (numericUin.isNotBlank()) {
                    withContext(Dispatchers.Main) {
                        QqAuthManager.saveLogin(cookie, numericUin, "QQ音乐用户", "", "qq_qrcode")
                        setResult(Activity.RESULT_OK)
                        finish()
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        tvTip.text = "登录信息无效，请重试"
                        tvError.text = "无法提取登录信息"
                        tvError.visibility = View.VISIBLE
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvTip.text = "验证失败，请重试"
                    tvError.text = "验证失败: ${e.message}"
                    tvError.visibility = View.VISIBLE
                }
            }
        }
    }

    // ===== WebView 登录 =====
    private fun setupWebviewLogin() {
        findViewById<MaterialButton>(R.id.btnOpenWebview).setOnClickListener { openWebViewLogin() }
    }

    private fun openWebViewLogin() {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        webViewDialog = dialog

        val webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        // ponytail: 用桌面 UA——y.qq.com 手机版没有登录按钮，只有推荐和下载APP
        webView.settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        // 清除旧 cookie 让用户重新登录
        CookieManager.getInstance().removeAllCookies(null)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                // 登录成功后 y.qq.com 会重定向到主页
                view?.loadUrl(url)
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // 检查 cookie 中是否有登录信息
                val cookie = CookieManager.getInstance().getCookie("https://y.qq.com/") ?: ""
                val uin = QqMusicApi.extractUinFromCookie(cookie)
                if (uin.isNotBlank() && cookie.contains("qqmusic_key")) {
                    // 登录成功
                    dialog.dismiss()
                    validateAndSave(cookie)
                }
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.loadUrl("https://y.qq.com/")

        dialog.setContentView(webView)
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        dialog.setOnDismissListener { webViewDialog = null }
        dialog.show()
    }

    private fun validateAndSave(cookie: String) {
        val progress = findViewById<ProgressBar>(R.id.progressBarWebview) ?: return
        val tvError = findViewById<TextView>(R.id.tvErrorWebview) ?: return
        progress.visibility = View.VISIBLE
        tvError.visibility = View.GONE

        lifecycleScope.launch {
            try {
                // ponytail: 始终从 cookie 提取数字 uin，getUserAccount 返回的是加密 euin
                val numericUin = QqMusicApi.extractUinFromCookie(cookie)
                val account = repository.getQqUserAccount(cookie)
                if (account != null) {
                    val (_, nickname, avatar) = account
                    withContext(Dispatchers.Main) {
                        QqAuthManager.saveLogin(cookie, numericUin, nickname, avatar, "qq_webview")
                        setResult(Activity.RESULT_OK)
                        finish()
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        QqAuthManager.saveLogin(cookie, numericUin, "QQ音乐用户", "", "qq_webview")
                        setResult(Activity.RESULT_OK)
                        finish()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvError.text = "验证失败: ${e.message}"
                    tvError.visibility = View.VISIBLE
                }
            } finally {
                withContext(Dispatchers.Main) { progress.visibility = View.GONE }
            }
        }
    }

    // ===== Cookie 登录 =====
    private fun setupCookieLogin() {
        findViewById<MaterialButton>(R.id.btnCookieLogin).setOnClickListener {
            val cookie = findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etCookie)
                .text.toString().trim()
            if (cookie.isBlank()) {
                android.widget.Toast.makeText(this, "请输入 Cookie", android.widget.Toast.LENGTH_SHORT).show()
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
                // ponytail: 始终从 cookie 提取数字 uin，getUserAccount 返回的是加密 euin
                val numericUin = QqMusicApi.extractUinFromCookie(cookie)
                val account = repository.getQqUserAccount(cookie)
                if (account != null) {
                    val (_, nickname, avatar) = account
                    withContext(Dispatchers.Main) {
                        QqAuthManager.saveLogin(cookie, numericUin, nickname, avatar, "qq_cookie")
                        setResult(Activity.RESULT_OK)
                        finish()
                    }
                } else {
                    if (numericUin.isNotBlank()) {
                        withContext(Dispatchers.Main) {
                            QqAuthManager.saveLogin(cookie, numericUin, "QQ音乐用户", "", "qq_cookie")
                            setResult(Activity.RESULT_OK)
                            finish()
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            tvError.text = "Cookie 无效，无法提取登录信息"
                            tvError.visibility = View.VISIBLE
                        }
                    }
                }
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

    override fun onResume() {
        super.onResume()
        // ponytail: 后台扫码成功但换 cookie 失败时，回前台重试
        retryPendingCookieExchange()
    }

    private fun retryPendingCookieExchange() {
        val url = pendingCallbackUrl ?: return
        if (cookieExchangeDone) return
        if (cookieRetryCount >= 3) {
            // ponytail: callbackUrl 多次失败视为过期——清空待重试状态，提示用户刷新二维码
            pendingCallbackUrl = null
            val tvTip = findViewById<TextView>(R.id.tvQrTip)
            val tvError = findViewById<TextView>(R.id.tvErrorQr)
            tvTip.text = "登录信息已过期，请刷新二维码重试"
            tvError.text = "Cookie 获取失败（重试已用尽）"
            tvError.visibility = View.VISIBLE
            return
        }
        cookieRetryCount++
        val tvTip = findViewById<TextView>(R.id.tvQrTip)
        val tvError = findViewById<TextView>(R.id.tvErrorQr)
        lifecycleScope.launch {
            val cookie = QqMusicApi.authorizeQqLogin(repository.getOkClient(), url)
            withContext(Dispatchers.Main) {
                if (cookie != null) {
                    cookieExchangeDone = true
                    tvTip.text = "登录成功，正在验证..."
                    validateQrAndSave(cookie)
                } else {
                    tvTip.text = "获取登录信息失败，请刷新二维码重试"
                    tvError.text = "Cookie 获取失败"
                    tvError.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun onDestroy() {
        pollJob?.cancel()
        webViewDialog?.dismiss()
        super.onDestroy()
    }
}
