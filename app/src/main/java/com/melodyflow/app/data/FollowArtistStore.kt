package com.melodyflow.app.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 关注的艺人本地存储（SharedPreferences + JSON）。
 * 设计稿屏③「资料库 · 更多 · 关注的艺人」与屏⑥「我的」共用。
 * 极光封面色板共 6 组（lga_cover_1~6），accent 记录使用哪一组做头像渐变。
 */
data class FollowedArtist(
    val name: String,
    val addedAt: Long,
    val accent: Int // 0..5，对应封面色板索引
)

object FollowArtistStore {
    private const val PREFS = "melodyflow_followed_artists"
    private const val KEY = "artists"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    fun getFollowed(): List<FollowedArtist> {
        val arr = JSONArray(prefs.getString(KEY, "[]") ?: "[]")
        val list = ArrayList<FollowedArtist>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                FollowedArtist(
                    name = o.getString("name"),
                    addedAt = o.optLong("addedAt", 0),
                    accent = o.optInt("accent", 0)
                )
            )
        }
        return list.sortedByDescending { it.addedAt }
    }

    fun isFollowed(name: String): Boolean = getFollowed().any { it.name == name }

    /** 返回 true 表示新增成功（去重 + 非空）。 */
    fun add(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || isFollowed(n)) return false
        val list = getFollowed().toMutableList()
        list.add(FollowedArtist(n, System.currentTimeMillis(), list.size % 6))
        save(list)
        return true
    }

    fun remove(name: String) {
        save(getFollowed().filter { it.name != name })
    }

    private fun save(list: List<FollowedArtist>) {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(
                JSONObject().apply {
                    put("name", a.name)
                    put("addedAt", a.addedAt)
                    put("accent", a.accent)
                }
            )
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }
}
