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
 * 音源封存逻辑自检（配置变更回归）：
 * - SEALED_SOURCES 单一开关：migu/bilibili/audius/radio 被封存；netease/tencent/kugou 保留。
 * - isSealed / getVisibleSources / isSourceSelectable 与开关一致。
 * - getCurrentSource 当持久化当前源被封存时回退 NETEASE（升级前已选封存源不成为活动源）。
 * - setCurrentSource 拒绝封存源（保持原值）。
 *
 * 纯 JVM 单测：仅 SharedPreferences 用 Mockito mock（isReturnDefaultValues=true 已开），
 * 不依赖网络 / 真机。跨源回退（getOtherSource）不在本测试范围。
 */
class MusicSourceSealTest {

    @Test
    fun sealedSources_containsExpectedServers() {
        // 封存集必须包含四个目标 server，且不误封保留源
        assertTrue(SEALED_SOURCES.containsAll(setOf("migu", "bilibili", "audius", "radio")))
        assertFalse(SEALED_SOURCES.contains("netease"))
        assertFalse(SEALED_SOURCES.contains("tencent"))
        assertFalse(SEALED_SOURCES.contains("kugou"))
    }

    @Test
    fun isSealed_flagsSealedSourcesOnly() {
        // 保留源：网易云 / QQ / 酷狗 均不可封存
        assertFalse(MusicSource.NETEASE.isSealed)
        assertFalse(MusicSource.QQ.isSealed)
        assertFalse(MusicSource.KUGOU.isSealed)
        // 封存源：咪咕 / B站 / Audius / 电台 全部封存
        assertTrue(MusicSource.MIGU.isSealed)
        assertTrue(MusicSource.BILI.isSealed)
        assertTrue(MusicSource.AUDIUS.isSealed)
        assertTrue(MusicSource.RADIO.isSealed)
    }

    @Test
    fun getVisibleSources_excludesSealed() {
        // 源选择器只展示保留源，且保持枚举声明顺序
        assertEquals(
            listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUGOU),
            MusicSourceManager.getVisibleSources()
        )
    }

    @Test
    fun isSourceSelectable_rejectsSealed() {
        assertFalse(MusicSourceManager.isSourceSelectable(MusicSource.MIGU))
        assertFalse(MusicSourceManager.isSourceSelectable(MusicSource.BILI))
        assertFalse(MusicSourceManager.isSourceSelectable(MusicSource.AUDIUS))
        assertFalse(MusicSourceManager.isSourceSelectable(MusicSource.RADIO))
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.NETEASE))
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.QQ))
        assertTrue(MusicSourceManager.isSourceSelectable(MusicSource.KUGOU))
    }

    @Test
    fun getCurrentSource_fallsBackToNetEaseWhenPersistedSourceSealed() {
        // 模拟升级前用户已选 MIGU（现被封存）→ 当前源必须回退 NETEASE
        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.getString("current_source", MusicSource.NETEASE.name)).thenReturn(MusicSource.MIGU.name)
        val context = mock(Context::class.java)
        `when`(context.getSharedPreferences("music_source", Context.MODE_PRIVATE)).thenReturn(prefs)
        MusicSourceManager.init(context)
        assertEquals(MusicSource.NETEASE, MusicSourceManager.getCurrentSource())
    }

    @Test
    fun setCurrentSource_rejectsSealedSource() {
        // 持久化当前源为 NETEASE；尝试切到封存源 MIGU → 被拒绝，当前源仍为 NETEASE
        val prefs = mock(SharedPreferences::class.java)
        `when`(prefs.getString("current_source", MusicSource.NETEASE.name)).thenReturn(MusicSource.NETEASE.name)
        val context = mock(Context::class.java)
        `when`(context.getSharedPreferences("music_source", Context.MODE_PRIVATE)).thenReturn(prefs)
        MusicSourceManager.init(context)
        MusicSourceManager.setCurrentSource(MusicSource.MIGU)
        assertEquals(MusicSource.NETEASE, MusicSourceManager.getCurrentSource())
    }
}
