package com.melodyflow.app.model

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArrayList

// 音源封存单一开关（2026-08-13 Round 8，可配置重开：移除某项即恢复）：
// 被封存的源不出现在源选择器、不可被设为当前源（升级前已选的封存源回退网易云）。
// 保留可见：NETEASE / QQ / KUGOU（产品决策）。
val SEALED_SOURCES: Set<String> = setOf("migu", "bilibili", "audius", "radio", "qishui")

// 音乐源枚举
enum class MusicSource(val server: String, val displayName: String) {
    NETEASE("netease", "网易云音乐"),
    QQ("tencent", "QQ音乐"),
    QISHUI("qishui", "汽水音乐"),
    KUGOU("kugou", "酷狗音乐"),
    // ponytail: migu 经 qijieya Meting 验证可用（search/url/lrc 正常，pic 404 降级）。
    // kuwo/baidu 在公网 Meting 源不可用，不加死源。
    MIGU("migu", "咪咕音乐"),
    // G5: B站音源——视频当音乐（翻唱/同人/纯音乐/现场），BiliApi 直连（不走 Meting）
    BILI("bilibili", "B站音乐"),
    // Round 8: 占位封存源（无实现/未接入），保留枚举以承载封存逻辑与回归测试
    AUDIUS("audius", "Audius"),
    RADIO("radio", "电台");

    /** 是否被封存：封存源不出现在选择器、不可被设为当前源 */
    val isSealed: Boolean get() = server in SEALED_SOURCES
}

// 音乐源管理器
object MusicSourceManager {
    private const val PREFS_NAME = "music_source"
    private const val KEY_CURRENT_SOURCE = "current_source"
    
    private var prefs: SharedPreferences? = null
    private val listeners = CopyOnWriteArrayList<(MusicSource) -> Unit>()
    
    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    
    /** 源选择器可见源：仅保留源（未封存），保持枚举声明顺序 */
    fun getVisibleSources(): List<MusicSource> = MusicSource.entries.filter { !it.isSealed }

    /** 该源是否可选（封存源不可选） */
    fun isSourceSelectable(source: MusicSource): Boolean = !source.isSealed

    fun getCurrentSource(): MusicSource {
        val sourceName = prefs?.getString(KEY_CURRENT_SOURCE, MusicSource.NETEASE.name) ?: MusicSource.NETEASE.name
        val source = try {
            MusicSource.valueOf(sourceName)
        } catch (e: Exception) {
            MusicSource.NETEASE
        }
        // Round 8: 持久化的当前源若被封存（升级前已选），回退网易云
        return if (source.isSealed) MusicSource.NETEASE else source
    }
    
    fun setCurrentSource(source: MusicSource) {
        // Round 8: 拒绝封存源，保持原值
        if (source.isSealed) return
        prefs?.edit()?.putString(KEY_CURRENT_SOURCE, source.name)?.apply()
        notifyListeners(source)
    }
    
    fun addListener(listener: (MusicSource) -> Unit) {
        listeners.add(listener)
    }
    
    fun removeListener(listener: (MusicSource) -> Unit) {
        listeners.remove(listener)
    }
    
    private fun notifyListeners(source: MusicSource) {
        val snapshot = listeners.toList()
        snapshot.forEach { it.invoke(source) }
    }
    
    fun getOtherSource(source: MusicSource): MusicSource {
        // ponytail: 多源时 getOtherSource 语义不明，只在 URL fallback 时调用，保留 NETEASE<->QQ 互切
        return when (source) {
            MusicSource.NETEASE -> MusicSource.QQ
            MusicSource.QQ -> MusicSource.NETEASE
            MusicSource.QISHUI -> MusicSource.NETEASE
            MusicSource.KUGOU -> MusicSource.NETEASE // 酷狗无 fallback，回退网易云
            MusicSource.MIGU -> MusicSource.NETEASE // 咪咕无直连，回退网易云
            MusicSource.BILI -> MusicSource.NETEASE // G5: B站无跨源歌词/直连，回退网易云
            MusicSource.AUDIUS -> MusicSource.NETEASE // 封存源，无实现，回退网易云
            MusicSource.RADIO -> MusicSource.NETEASE // 封存源，无实现，回退网易云
        }
    }
}
