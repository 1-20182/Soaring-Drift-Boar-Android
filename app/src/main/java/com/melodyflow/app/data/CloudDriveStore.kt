package com.melodyflow.app.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 网盘源数据模型与持久化（计划③）。
 * 用 Gson 序列化列表存入 SharedPreferences，避免手工分隔符转义问题。
 * 明文字符串持久化仅为 MVP；升级路径：迁移到 EncryptedSharedPreferences。
 */
data class CloudSource(
    val name: String,
    val url: String,
    val user: String,
    val pass: String
)

object CloudDriveStore {
    private const val PREFS = "cloud_drive"
    private const val KEY = "sources"
    private val gson = Gson()
    private val type = object : TypeToken<List<CloudSource>>() {}.type

    fun getSources(context: Context): List<CloudSource> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching { gson.fromJson<List<CloudSource>>(raw, type) }.getOrElse { emptyList() }
    }

    fun saveSources(context: Context, list: List<CloudSource>) {
        val json = gson.toJson(list, type)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json).apply()
    }

    fun add(context: Context, s: CloudSource) {
        val list = getSources(context).filter { it.url != s.url && it.name != s.name } + s
        saveSources(context, list)
    }

    fun remove(context: Context, name: String) {
        saveSources(context, getSources(context).filter { it.name != name })
    }
}
