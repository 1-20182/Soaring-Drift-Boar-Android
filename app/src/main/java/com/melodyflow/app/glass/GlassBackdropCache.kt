package com.melodyflow.app.glass

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * v19 玻璃背景缓存。
 *
 * 背景三件套（清晰 / 6px / 40px）按屏幕尺寸生成，且官方渐变不随时间变化，
 * 因此可以在 [MelodyFlowApp.onCreate] 中提前生成并缓存。这样 glass 首页首帧即可
 * 拿到真实背景，避免先出现白色 fallback 卡片、0.5s 后再切换到液态玻璃的问题。
 */
object GlassBackdropCache {

    private data class Key(
        val width: Int,
        val height: Int,
        val sourceIdentity: Int?,
        val vibrant: Boolean,
        val blurPx: Float
    )

    private data class Entry(
        val key: Key,
        val bitmaps: GlassBackdrop.Bitmaps?
    )

    private val mutex = Mutex()
    @Volatile
    private var cached: Entry? = null

    /**
     * 异步预热官方背景（source=null）。应在 [Application.onCreate] 中尽早调用，
     * 不阻塞主线程；glass 首页启动时大概率已准备就绪。
     */
    fun preload(context: Context, scope: CoroutineScope, source: Bitmap? = null, vibrant: Boolean = false) {
        scope.launch(Dispatchers.Default) {
            runCatching { get(context, source, vibrant) }
        }
    }

    /**
     * 同步读取缓存。如缓存未命中则返回 null，调用方可以走自己的异步生成路径。
     * cached 为 @Volatile，直接读取即可，无需持锁。
     */
    fun current(context: Context, source: Bitmap? = null, vibrant: Boolean = false, blurPx: Float = GlassTokens.TonePipeline.BlurPx): GlassBackdrop.Bitmaps? {
        val key = makeKey(context, source, vibrant, blurPx)
        return cached?.takeIf { it.key == key }?.bitmaps
    }

    /**
     * 获取或生成背景三件套。未命中时会在 Dispatchers.Default 中生成。
     */
    suspend fun get(context: Context, source: Bitmap? = null, vibrant: Boolean = false, blurPx: Float = GlassTokens.TonePipeline.BlurPx): GlassBackdrop.Bitmaps? {
        val key = makeKey(context, source, vibrant, blurPx)

        // 1) 快速路径：缓存命中
        mutex.withLock { cached?.takeIf { it.key == key } }?.let { return it.bitmaps }

        // 2) 缓存未命中：后台生成（官方背景通常已由 MelodyFlowApp 预热，这里极少走到）
        val result = withContext(Dispatchers.Default) {
            runCatching { GlassBackdrop.build(key.width, key.height, source, key.vibrant, key.blurPx) }.getOrNull()
        }

        // 3) 写入缓存（允许并发生成时后来者覆盖，结果等价）
        mutex.withLock { cached = Entry(key, result) }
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
