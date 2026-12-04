package com.melodyflow.app.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「更新要点弹窗」判定逻辑单测（2026-10-29）。
 *
 * 用户口径：**版本号往上升 → 自动弹一次；同版本不再弹；首装不弹。**
 * 这里钉死 [WhatsNew.pendingOnLaunch] / [WhatsNew.decideShow] 的纯逻辑，
 * 真机行为（SharedPreferences 存取、桥接调用）由装机验收覆盖。
 */
class WhatsNewTest {

    private val currentCode = 31300
    private val currentName = "2.3.0"

    @Test
    fun `upgrade from older version marks pending`() {
        assertTrue(
            WhatsNew.pendingOnLaunch(
                previousVersionCode = 31200,
                currentVersionCode = currentCode,
                shownVersionName = "",
                currentVersionName = currentName,
            )
        )
    }

    @Test
    fun `same version does not mark pending`() {
        assertFalse(
            WhatsNew.pendingOnLaunch(
                previousVersionCode = currentCode,
                currentVersionCode = currentCode,
                shownVersionName = "",
                currentVersionName = currentName,
            )
        )
    }

    @Test
    fun `fresh install (no previous version) does not pop`() {
        assertFalse(
            WhatsNew.pendingOnLaunch(
                previousVersionCode = 0,
                currentVersionCode = currentCode,
                shownVersionName = "",
                currentVersionName = currentName,
            )
        )
    }

    @Test
    fun `downgrade does not pop`() {
        assertFalse(
            WhatsNew.pendingOnLaunch(
                previousVersionCode = 31400,
                currentVersionCode = currentCode,
                shownVersionName = "",
                currentVersionName = currentName,
            )
        )
    }

    @Test
    fun `already seen this version does not mark pending again`() {
        assertFalse(
            WhatsNew.pendingOnLaunch(
                previousVersionCode = 31200,
                currentVersionCode = currentCode,
                shownVersionName = currentName,
                currentVersionName = currentName,
            )
        )
    }

    @Test
    fun `show only when pending and unseen`() {
        assertTrue(WhatsNew.decideShow(pending = true, shownVersionName = "", currentVersionName = currentName))
        assertTrue(WhatsNew.decideShow(pending = true, shownVersionName = "2.2.0", currentVersionName = currentName))
        assertFalse(WhatsNew.decideShow(pending = false, shownVersionName = "", currentVersionName = currentName))
        assertFalse(WhatsNew.decideShow(pending = true, shownVersionName = currentName, currentVersionName = currentName))
    }
}
