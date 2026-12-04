package com.melodyflow.app.model

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArrayList

// 音源封存单一开关（2026-08-13 Round 8，可配置重开：移除某项即恢复）：
// 被封存的源不出现在源选择器、不可被设为当前源（升级前已选的封存源回退网易云）。
// 保留可见：NETEASE / QQ（2026-08-20 起仅这两源真正可播，KUGOU/MIGU 等只做了搜索逻辑、无法稳定播放，一并封存）。
// 2026-09-21 青听逆向接入：kugou/bilibili 已有直连播放实现、migu 走 meting server=migu 可播、
// kuwo 新增 antiserver 直连（实机验证搜索/播放CDN/歌词全通），四源全部解封为「可见可播」常态源。
// 2026-09-28 酷我降级：kuwo 实测直连虽可出链，但用户侧「经常回退报错、播不出来」，故关闭其可见性
// （移出 UNSEALED_USABLE，见下方注释）。
// 仅保留无真实实现的占位源封存：audius/radio（占位空实现）、qishui（汽水依赖 douyin 解析，无人稳定可播）。
val SEALED_SOURCES: Set<String> = setOf("migu", "bilibili", "audius", "radio", "qishui", "kugou", "kuwo")
// ponytail: 常态解封（可见可播）的源。留动态判断而非硬编码集合，便于审计。
// 2026-09-28 关闭酷我（用户口径：酷我直连经常回退报错、无法播放）：
//   从 UNSEALED_USABLE 移除 → kuwo 落入 PRESEALED_ONLY（isSealed=true）→ 不出现在源选择器 /
//   不参与聚合搜索 / 不作为跨源回退目标 / 不参与连通性探测。
//   仅保留 KuWoApi 直连实现与 getSongUrl 的 KUWO 分支，服务**历史歌**（song.source=="kuwo"）兜底，
//   失败时快速跨源回退网易云，不再白等 meting=kuwo。
val UNSEALED_USABLE: Set<String> = setOf("kugou", "bilibili", "migu")
val PRESEALED_ONLY: Set<String> = SEALED_SOURCES - UNSEALED_USABLE

// ponytail: 音源插件市场（2026-08-26，Round 落雪插件）。默认封存但「有真实解析实现」的源可作
// 一键启用的插件音源。AUDIUS/RADIO 是占位空实现，永不开放为插件，保持永久封存。
// 2026-09-21：kugou/migu/bilibili/kuwo 已成为常态解封源，从插件候选移除（插件机制仅服务仍封存的源）。
val PLUGIN_CANDIDATES: Set<String> = setOf("qishui")

// 音乐源枚举
enum class MusicSource(val server: String, val displayName: String) {
    NETEASE("netease", "网易云音乐"),
    QQ("tencent", "QQ音乐"),
    // Route2: 自定义音源——独立可切换源。server 字段作占位，实际 meting server tag 走
    // MusicRepository 的自定义持久值（getCustomServerTag），base URL 已由自定义 meting 前置。
    CUSTOM("custom", "自定义音源"),
    QISHUI("qishui", "汽水音乐"),
    KUGOU("kugou", "酷狗音乐"),
    // ponytail: migu 经 qijieya Meting 验证可用（search/url/lrc 正常，pic 404 降级）。
    // kuwo/baidu 在公网 Meting 源不可用，不加死源。
    MIGU("migu", "咪咕音乐"),
    // G5: B站音源——视频当音乐（翻唱/同人/纯音乐/现场），BiliApi 直连（不走 Meting）
    BILI("bilibili", "B站音乐"),
    // 2026-09-21 青听逆向：酷我直连（搜索 antiserver/播放 CDN/歌词 wapi 均已实机验证可通）
    KUWO("kuwo", "酷我音乐"),
    // Round 8: 占位封存源（无实现/未接入），保留枚举以承载封存逻辑与回归测试
    AUDIUS("audius", "Audius"),
    RADIO("radio", "电台");

    /** 是否被封存：封存源不出现在选择器、不可被设为当前源。
     *  2026-09-21：kugou/bilibili/migu/kuwo 已解封（UNSEALED_USABLE），仅占位源仍封存。 */
    val isSealed: Boolean get() = server in PRESEALED_ONLY

    /** 是否「插件音源」：默认封存、但有真实解析实现，可被用户一键启用为插件 */
    val isPluginCandidate: Boolean get() = server in PLUGIN_CANDIDATES

    /** 该源真实支持的可切换音质档位（(level, 标签)），空列表 = 不支持切换，播放器不显示音质按钮。
     *  level 与 PlaybackQualityStore / 各源 Quality 枚举的 level 字段一致。
     *  2026-09-21：仅酷我直连 antiserver 真支持 mp3/flac 分容器；酷狗/QQ 直连硬编码标准音质、
     *  B站取 DASH 最高音频轨、咪咕无直连播放 —— 均无可切换档位。后续加源音质时在此扩展。 */
    val qualityLevels: List<Pair<String, String>> get() = when (this) {
        MusicSource.KUWO -> listOf(
            "standard" to "标准",
            "lossless" to "无损FLAC",
        )
        else -> emptyList()
    }

