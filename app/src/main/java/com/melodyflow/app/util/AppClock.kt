package com.melodyflow.app.util

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * 全局唯一时钟源（首页「今天」标签 / 今日推荐缓存键 / 开屏问候 共用同一套判断）。
 *
 * 为什么要有这个类（2026-10-29）：
 *  - 之前「今天」被算了三次：Web 前端 `todayLabel()` 用 WebView 的 `new Date()`、
 *    每日推荐缓存用 `DailyRecommendCoordinator.todayKey()` 的 `SimpleDateFormat`、
 *    开屏问候用 `SplashActivity` 里那段 `hour in 5..10` —— 三套规则各算各的。
 *    三者只要有一处时区 / 零点 / 边界差一点，用户就会看到「日期是今天、推荐是昨天的」。
 *  - 现在统一收口到这里：**日（dateKey/dayLabel）、时段（slot）、问候语（greeting）、
 *    距离下一个零点多少毫秒（msUntilNextDay）** 只有这一份实现，其它地方一律调它。
 *
 * 设计约束：
 *  - 每次调用都重新读 [TimeZone.getDefault] 与系统时间 → 改时区 / 改系统时间都能立刻生效，
 *    不会拿进程启动时缓存下来的旧时区（这是「跨天不刷新」类 bug 的常见根因）。
 *  - 不用 `SimpleDateFormat`（非线程安全、且要按 Locale 处理历法）：直接用 [Calendar] 取字段。
 *  - 纯函数式（只读 [nowProvider]），单测可注入固定时间戳。
 */
object AppClock {

    /** 时段编号：清晨 / 下午 / 傍晚 / 深夜（与问候语池的分组一一对应）。 */
    const val SLOT_MORNING = 0
    const val SLOT_AFTERNOON = 1
    const val SLOT_EVENING = 2
    const val SLOT_NIGHT = 3

    /** 每个时段 4 条，共 16 条；开屏与首页同池（同一分钟内启动，两处文案必然一致）。 */
    val GREETING_POOL: List<String> = listOf(
        "早安，新的一天从旋律开始", "清晨的第一首歌，留给温柔", "朝阳正好，戴上耳机出发", "晨光里的你，值得好音乐",
        "午安，用一首歌给下午充电", "午后慢时光，听点轻盈的", "三点钟的困意，交给节奏", "忙碌间隙，让旋律松口气",
        "晚好，今天的歌单为你留着", "傍晚的风，配一首老歌刚好", "下班路上，让音乐陪你", "黄昏时分，听点治愈系",
        "夜深了，给耳朵一点安静", "睡前最后一首，轻一点", "星河低语，晚安曲已就绪", "深夜独处，让旋律接住情绪",
    )

    /** 时段简称（首页日期标签用，短到能塞进一行 eyebrow）。 */
    private val SLOT_NAMES = arrayOf("早安", "午安", "晚好", "深夜")

    private val WEEK_NAMES = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

    /**
     * 时间源。单测注入固定值；真机恒为 [System.currentTimeMillis]。
     * 注意：**不要**在别处缓存 `Calendar` / `TimeZone` / 日期字符串 —— 那就是跨零点不刷新的来由。
     */
    @Volatile
    var nowProvider: () -> Long = { System.currentTimeMillis() }

    fun now(): Long = nowProvider()

    /** 当前默认时区（每次都重新取：用户改时区后立刻生效）。 */
    fun timeZone(): TimeZone = TimeZone.getDefault()

    fun timeZoneId(): String = runCatching { timeZone().id }.getOrDefault("")

    /** 取一个填好 [now] 的 Calendar（Locale 固定 US，避免某些历法 Locale 把年份算成佛历等）。 */
    fun calendar(now: Long = now()): Calendar =
        Calendar.getInstance(timeZone(), Locale.US).apply { timeInMillis = now }

    /** 日键：`yyyyMMdd`（本地时区）。每日推荐缓存键、跨天判定都以它为准。 */
    fun dateKey(now: Long = now()): String {
        val c = calendar(now)
        val year = c.get(Calendar.YEAR)
        val month = c.get(Calendar.MONTH) + 1
        val day = c.get(Calendar.DAY_OF_MONTH)
        return StringBuilder(8)
            .append(year)
            .append(if (month < 10) "0" else "").append(month)
            .append(if (day < 10) "0" else "").append(day)
            .toString()
    }

    /** 首页日期标签：`10月29日 · 周四`。 */
    fun dayLabel(now: Long = now()): String {
        val c = calendar(now)
        return "${c.get(Calendar.MONTH) + 1}月${c.get(Calendar.DAY_OF_MONTH)}日 · ${WEEK_NAMES[c.get(Calendar.DAY_OF_WEEK) - 1]}"
    }

    /** 月日键：`MMdd` 的数字形式（10 月 29 日 → 1029），开屏公告的日期窗口用。 */
    fun monthDayKey(now: Long = now()): Int {
        val c = calendar(now)
        return (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    }

    fun hourOf(now: Long = now()): Int = calendar(now).get(Calendar.HOUR_OF_DAY)

    fun minuteOf(now: Long = now()): Int = calendar(now).get(Calendar.MINUTE)

    /**
     * 时段：05–10 清晨、11–16 下午、17–21 傍晚、其余深夜。
     *
     * 边界取闭区间（5 点整算清晨、22 点整算深夜），与开屏问候、音迹报告保持同一套。
     */
    fun timeSlot(now: Long = now()): Int {
        val hour = hourOf(now)
        return when {
            hour in 5..10 -> SLOT_MORNING
            hour in 11..16 -> SLOT_AFTERNOON
            hour in 17..21 -> SLOT_EVENING
            else -> SLOT_NIGHT
        }
    }

    /** 时段简称：早安 / 午安 / 晚好 / 深夜。 */
    fun slotName(now: Long = now()): String = SLOT_NAMES[timeSlot(now)]

    /**
     * 时段问候语：时段内按 15 分钟换一条（4 条池 / 时段），跨时段立刻换组。
     * 开屏与首页都调这里 → 同一分钟内两处文案必然一致。
     */
    fun greetingLine(now: Long = now()): String {
        val slot = timeSlot(now)
        val idx = slot * 4 + (minuteOf(now) / 15 % 4)
        return GREETING_POOL[idx.coerceIn(0, GREETING_POOL.lastIndex)]
    }

    /**
     * 距离「下一个本地零点」还有多少毫秒（含夏令时/时区变化：按日历翻页算，不用 +24h）。
     * 返回至少 1000ms，调用方可以直接拿去 postDelayed。
     */
    fun msUntilNextDay(now: Long = now()): Long {
        val next = calendar(now).apply {
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return (next.timeInMillis - now).coerceAtLeast(1000L)
    }
}
