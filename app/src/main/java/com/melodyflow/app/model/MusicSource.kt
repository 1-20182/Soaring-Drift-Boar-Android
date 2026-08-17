package com.melodyflow.app.model

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArrayList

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
    BILI("bilibili", "B站音乐")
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
    
    fun getCurrentSource(): MusicSource {
        val sourceName = prefs?.getString(KEY_CURRENT_SOURCE, MusicSource.NETEASE.name) ?: MusicSource.NETEASE.name
        return try {
            MusicSource.valueOf(sourceName)
        } catch (e: Exception) {
            MusicSource.NETEASE
        }
    }
    
    fun setCurrentSource(source: MusicSource) {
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
        }
    }
}
