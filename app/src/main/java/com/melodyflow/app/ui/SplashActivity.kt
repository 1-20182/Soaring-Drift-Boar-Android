package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * 启动页：直接跳转 MainActivity（动画已在历史版本中移除）。
 */
class SplashActivity : AppCompatActivity() {

    private var launched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // ponytail: 如果 Task 中已有 MainActivity（用户从桌面图标恢复后台应用），
        // 直接 finish 自己让系统恢复已有 Task 栈，不重走启动流程
        if (!isTaskRoot) {
            val intent = intent
            if (intent?.action == Intent.ACTION_MAIN || intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true) {
                finish()
                return
            }
        }

        // 深色 window 背景：在系统 Activity 切换动画期间也显示深色，避免白屏闪烁
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF06060E.toInt()))
        // ponytail: 确保窗口绘制优先级高于 MIUI 系统 Activity 切换动画
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = 0xFF06060E.toInt()
        window.navigationBarColor = 0xFF06060E.toInt()

        launchMain()
    }

    private fun launchMain() {
        if (launched) return
        launched = true
        val mainIntent = Intent(this, MainActivity::class.java)
        // ponytail: 转发 deep link（melodyflow://listen?...）给 MainActivity 解析播放
        val original = intent
        if (original?.action == Intent.ACTION_VIEW && original.data != null) {
            mainIntent.action = original.action
            mainIntent.data = original.data
        }
        startActivity(mainIntent)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onBackPressed() {}
}