    /** 该源是否支持音质切换（qualityLevels 非空才在播放器顶栏渲染音质按钮）。 */
    val supportsQualitySwitch: Boolean get() = qualityLevels.isNotEmpty()

    /**
     * Route2: CUSTOM 源实际请求 meting 用的 server 标签。
     * 自定义服务器是一个 meting 兼容端点，base URL 已由 baseUrlPriority 前置接管，
     * 资源形态与网易云一致（网易元标签），故固定映射为 netease；
     * 其余源就是自身 server 标签。
     */
    val metingServerTag: String get() = if (this == CUSTOM) NETEASE.server else server
}

// 音乐源管理器
object MusicSourceManager {
    private const val PREFS_NAME = "music_source"
    private const val KEY_CURRENT_SOURCE = "current_source"
    private const val KEY_PLUGIN_ENABLED = "plugin_enabled"

    private var prefs: SharedPreferences? = null
    private val listeners = CopyOnWriteArrayList<(MusicSource) -> Unit>()

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        appContext = context.applicationContext
    }

    /** 插件音源是否被用户显式启用（默认未启用；非插件/非封存源恒视为可用） */
    fun isPluginEnabled(source: MusicSource): Boolean {
        if (!source.isSealed) return true
        return prefs?.getStringSet(KEY_PLUGIN_ENABLED, emptySet())?.contains(source.server) ?: false
    }

    /** 开关插件音源：启用后进入可见/可选择/搜索聚合，移除则恢复封存 */
    fun setPluginEnabled(source: MusicSource, enabled: Boolean) {
        if (!source.isSealed) return
        val set = (prefs?.getStringSet(KEY_PLUGIN_ENABLED, emptySet())
            ?: emptySet<String>()).toMutableSet()
        if (enabled) set.add(source.server) else set.remove(source.server)
        prefs?.edit()?.putStringSet(KEY_PLUGIN_ENABLED, set)?.apply()
        notifyListeners(source)
    }

    /** 源选择器可见源：未封存源 + 用户已启用的插件音源，保持枚举声明顺序 */
    fun getVisibleSources(): List<MusicSource> {
        val base = MusicSource.entries.filter { !it.isSealed || isPluginEnabled(it) }
        // 自检过就只暴露可用源（没探测过时 healthy 为 null，不做限制）
        val ctx = appContext ?: return base
        val healthy = SourceHealth.healthyServers(ctx) ?: return base
        val filtered = base.filter { it.server in healthy }
        // 全挂时不要清空列表（否则用户连选择器都打不开）
        return filtered.ifEmpty { base }
    }

    @Volatile
    private var appContext: Context? = null

    /** 该源是否可选（封存且未启用插件的源不可选） */
    fun isSourceSelectable(source: MusicSource): Boolean =
        !source.isSealed || isPluginEnabled(source)

    /** TEMP-MEASURE：仅取证，勿随包发布 */
    private val MEASURE_PIN_SOURCE: MusicSource? = MusicSource.KUWO

    fun getCurrentSource(): MusicSource {
        // TEMP-MEASURE(2026-11-28 第二轮)：网易云搜索被上游 405 限流，取证期间固定酷我直连；取完删除。
        MEASURE_PIN_SOURCE?.let { return it }
        val sourceName = prefs?.getString(KEY_CURRENT_SOURCE, MusicSource.NETEASE.name) ?: MusicSource.NETEASE.name
        val source = try {
            MusicSource.valueOf(sourceName)
        } catch (e: Exception) {
            MusicSource.NETEASE
        }
        // Round 8: 持久化的当前源若被封存且未启用插件（升级前已选），回退网易云
        return if (source.isSealed && !isPluginEnabled(source)) MusicSource.NETEASE else source
    }
    
    fun setCurrentSource(source: MusicSource) {
        // Round 8: 拒绝封存源（含未启用插件的源），保持原值
        if (source.isSealed && !isPluginEnabled(source)) return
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
            // Route2: 自定义源回退网易云（自建 server 不可控，跨源兜底交给稳定源）
            MusicSource.CUSTOM -> MusicSource.NETEASE
            MusicSource.QISHUI -> MusicSource.NETEASE
            MusicSource.KUGOU -> MusicSource.NETEASE // 酷狗无 fallback，回退网易云
            MusicSource.MIGU -> MusicSource.NETEASE // 咪咕无直连，回退网易云
            MusicSource.BILI -> MusicSource.NETEASE // G5: B站无跨源歌词/直连，回退网易云
            MusicSource.KUWO -> MusicSource.NETEASE // 酷我直连失败回退网易云
            MusicSource.AUDIUS -> MusicSource.NETEASE // 封存源，无实现，回退网易云
            MusicSource.RADIO -> MusicSource.NETEASE // 封存源，无实现，回退网易云
        }
    }
}
