package com.melodyflow.app.baselineprofile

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
 * J3: Baseline Profile 生成器（androidTest 路径）。
 *
 * 运行方式（真机连接）：
 *   1. ./gradlew.bat :app:assembleDebugAndroidTest
 *   2. adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *   3. adb shell am instrument -w -e class com.melodyflow.app.baselineprofile.StartupProfileWriter \
 *        -e androidx.benchmark.profiling.mode method -e no-isolated-storage true \
 *        com.melodyflow.app.test/androidx.test.runner.AndroidJUnitRunner
 *   4. 从设备 pull 生成的 HRF 文件，合并进 app/src/main/baseline-prof.txt
 *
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
                // 1. 冷启动：Splash → Main
                pressHome()
                startActivityAndWait(
                    Intent().setComponent(
                        ComponentName(appId, "com.melodyflow.app.ui.SplashActivity")
                    )
                )
                // 2. 等待应用首帧出现
                device.wait(
                    Until.hasObject(By.pkg(appId).depth(0)),
                    10_000
                )
                // 3. 等待首页数据加载（ViewPager2 + 图表）
                device.waitForIdle()
                Thread.sleep(2_500)

                // 4. 遍历底部导航主要 tab（失败不中断，仅覆盖能到达的页面）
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

                // 5. 回到首页，再次等待稳定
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
