package com.melodyflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版本与文案一致性单测（2026-10-29 新增）。
 *
 * 历史坑：`versionName` 涨了、更新日志还停在旧版本号，导致「检查更新 / 升级弹窗」展示的
 * 内容和实际版本对不上。这里把三处（versionName / 升级弹窗正文 / 开屏公告）钉在一起。
 *
 * 另按用户要求（2026-10-29）：**每次改动按改动大小提升对应版本号**，且 versionCode 必须与
 * versionName 联动（2.x 线：`31000 + minor*100 + patch`），写错这里直接红。
 */
class ChangelogTest {

    @Test
    fun versionCodeMatchesVersionName() {
        val parts = BuildConfig.VERSION_NAME.split('.')
        assertEquals("versionName 必须是 x.y.z 三段：${BuildConfig.VERSION_NAME}", 3, parts.size)
        val major = parts[0].toInt()
        val minor = parts[1].toInt()
        val patch = parts[2].toInt()
        assertTrue("patch 必须 < 100（否则会撞进下一个小版本）：$patch", patch in 0..99)
        assertTrue("minor 必须 < 100：$minor", minor in 0..99)

        // 2.x 线编码：31000 + minor*100 + patch（2.1.0=31100 / 2.2.0=31200 / 2.2.1=31201 / 2.3.0=31300）
        // 升到 3.0.0（整批换壳/删旧实现）时，这里连同 build.gradle 的编码一起改成 +10000 起。
        if (major == 2) {
            val expected = 31000 + minor * 100 + patch
            assertEquals(
                "versionCode 与 versionName 不匹配：${BuildConfig.VERSION_NAME} 应为 $expected，实际 ${BuildConfig.VERSION_CODE}",
                expected,
                BuildConfig.VERSION_CODE,
            )
        } else {
            // 大版本线变了：必须显式确认编码规则（不允许静默通过）
            assertEquals(
                "大版本线 $major.x 尚未定义 versionCode 编码规则，请同步修改 build.gradle 与本断言",
                -1,
                BuildConfig.VERSION_CODE,
            )
        }
    }

    @Test
    fun `latest release headline matches version name`() {
        assertTrue(
            "LATEST_RELEASE 的第一行必须是 v${BuildConfig.VERSION_NAME} 更新日志…，实际：${Changelog.LATEST_RELEASE.take(40)}",
            Changelog.LATEST_RELEASE.startsWith("v${BuildConfig.VERSION_NAME} 更新日志"),
        )
    }

    @Test
    fun `whats new body is usable text`() {
        assertTrue("更新要点正文不能为空", Changelog.WHATS_NEW_BODY.length > 500)
        // 弹窗里是纯文本渲染，但 Kotlin 源串里出现未转义引号最容易写坏；这里兜一层
        assertFalse(Changelog.WHATS_NEW_BODY.contains("\""))
        // 正文必须真的被拼进完整日志（开屏/关于页）里
        assertTrue(Changelog.LATEST_RELEASE.contains(Changelog.WHATS_NEW_BODY))
    }

    @Test
    fun `whats new covers the release themes`() {
        val body = Changelog.WHATS_NEW_BODY
        // 本版（2.5.6 歌单导入 + 静态封面 + 闪屏收口）的关键主题：一个都不能漏
        // （漏了说明文案和实际改动脱节）。旧版主题随版本下线（2.5.5 的播放历史/1000 等）。
        listOf("导入", "网易云", "M3U", "JSON", "去重", "封面", "闪").forEach {
            assertTrue("更新要点缺少主题：$it", body.contains(it))
        }
        // 结尾必须有版本跃迁说明（具体跨几级由 `version bump is exactly one level` 校验）
        assertTrue(body.contains("→ ${BuildConfig.VERSION_NAME}"))
    }

    @Test
    fun `version bump is exactly one level`() {
        // 「每次改动按改动大小提升对应版本号」的机器守卫：
        // 更新要点结尾必须写「版本 A → B」，B == versionName，且 A→B 只跨一级（MAJOR / MINOR / PATCH）。
        val m = Regex("版本\\s*([0-9]+\\.[0-9]+\\.[0-9]+)\\s*→\\s*([0-9]+\\.[0-9]+\\.[0-9]+)")
            .find(Changelog.WHATS_NEW_BODY)
        assertTrue("更新要点结尾缺少「版本 A → B」行（发版必须写清从哪版升到哪版）", m != null)
        val from = m!!.groupValues[1]
        val to = m.groupValues[2]
        assertEquals("结尾目标版本必须等于 versionName", BuildConfig.VERSION_NAME, to)

        val (fromMajor, fromMinor, fromPatch) = from.split('.').map { it.toInt() }
        val (toMajor, toMinor, toPatch) = to.split('.').map { it.toInt() }
        val oneLevel = (toMajor == fromMajor + 1 && toMinor == 0 && toPatch == 0) || // MAJOR：整套换掉
            (toMajor == fromMajor && toMinor == fromMinor + 1 && toPatch == 0) ||    // MINOR：新增功能/行为变更
            (toMajor == fromMajor && toMinor == fromMinor && toPatch == fromPatch + 1) // PATCH：只修 bug/文案/样式
        assertTrue("版本必须按改动大小只升一级（MAJOR/MINOR/PATCH），实际 $from → $to", oneLevel)
    }

    @Test
    fun `splash announcements mention current version`() {
        assertTrue(Changelog.SPLASH_ANNOUNCEMENT_AFTER.contains(BuildConfig.VERSION_NAME))
        assertTrue(Changelog.SPLASH_ANNOUNCEMENT_BEFORE.contains(BuildConfig.VERSION_NAME))
    }
}
