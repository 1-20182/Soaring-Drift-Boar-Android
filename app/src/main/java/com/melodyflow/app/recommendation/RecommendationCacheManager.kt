package com.melodyflow.app.recommendation

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.melodyflow.app.model.AIRecommendationSession

/**
 * AI 推荐 24h 磁盘缓存（SharedPreferences + Gson）。
 *
 * 设计要点：
 * - 仅缓存 [RecommendationMode.DAILY]（24h TTL），SIMILAR/RADIO 实时性要求高不缓存。
 * - 按 mode 分桶存储 JSON + 写入时间戳，过期自动清除。
 * - 与 [com.melodyflow.app.recommendation.RecommendationCache]（旧 widget 简易缓存）职责不同，
 *   本类服务于 AI 推荐页的「二次进入秒开 / 避免重复调用 LLM」。
 */
class RecommendationCacheManager private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    /** 读取缓存；非 DAILY 永远返回 null，过期返回 null 并清除。 */
    fun get(mode: RecommendationMode): AIRecommendationSession? {
        if (mode != RecommendationMode.DAILY) return null
        val json = prefs.getString(jsonKey(mode), null) ?: return null
        val ts = prefs.getLong(tsKey(mode), 0L)
        if (System.currentTimeMillis() - ts > TTL_MS) {
            clear(mode)
            return null
        }
        return runCatching {
            gson.fromJson(json, AIRecommendationSession::class.java)
        }.getOrNull()
    }

    /** 写入缓存；非 DAILY 直接忽略。 */
    fun put(mode: RecommendationMode, session: AIRecommendationSession) {
        if (mode != RecommendationMode.DAILY) return
        prefs.edit()
            .putString(jsonKey(mode), gson.toJson(session))
            .putLong(tsKey(mode), System.currentTimeMillis())
            .apply()
    }

    /** 清除指定 mode 的缓存；mode=null 清除全部。 */
    fun clear(mode: RecommendationMode? = null) {
        val ed = prefs.edit()
        if (mode == null) {
            RecommendationMode.values().forEach { m ->
                ed.remove(jsonKey(m)).remove(tsKey(m))
            }
        } else {
            ed.remove(jsonKey(mode)).remove(tsKey(mode))
        }
        ed.apply()
    }

    private fun jsonKey(mode: RecommendationMode) = "cache_${mode.name}_json"
    private fun tsKey(mode: RecommendationMode) = "cache_${mode.name}_ts"

    companion object {
        private const val PREFS_NAME = "ai_rec_cache"
        private const val TTL_MS = 24L * 60 * 60 * 1000 // 24 小时

        @Volatile private var instance: RecommendationCacheManager? = null

        fun getInstance(context: Context): RecommendationCacheManager =
            instance ?: synchronized(this) {
                instance ?: RecommendationCacheManager(context).also { instance = it }
            }
    }
}
