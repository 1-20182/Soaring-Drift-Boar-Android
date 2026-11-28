package com.melodyflow.app.recommend

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「这首歌最近已经推过」记录（纯计算部分，可 JVM 单测；落盘在 [DailyRecommendCoordinator]）。
 *
 * 为什么需要（2026-11-28 真机取证）：
 * 原实现只排除「听过的」，**不排除「推过但没听的」**。用户对某批候选没兴趣 → 那批歌永远
 * 没进历史 → 第二天照样排在前列。真机量到：同一候选池、仅日种子 +1，
 * 30 首里有 16 首完全相同（Jaccard 0.36），榜首几首跨天不动 —— 这就是「老推同一批」。
 *
 * 现在：每首歌记住「上次出现在今日推荐的日期」，[DEFAULT_WINDOW_DAYS] 天内不再出现。
 * 窗口不宜太长：候选池只有一两百首时，7 天窗口已经把「能推的」压到很少，
 * 靠 [DailyRecommendCoordinator] 自动放宽（凑不满就允许旧歌回来）兜底。
 */
object RecommendHistory {

    /** 默认冷却：最近 7 天推过的不再推（用户口径：同一批别连着来） */
    const val DEFAULT_WINDOW_DAYS = 7

    /** 落盘保留多少天：只为省空间，比窗口长即可（留出调窗口的余地） */
    const val KEEP_DAYS = 28

    /** 上限条数：30 首/天 × 28 天 = 840，收紧到 600 防止 prefs 膨胀 */
    const val MAX_ENTRIES = 600

    /**
     * 取「窗口内推过」的歌曲 id。
     *
     * @param shown songId → 上次推荐日期键（`yyyyMMdd`）
     */
    fun windowIds(
        shown: Map<String, String>,
        todayKey: String,
        windowDays: Int = DEFAULT_WINDOW_DAYS,
    ): Set<String> {
        if (shown.isEmpty()) return emptySet()
        if (windowDays <= 0) return emptySet()
        val today = parseDay(todayKey) ?: return emptySet()
        return shown.asSequence()
            .filter { (_, day) ->
                val d = parseDay(day) ?: return@filter false
                val age = daysBetween(d, today)
                // age < 0（系统时间被调回去）也当作「最近推过」，宁可少推也不要重复
                age <= windowDays
            }
            .mapTo(HashSet()) { it.key }
    }

    /**
     * 记下「今天推了这些」。
     *
     * 同一首歌被再次推荐时**刷新日期**（而不是保留旧日期）—— 冷却永远从最后一次推荐算起。
     */
    fun withToday(
        shown: Map<String, String>,
        ids: Collection<String>,
        todayKey: String,
    ): Map<String, String> {
        if (ids.isEmpty()) return shown
        val out = LinkedHashMap<String, String>(shown.size + ids.size)
        out.putAll(shown)
        ids.forEach { id -> if (id.isNotBlank()) out[id] = todayKey }
        return out
    }

    /** 丢掉超过 [keepDays] 的旧记录，并把总量压到 [MAX_ENTRIES]（保留最近的） */
    fun prune(
        shown: Map<String, String>,
        todayKey: String,
        keepDays: Int = KEEP_DAYS,
        maxEntries: Int = MAX_ENTRIES,
    ): Map<String, String> {
        if (shown.isEmpty()) return shown
        val today = parseDay(todayKey)
        val kept = shown.entries
            .filter { (_, day) ->
                val d = parseDay(day) ?: return@filter false
                today == null || daysBetween(d, today) <= keepDays
            }
            .sortedByDescending { it.value }
            .take(maxEntries)
        return kept.associateTo(LinkedHashMap(kept.size)) { it.key to it.value }
    }

    /** `yyyyMMdd` → Date（本地时区）；畸形值返回 null */
    private fun parseDay(key: String?): Date? {
        if (key.isNullOrBlank() || key.length != 8) return null
        return runCatching {
            SimpleDateFormat("yyyyMMdd", Locale.ROOT).apply { isLenient = false }.parse(key)
        }.getOrNull()
    }

    /** 两个日期键相差几天（同一天 = 0） */
    fun daysBetween(from: Date, to: Date): Int =
        Math.round((to.time - from.time).toDouble() / 86_400_000.0).toInt()

    /** 便捷版：直接比两个 `yyyyMMdd` 键；任一个畸形返回 [Int.MAX_VALUE]（当作「很久以前」） */
    fun daysBetweenKeys(fromKey: String?, toKey: String?): Int {
        val f = parseDay(fromKey) ?: return Int.MAX_VALUE
        val t = parseDay(toKey) ?: return Int.MAX_VALUE
        return daysBetween(f, t)
    }
}
