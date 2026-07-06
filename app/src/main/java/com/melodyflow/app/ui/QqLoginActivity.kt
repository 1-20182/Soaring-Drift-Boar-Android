package com.melodyflow.app.ui

import android.app.Activity
import android.app.Dialog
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
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.data.QqMusicApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QqLoginActivity : androidx.appcompat.app.AppCompatActivity() {

    companion object {
        private const val TAG = "QqLogin"
    }

    private val repository by lazy { (application as MelodyFlowApp).repository }
    private val expandedCards = mutableSetOf<Int>(R.id.cardWebview)
    private var webViewDialog: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qq_login)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        setupAccordion()
        setupWebviewLogin()
        setupCookieLogin()
    }

    private fun setupAccordion() {
        val cards = listOf(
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
                    arrow.animate().rotation(0f).setDuration(200).start()
                } else {
                    expandedCards.add(headerId)
                    content.visibility = View.VISIBLE
                    arrow.animate().rotation(180f).setDuration(200).start()
                }
            }
        }
        findViewById<ImageView>(R.id.arrowWebview).rotation = 180f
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

    override fun onDestroy() {
        webViewDialog?.dismiss()
        super.onDestroy()
    }
}
