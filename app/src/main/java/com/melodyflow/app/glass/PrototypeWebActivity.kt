package com.melodyflow.app.glass

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * 原型预览（Glass Music 2.0 · 前端效果验真）。
 *
 * 为什么要有它：`prototype-minimal-glass/` 是设计唯一真源，但它是纯 HTML/CSS/JS。
 * 用原生重画时「像不像」只能靠人眼来回猜，改一轮装一轮代价很高。
 * 这里把原型原封不动打进 assets，用 WebView 直接在**同一台真机**上跑起来 ——
 * 画面就是原型本身，用来判断"到底是原型好看、还是我们画得不像"，
 * 以及决定哪几页值得走 Web 前端、哪几页继续用原生。
 *
 * 纯预览：不接任何业务数据、不写任何存储（原型自带 localStorage 的假数据）。
 */
class PrototypeWebActivity : ComponentActivity() {

    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 沉浸式：把系统栏让出来，原型自己按 safe-area 排版（`viewport-fit=cover`）
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        val root = FrameLayout(this)
        val wv = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#F2F2F5"))
            // 硬件层：原型的 CSS 动画（旋转/位移/透明度）交给 GPU 合成，别走软件绘制
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                // 原型用普通 <script src>，不依赖跨域；这两个开关只为 file:// 下的
                // fetch/模块加载兜底，不放开网络能力。
                allowFileAccessFromFileURLs = true
                allowUniversalAccessFromFileURLs = true
                mediaPlaybackRequiresUserGesture = false
                // 预览不随系统字体缩放，保证与设计稿 1:1
                textZoom = 100
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = false
            }
        }
        // 让原型内容铺到状态栏下面（原型自己留 safe-area padding）
        wv.fitsSystemWindows = false
        root.addView(
            wv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
        web = wv
        wv.loadUrl("file:///android_asset/prototype/index.html")
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
        // 全屏沉浸（下滑再上滑时系统栏会重现，这里每次回来都藏一遍）
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.statusBars())
            hide(WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onPause() {
        web?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        runCatching {
            web?.stopLoading()
            web?.loadUrl("about:blank")
            web?.destroy()
        }
        web = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val wv = web
        if (wv != null && wv.canGoBack()) wv.goBack() else finish()
    }
}
