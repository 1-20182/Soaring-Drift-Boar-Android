package com.melodyflow.app.model

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock

/**
 * 音源封存逻辑自检（2026-09-21 青听逆向接入后更新）：
 * - 解封常态可播源：netease / tencent / kugou / bilibili / migu（isSealed=false，可见可选）。\n * - 已关闭（封存）源：kuwo —— v2.0.31「音源收口」按真机实测关闭，不在选择器/聚合里出现。
 * - 仍封存占位源：audius / radio / qishui（无真实可播实现）。
 * - isSealed / getVisibleSources / isSourceSelectable 与封存状态一致。
 * - getCurrentSource 当持久化当前源被封存时回退 NETEASE。
 * - setCurrentSource 拒绝封存源（保持原值）。
 *
 * 纯 JVM 单测：仅 SharedPreferences 用 Mockito mock（isReturnDefaultValues=true 已开），
 * 不依赖网络 / 真机。
 */
class MusicSourceSealTest {

    @Test
    fun sealedSourcesPool_containsOnlyPlaceholderServers() {
        // 封存池仅占位源；netease/tencent 永不封存
        assertTrue(SEALED_SOURCES.containsAll(setOf("audius", "radio", "qishui")))
        assertFalse(SEALED_SOURCES.contains("netease"))
        assertFalse(SEALED_SOURCES.contains("tencent"))
        // 解封的源必须仍在池内常量（用于审计标注），但 isSealed 由 PRESEALED_ONLY 归零
        assertTrue(UNSEALED_USABLE.containsAll(setOf("kugou", "bilibili", "migu")))
    }

    @Test
    fun isSealed_flagsSealedSourcesOnly() {
        // 可播源：网易云 / QQ / 酷狗 / B站 / 咪咕 不可封存；酷我自 v2.0.31 起关闭（封存）
        assertFalse(MusicSource.NETEASE.isSealed)
        assertFalse(MusicSource.QQ.isSealed)
        assertFalse(MusicSource.KUGOU.isSealed)
        assertFalse(MusicSource.BILI.isSealed)
        assertFalse(MusicSource.MIGU.isSealed)
        assertTrue(MusicSource.KUWO.isSealed)
        // 占位源：Audius / 电台 / 汽水 全部封存
        assertTrue(MusicSource.AUDIUS.isSealed)
        assertTrue(MusicSource.RADIO.isSealed)
        assertTrue(MusicSource.QISHUI.isSealed)
    }

    @Test
    fun getVisibleSources_excludesSealed() {
        // 源选择器展示全部可播源 + 自定义源（按枚举声明顺序），不含 Audius/电台/汽水/Audius
        assertEquals(
            listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.CUSTOM, MusicSource.KUGOU, MusicSource.MIGU, MusicSource.BILI),
            MusicSourceManager.getVisibleSources()
        )
    }

    @Test
    fun isSourceSelectable_rejectsSealed() {
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.MIGU))
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.BILI))
        assertFalse(MusicSourceManager.isSourceSelectable(MusicSource.KUWO))
        assertFalse(MusicSourceManager.isSourceSelectable(MusicSource.AUDIUS))
        assertFalse(MusicSourceManager.isSourceSelectable(MusicSource.RADIO))
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.NETEASE))
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.QQ))
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.KUGOU))
    }

    @Test
    fun getCurrentSource_fallsBackToNetEaseWhenPersistedSourceSealed() {
        // 模拟升级前用户已选 RADIO（占位封存源）→ 当前源必须回退 NETEASE
        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.getString("current_source", MusicSource.NETEASE.name)).thenReturn(MusicSource.RADIO.name)
        val context = mock(Context::class.java)
        `when`(context.getSharedPreferences("music_source", Context.MODE_PRIVATE)).thenReturn(prefs)
        MusicSourceManager.init(context)
        assertEquals(MusicSource.NETEASE, MusicSourceManager.getCurrentSource())
    }

    @Test
    fun getCurrentSource_keepsPersistedUnsealedSource() {
        // 持久化解封源（MIGU）→ 原样保留，不回退
        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.getString("current_source", MusicSource.NETEASE.name)).thenReturn(MusicSource.MIGU.name)
        val context = mock(Context::class.java)
        `when`(context.getSharedPreferences("music_source", Context.MODE_PRIVATE)).thenReturn(prefs)
        MusicSourceManager.init(context)
        assertEquals(MusicSource.MIGU, MusicSourceManager.getCurrentSource())
    }

    @Test
    fun setCurrentSource_rejectsSealedSource() {
        // 模拟持久化当前源为空（首次）；尝试切到封存源 RADIO → 被拒绝，不产生写入
        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.getString("current_source", MusicSource.NETEASE.name)).thenReturn(MusicSource.NETEASE.name)
        val context = mock(Context::class.java)
        `when`(context.getSharedPreferences("music_source", Context.MODE_PRIVATE)).thenReturn(prefs)
        MusicSourceManager.init(context)
        MusicSourceManager.setCurrentSource(MusicSource.RADIO)
        org.mockito.Mockito.verify(prefs, org.mockito.Mockito.never()).edit()
        // 封存源被拒后 getCurrentSource 不受影响（mock 恒返回 NETEASE）
        assertEquals(MusicSource.NETEASE, MusicSourceManager.getCurrentSource())
    }
}
