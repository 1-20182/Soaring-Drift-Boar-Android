package com.melodyflow.app.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * 全局时钟 [AppClock] 的单测。
 *
 * 覆盖 2026-10-29「主页时钟判断」修复的核心不变量：
 *  - 日期键 / 日期标签 / 月日键都按**本地时区**取（不改时区前提下跨零点要变）；
 *  - 时段边界（04:59 / 05:00 / 10:59 / 11:00 / 16:59 / 17:00 / 21:59 / 22:00）不许有缝；
 *  - 问候语由时段 + 15 分钟粒度决定（同分钟必同句，开屏与首页才能对得上）；
 *  - 距下一个零点的毫秒数（跨天定时器用）永远为正，且 23:59:59 时约 1 秒。
 */
class AppClockTest {

    /** 用默认时区把「年月日时分」构造成时间戳（测试不写死时区，换机器也成立）。 */
    private fun ts(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(TimeZone.getDefault(), Locale.US).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis

    @After
    fun tearDown() {
        // nowProvider 是全局可注入的，测试结束必须还原，避免污染其它用例
        AppClock.nowProvider = { System.currentTimeMillis() }
    }

    @Test
    fun `dateKey uses local calendar day`() {
        assertEquals("20261029", AppClock.dateKey(ts(2026, 10, 29, 0, 0)))
        assertEquals("20261029", AppClock.dateKey(ts(2026, 10, 29, 23, 59)))
        assertEquals("20261030", AppClock.dateKey(ts(2026, 10, 30, 0, 0)))
        assertEquals("20260105", AppClock.dateKey(ts(2026, 1, 5, 12, 0)))
    }

    @Test
    fun `dayLabel renders chinese date and weekday`() {
        // 2026-10-29 是周四
        assertEquals("10月29日 · 周四", AppClock.dayLabel(ts(2026, 10, 29, 12, 22)))
        assertEquals("1月1日 · 周四", AppClock.dayLabel(ts(2026, 1, 1, 0, 30)))
    }

    @Test
    fun `monthDayKey is month times hundred plus day`() {
        assertEquals(1029, AppClock.monthDayKey(ts(2026, 10, 29, 12, 0)))
        assertEquals(105, AppClock.monthDayKey(ts(2026, 1, 5, 12, 0)))
        assertEquals(1201, AppClock.monthDayKey(ts(2026, 12, 1, 0, 0)))
    }

    @Test
    fun `timeSlot boundaries are contiguous`() {
        assertEquals(AppClock.SLOT_NIGHT, AppClock.timeSlot(ts(2026, 10, 29, 4, 59)))
        assertEquals(AppClock.SLOT_MORNING, AppClock.timeSlot(ts(2026, 10, 29, 5, 0)))
        assertEquals(AppClock.SLOT_MORNING, AppClock.timeSlot(ts(2026, 10, 29, 10, 59)))
        assertEquals(AppClock.SLOT_AFTERNOON, AppClock.timeSlot(ts(2026, 10, 29, 11, 0)))
        assertEquals(AppClock.SLOT_AFTERNOON, AppClock.timeSlot(ts(2026, 10, 29, 16, 59)))
        assertEquals(AppClock.SLOT_EVENING, AppClock.timeSlot(ts(2026, 10, 29, 17, 0)))
        assertEquals(AppClock.SLOT_EVENING, AppClock.timeSlot(ts(2026, 10, 29, 21, 59)))
        assertEquals(AppClock.SLOT_NIGHT, AppClock.timeSlot(ts(2026, 10, 29, 22, 0)))
    }

    @Test
    fun `slotName matches slot`() {
        assertEquals("早安", AppClock.slotName(ts(2026, 10, 29, 6, 0)))
        assertEquals("午安", AppClock.slotName(ts(2026, 10, 29, 12, 0)))
        assertEquals("晚好", AppClock.slotName(ts(2026, 10, 29, 19, 0)))
        assertEquals("深夜", AppClock.slotName(ts(2026, 10, 29, 2, 0)))
    }

    @Test
    fun `greeting line is stable within 15 minutes and rotates across slots`() {
        val pool = AppClock.GREETING_POOL
        assertEquals(16, pool.size)

        // 同一时段同 15 分钟内恒定（开屏与首页同一分钟启动 → 必然同一句）
        val a = ts(2026, 10, 29, 12, 0)
        val b = ts(2026, 10, 29, 12, 14)
        assertEquals(AppClock.greetingLine(a), AppClock.greetingLine(b))

        // 15 分钟粒度换一句
        assertEquals(pool[4 + 0], AppClock.greetingLine(ts(2026, 10, 29, 12, 0)))
        assertEquals(pool[4 + 1], AppClock.greetingLine(ts(2026, 10, 29, 12, 15)))
        assertEquals(pool[4 + 2], AppClock.greetingLine(ts(2026, 10, 29, 12, 30)))
        assertEquals(pool[4 + 3], AppClock.greetingLine(ts(2026, 10, 29, 12, 45)))
        // 跨时段回到该时段第一条
        assertEquals(pool[8 + 0], AppClock.greetingLine(ts(2026, 10, 29, 17, 0)))
        // 深夜时段（22:00 之后）：23:30 → 时段 3 + 30/15 = 第 14 条
        assertEquals(pool[12 + 2], AppClock.greetingLine(ts(2026, 10, 29, 23, 30)))
    }

    @Test
    fun `msUntilNextDay is positive and ~24h at midnight`() {
        val atMidnight = ts(2026, 10, 29, 0, 0)
        val ms = AppClock.msUntilNextDay(atMidnight)
        assertEquals(24L * 3600 * 1000, ms)

        val lateNight = ts(2026, 10, 29, 23, 59)
        val msLate = AppClock.msUntilNextDay(lateNight)
        assertTrue("23:59 之后应只剩不到 2 分钟，实际 $msLate", msLate in 1000..120_000)

        // 任意时刻都为正（定时器不能拿到 0/负数，否则会死循环）
        for (hour in 0..23) {
            assertTrue(AppClock.msUntilNextDay(ts(2026, 10, 29, hour, 30)) > 0)
        }
    }

    @Test
    fun `nowProvider is injectable`() {
        val fixed = ts(2026, 10, 29, 12, 22)
        AppClock.nowProvider = { fixed }
        assertEquals("20261029", AppClock.dateKey())
        assertEquals("10月29日 · 周四", AppClock.dayLabel())
        assertEquals("午安", AppClock.slotName())
        assertEquals(fixed, AppClock.now())
    }

    @Test
    fun `timezone id is never blank`() {
        assertTrue(AppClock.timeZoneId().isNotBlank())
    }
}
