package com.melodyflow.app.util

import com.melodyflow.app.model.MusicSource

// token-audit-exempt-begin 身份数据：音源平台品牌色（第三方标识，对齐用户约定），非设计令牌

/**
 * 音源 → (简称, 标记色) 统一映射，供搜索聚合结果/跨源场景做可识别标记。
 * 颜色与简称对齐用户约定（2026-09-21）：QQ=绿『q音』、网易云=红『网易』、酷我=黄『酷我』、
 * 酷狗=蓝『酷狗』、哔哩哔哩=粉『B站』、咪咕=紫、自定义=灰『自定』。
 */
object SourceMarker {
    fun name(source: String?): String? = when (source) {
        "netease" -> "网易"
        "tencent", "qq" -> "q音"
        "kuwo" -> "酷我"
        "kugou" -> "酷狗"
        "bilibili", "bili" -> "B站"
        "migu" -> "咪咕"
        "custom" -> "自定"
        "qishui" -> "汽水"
        else -> null
    }

    fun color(source: String?): Int? = when (source) {
        "netease" -> 0xFFE60026.toInt()
        "tencent", "qq" -> 0xFF2BA24C.toInt()
        "kuwo" -> 0xFFE0A800.toInt()
        "kugou" -> 0xFF2CA2F9.toInt()
        "bilibili", "bili" -> 0xFFFF5B9E.toInt()
        "migu" -> 0xFF8B5CF6.toInt()
        "custom" -> 0xFF8C8C96.toInt()
        else -> null
    }

    fun of(source: String?): Pair<String, Int>? {
        val n = name(source) ?: return null
        return n to (color(source) ?: 0xFF6E6A82.toInt())
    }

    /** 全部可视源的简称，供搜索页切换。 */
    fun allLabels(): List<Pair<String, String>> =
        MusicSource.entries.mapNotNull { src ->
            name(src.server)?.let { "(无需手动维护)" to it }
        }
}
// token-audit-exempt-end