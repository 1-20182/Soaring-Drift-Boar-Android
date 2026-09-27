package com.melodyflow.app.anim

import android.graphics.Rect

/**
 * Phase 3 · 列表封面 → 播放器 Shared Element 补间桥。
 *
 * 列表项被点击时写入「封面 URL + 该封面在屏幕坐标系中的矩形」；PlayerActivity 进场时
 * 消费一次并播放一张瞬时封面从列表位置飞入、放大到英雄封面（coverRingView）的补间。
 * 单例、进程内、轻量；[consume] 即清空，避免 SINGLE_TOP 重复触发导致动画重播。
 */
object SharedCoverBridge {
    @Volatile
    var coverUrl: String? = null

    @Volatile
    var sourceRect: Rect? = null

    fun set(url: String?, rect: Rect?) {
        coverUrl = url
        sourceRect = rect
    }

    fun consume(): Pair<String?, Rect?> {
        val r = coverUrl to sourceRect
        coverUrl = null
        sourceRect = null
        return r
    }

    fun peek(): Pair<String?, Rect?> = coverUrl to sourceRect
}
