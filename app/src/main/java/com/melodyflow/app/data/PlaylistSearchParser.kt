package com.melodyflow.app.data

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.MusicSource

/**
 * 网易云**歌单搜索**（`api/search/get/web?type=1000`）响应解析（纯函数，可 JVM 单测）。
 *
 * 为什么单独抽出来：推荐里的「曲风召回」2026-11-28 起改成**走歌单**（歌单名本身就是曲风标签），
 * 而歌单搜索的 JSON 结构与歌曲搜索完全不同（`result.playlists[]` vs `result.songs[]`）。
 * 解析路径写错的表现是「永远 0 个歌单」—— 真机上排查一次的成本很高（还会被上游 405 限流干扰）。
 */
object PlaylistSearchParser {

    fun parse(body: String, gson: Gson = Gson()): List<Chart> {
        if (body.isBlank()) return emptyList()
        return runCatching {
            val obj = gson.fromJson(
                body.trimStart('\uFEFF', '\uFFFD', ' '),
                JsonObject::class.java,
            ) ?: return emptyList()
            val arr = obj.get("result")?.takeIf { it.isJsonObject }?.asJsonObject
                ?.get("playlists")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: return emptyList()
            arr.mapNotNull { el ->
                val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val id = o.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                Chart(id, name, MusicSource.NETEASE.server).also { chart ->
                    chart.isPlaylist = true
                    o.get("coverImgUrl")?.takeIf { it.isJsonPrimitive }?.asString
                        ?.replace("http://", "https://")
                        ?.let { chart.picUrl = it }
                }
            }
        }.getOrDefault(emptyList())
    }
}
