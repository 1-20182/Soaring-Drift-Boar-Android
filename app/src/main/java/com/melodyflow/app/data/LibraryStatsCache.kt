package com.melodyflow.app.data

import android.content.Context
import com.melodyflow.app.MelodyFlowApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 资料库「我的音乐」两个计数（收藏 / 播放历史）的**进程级缓存**。
 *
 * ## 为什么需要它
 * 计数来自 Room（`SELECT COUNT(*)`），**必然是异步的**。资料库页原先的做法是：
 * ```kotlin
 * var favCount by remember { mutableStateOf(0) }          // 初始值 0
 * LaunchedEffect(Unit) { favCount = repo.getAllFavoritesDirect().size }   // 查完才改
 * ```
 * 两个后果：
 *  1. **数字闪现**：每次进页先渲染「0 首」，查询回来再跳成「55 首」；
 *  2. **每次都重演**：切 Tab 会让页面重建，`remember` 归零 + `LaunchedEffect` 重查 → 闪现再来一遍。
 *  3. `getAllFavoritesDirect().size` 还要把整表实体（含封面 URL 等字段）拉出来只为取个长度。
 *
 * ## 做法
 * 结果放进进程级缓存：
 *  - 页面首次组合时**同步**读到上一次的值 → 同一会话内切 Tab 不再闪现；
 *  - 冷启动由 [prewarm] 在 Splash 展示期预热 → 首次进资料库时通常已有有效值；
 *  - [UNKNOWN] 表示"还不知道"，调用方应显示**不带数字**的文案，而不是 0。
 *
 * 「未知」与「0」必须分开：0 是合法计数（用户真的没有收藏），拿 0 当占位会把"空库"和
 * "还没查完"混成一件事 —— 这正是本 bug 的观感来源。
 */
object LibraryStatsCache {

    /** 尚未加载。刻意用 -1 而非 0（见类注释）。 */
    const val UNKNOWN = -1

    /** 收藏条数；[UNKNOWN] = 还没查过 */
    @Volatile
    var favoriteCount: Int = UNKNOWN
        private set

    /** 播放历史条数；[UNKNOWN] = 还没查过 */
    @Volatile
    var historyCount: Int = UNKNOWN
        private set

    /** 收藏条数（null = 尚未知）。UI 直接把它当"要不要显示数字"的开关。 */
    val favoriteOrNull: Int? get() = favoriteCount.takeIf { it != UNKNOWN }

    /** 播放历史条数（null = 尚未知）。 */
    val historyOrNull: Int? get() = historyCount.takeIf { it != UNKNOWN }

    /**
     * 已知条数时直接写入（例如页面已经把整表读出来了，就不必再为计数多跑一次 COUNT）。
     * 负数忽略 —— 防止把 [UNKNOWN] 写回去。
     */
    fun setFavoriteCount(value: Int) {
        if (value >= 0) favoriteCount = value
    }

    /** 见 [setFavoriteCount]。 */
    fun setHistoryCount(value: Int) {
        if (value >= 0) historyCount = value
    }

    /**
     * 冷启动预热：与 SplashActivity 的展示期重叠，用户进资料库时计数已就绪。
     * 失败静默（保持 [UNKNOWN]，页面随后自行兜底重查），绝不影响启动。
     */
    fun prewarm(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch { refresh(app) }
    }

    /**
     * 查库并刷新缓存。失败**静默保持原值** —— 不会把已有计数打回 [UNKNOWN]，
     * 避免"偶发查询失败 → 数字消失"这种更糟的观感。
     */
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        val repo = runCatching {
            (context.applicationContext as MelodyFlowApp).repository
        }.getOrNull() ?: return@withContext

        val fav = runCatching { repo.getFavoriteCount() }.getOrNull()
        val hist = runCatching { repo.getHistoryCount() }.getOrNull()
        if (fav != null) favoriteCount = fav
        if (hist != null) historyCount = hist
    }
}
