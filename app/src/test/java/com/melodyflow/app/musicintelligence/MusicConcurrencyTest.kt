package com.melodyflow.app.musicintelligence

import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 引擎并发健壮性冒烟测试。
 *
 * 验证在**未接入 live 播放前**的线程模型硬化：
 * 多线程同时调用 onPlaybackStateChanged / onVisibilityChanged（模拟未来 MusicService
 * 主线程回调与任何来源的并发调用）不应抛异常、不应死锁、不应泄漏重复循环协程、
 * 停播后必须回落 IDLE。
 */
class MusicConcurrencyTest {

    @Test
    fun `concurrent state changes do not crash or leak loops`() {
        val engine = MusicIntelligenceEngine
        val errors = AtomicInteger()

        val threads = (0 until 4).map { th ->
            Thread {
                try {
                    repeat(300) { k ->
                        // 播放/暂停 + 大量切歌并发轰炸
                        engine.onPlaybackStateChanged(true, "song${(k / 11) % 6}")
                        if (k % 29 == 0) engine.onPlaybackStateChanged(false)
                        if (k % 13 == 0) engine.onVisibilityChanged(screenOn = k % 2 == 0, foreground = true)
                        if (k % 41 == 0) engine.onPlaybackStateChanged(true, "switch$th-$k")
                    }
                } catch (t: Throwable) {
                    errors.incrementAndGet()
                    t.printStackTrace()
                }
            }
        }

        threads.forEach { it.start() }
        threads.forEach { it.join(5_000) }

        // 停播收口
        engine.onPlaybackStateChanged(false)
        var waited = 0
        while (engine.isLoopRunning && waited < 500) { Thread.sleep(10); waited += 10 }

        assertTrue("并发调用引擎抛异常", errors.get() == 0)
        assertTrue("停播后循环协程未退出（泄漏或死锁）", !engine.isLoopRunning)
        assertEquals("停播后应发射 IDLE", 0f, engine.feature.value.energy, 0f)
    }
}