package com.melodyflow.baselineprofile

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * J3: Baseline Profile 生成器。
 *
 * 运行方式（真机连接，./gradlew.bat :app:generateBaselineProfile）。
 * 覆盖启动热路径：Splash → Main（首页），并遍历底部导航主要 tab。
 * 非关键遍历步骤用 try-catch 保护，避免单个 UI 差异中断整个生成。
 */
@RunWith(AndroidJUnit4::class)
class StartupProfileWriter {

    @get:Rule
    val rule = BaselineProfileRule()

    private val appId = "com.melodyflow.app"

    @Test
    fun generateBaselineProfile() {
        rule.collect(
            packageName = appId,
            profileBlock = {
                pressHome()
                startActivityAndWait(
                    Intent().setComponent(
                        ComponentName(appId, "com.melodyflow.app.ui.SplashActivity")
                    )
                )
                device.wait(
                    Until.hasObject(By.pkg(appId).depth(0)),
                    10_000
                )
                device.waitForIdle()
                Thread.sleep(2_500)

                for (tab in listOf("搜索", "本地音乐", "我的")) {
                    try {
                        if (device.hasObject(By.text(tab))) {
                            device.findObject(By.text(tab)).click()
                            device.waitForIdle()
                            Thread.sleep(1_000)
                        }
                    } catch (_: Throwable) {
                        // 页面结构差异时跳过，不影响 profile 主体
                    }
                }

                try {
                    if (device.hasObject(By.text("首页"))) {
                        device.findObject(By.text("首页")).click()
                        device.waitForIdle()
                        Thread.sleep(1_000)
                    }
                } catch (_: Throwable) {
                    // ignore
                }
            }
        )
    }
}
