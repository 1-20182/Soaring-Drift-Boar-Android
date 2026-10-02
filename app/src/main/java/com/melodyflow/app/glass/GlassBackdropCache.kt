package com.melodyflow.app.glass

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v19 玻璃背景缓存。
 *
 * 背景两件套（清晰底图 / 预模糊源）按屏幕尺寸生成。默认背景（极浅冷白渐变）与
 * 用户自定义图在会话期内都不随时间变化，因此可以在 [com.melodyflow.app.MelodyFlowApp.onCreate]
 * 中提前生成并缓存 —— 让 glass 首页首帧就能拿到真实背景，避免先出现白色 fallback 卡片。
 *
 * ## 2026-09-28：单条缓存 → LRU 多条目
 *
 * 原实现只有一个 `cached: Entry?` 槽位。后果：**每换一次背景就把上一份挤掉**，
 * 于是「默认渐变 → 自定义图 → 切回默认」这种来回操作每次都要重跑一遍
 * [GlassBackdrop.build]（全屏位图绘制 + 一次全屏 boxBlur，都在几百 ms 量级），
 * 期间主页只能拿 fallbackBaseColor 顶住 —— 用户观感就是切背景时"闪一下 + 卡一下"。
 *
 * 现改为**访问序 LRU**（容量 [MAX_ENTRIES]）：
 * - 三处消费方（主页 / 老层页面 / Application 预热）用同一个 key 命中同一条目；
 * - 默认渐变、自定义图、图片预设最多 3 种背景可同时驻留，来回切换零重建。
 * 容量刻意压得很小 —— 每一条目都是**两张全屏 ARGB_8888**（1080×2400 约 10MB/张），
 * 缓存住 3 条约 60MB 已接近上限，再多就有 OOM 风险。
 */
object GlassBackdropCache {

    private data class Key(
        val width: Int,
        val height: Int,
        val sourceIdentity: Int?,
        val vibrant: Boolean,
        val blurPx: Float
    )

    /** 同时驻留的背景数上限（默认渐变 / 自定义图 / 图片预设，三选足矣）。 */
    private const val MAX_ENTRIES = 3

    private val lock = Any()

    /**
     * 访问序 LinkedHashMap = LRU。`accessOrder = true` 让每次 [Map.get] 都把条目移到队尾，
     * 于是 [removeEldestEntry] 淘汰的永远是**最久未被使用**的那条。
     */
    private val cache = object : LinkedHashMap<Key, GlassBackdrop.Bitmaps?>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, GlassBackdrop.Bitmaps?>): Boolean =
            size > MAX_ENTRIES
    }

    /**
     * 异步预热默认背景（source=null 的极浅冷白渐变）。应在 [com.melodyflow.app.MelodyFlowApp.onCreate]
     * 中尽早调用，不阻塞主线程；glass 首页启动时大概率已准备就绪。
     */
    fun preload(context: Context, scope: CoroutineScope, source: Bitmap? = null, vibrant: Boolean = false) {
        scope.launch(Dispatchers.Default) {
            runCatching { get(context, source, vibrant) }
        }
    }

    /**
     * 同步读取缓存（首帧路径）。未命中返回 null，调用方走自己的异步生成路径。
     * 全程持锁：LinkedHashMap 的访问序变更不是线程安全的。
     */
    fun current(context: Context, source: Bitmap? = null, vibrant: Boolean = false, blurPx: Float = GlassTokens.TonePipeline.BlurPx): GlassBackdrop.Bitmaps? {
        val key = makeKey(context, source, vibrant, blurPx)
        synchronized(lock) {
            // 用 containsKey 区分「未缓存」与「已生成但为 null（生成失败）」：
            // 后者若也走重建路径，会在失败时形成每次遍历都重算的死循环。
            if (!cache.containsKey(key)) return null
            return cache[key]
        }
    }

    /**
     * 获取或生成背景两件套。未命中时在 Dispatchers.Default 中生成。
     */
    suspend fun get(context: Context, source: Bitmap? = null, vibrant: Boolean = false, blurPx: Float = GlassTokens.TonePipeline.BlurPx): GlassBackdrop.Bitmaps? {
        val key = makeKey(context, source, vibrant, blurPx)

        // 1) 快速路径：缓存命中（含失败态，语义同 current()）
        synchronized(lock) {
            if (cache.containsKey(key)) return cache[key]
        }

        // 2) 缓存未命中：后台生成（默认渐变通常已由 MelodyFlowApp 预热，这里极少走到）
        val result = withContext(Dispatchers.Default) {
            runCatching { GlassBackdrop.build(key.width, key.height, source, key.vibrant, key.blurPx) }.getOrNull()
        }

        // 3) 写入缓存（允许并发生成时后来者覆盖，结果等价）
        synchronized(lock) { cache[key] = result }
        return result
    }

    private fun makeKey(context: Context, source: Bitmap?, vibrant: Boolean, blurPx: Float = GlassTokens.TonePipeline.BlurPx): Key {
        val metrics = context.applicationContext.resources.displayMetrics
        return Key(
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            sourceIdentity = source?.let { System.identityHashCode(it) },
            vibrant = vibrant,
            blurPx = blurPx
        )
    }
}
