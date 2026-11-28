package com.melodyflow.app.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「最近推过」冷却窗口的计算单测（2026-11-28）。
 *
 * 背景：真机量到「同一候选池、仅日种子 +1」时，30 首里有 16 首完全相同（Jaccard 0.36）——
 * 靠日抖动**压不住**跨天重复，必须真的记住「推过哪些」。
 */
class RecommendHistoryTest {

    @Test
    fun `window_covers_recent_days_only`() {
        val shown = mapOf(
            "today" to "20261128",
            "yesterday" to "20261127",
            "week" to "20261121",   // 7 天前（含）
            "old" to "20261120",    // 8 天前 → 出窗
        )
        val inWindow = RecommendHistory.windowIds(shown, todayKey = "20261128")
        assertTrue("today" in inWindow)
        assertTrue("yesterday" in inWindow)
        assertTrue("week" in inWindow)
        assertTrue("old" !in inWindow)
    }

    @Test
    fun `future_dates_are_treated_as_recent`() {
        // 系统时间被调回过去：当作「刚推过」，宁可少推也不要撞车
        val shown = mapOf("x" to "20261201")
        assertTrue("x" in RecommendHistory.windowIds(shown, todayKey = "20261128"))
    }

    @Test
    fun `malformed_dates_are_ignored`() {
        val shown = mapOf("bad" to "", "bad2" to "2026-11-28")
        assertEquals(emptySet<String>(), RecommendHistory.windowIds(shown, todayKey = "20261128"))
    }

    @Test
    fun `with_today_refreshes_last_shown_date`() {
        val base = mapOf("a" to "20261120")
        val out = RecommendHistory.withToday(base, listOf("a", "b"), "20261128")
        assertEquals("20261128", out["a"])
        assertEquals("20261128", out["b"])
    }

    @Test
    fun `prune_drops_entries_older_than_keep_days`() {
        val shown = mapOf(
            "fresh" to "20261127",
            "stale" to "20260101",
        )
        val pruned = RecommendHistory.prune(shown, todayKey = "20261128", keepDays = 28)
        assertTrue("fresh" in pruned)
        assertTrue("stale" !in pruned)
    }

    @Test
    fun `prune_caps_total_entries_keeping_newest`() {
        val shown = (1..10).associate { "id$it" to "202611%02d".format(it % 28 + 1) }
        val pruned = RecommendHistory.prune(shown, todayKey = "20261128", keepDays = 400, maxEntries = 3)
        assertEquals(3, pruned.size)
    }

    @Test
    fun `days_between_keys_counts_calendar_days`() {
        assertEquals(0, RecommendHistory.daysBetweenKeys("20261128", "20261128"))
        assertEquals(1, RecommendHistory.daysBetweenKeys("20261127", "20261128"))
        assertEquals(7, RecommendHistory.daysBetweenKeys("20261121", "20261128"))
        assertEquals(Int.MAX_VALUE, RecommendHistory.daysBetweenKeys(null, "20261128"))
    }
}
