package com.melodyflow.app.data

import android.content.Context
import com.melodyflow.app.model.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** 探测链路上的一个阶段（端点可达 / 搜索 / 取播）。 */
data class ProbeStage(
    val label: String,
    val ok: Boolean,
    val ms: Long,
    /** 附加说明：HTTP 码、异常类型或命中内容。空串表示无需说明。 */
    val note: String = ""
) {
    /** 单阶段摘要，如 `官方端点 342ms` / `齐杰镜像 521`。 */
    val summary: String
        get() = buildString {
            append(label)
            append(' ')
            append(if (ms > 0) "${ms}ms" else "—")
            if (!ok) append(" 失败")
            if (note.isNotEmpty()) {
                append(' ')
                append(note)
            }
        }
}

/** 单个音源的连通性探测结果。 */
data class SourceStatus(
    val source: MusicSource,
    val ok: Boolean,
    val elapsedMs: Long,
    val detail: String,
    /** 分阶段明细；UI 目前只用 [detail]，留着供以后展开显示。 */
    val stages: List<ProbeStage> = emptyList()
) {
    val stateLabel: String get() = if (ok) "连通" else "失败"
}

/**
 * 音源连通性探测。
 *
 * ## 为什么重做（2026-09-25，用户反馈"检测鸡肋"）
 *
 * 旧实现对每个源只做「`search("晴天")` + `getSongUrl`」，有两个硬伤：
 *  1. **会被缓存骗**：`search` 有进程级缓存（`MusicRepository.SEARCH_CACHE_TTL_MS`）。只要该关键词此前搜过，
 *     第二次探测就**一个网络包都不发**，断网 / 端点挂掉照样报「连通」——这是"鸡肋"的根源。
 *     现在探测走 `search(..., bypassCache = true)`，强制真实往返。
 *  2. **没有超时**：某个源 hang 住会把整轮探测拖死，页面上一直转圈。
 *     现在每个阶段都有硬超时（[REACH_TIMEOUT_MS] / [STAGE_TIMEOUT_MS]），超时判失败并标注 `超时`。
 *
 * 另加两点：
 *  - **分阶段结果**：先探"端点可达"再探业务，失败时能直接看出是"域名不通"还是"接口逻辑变了"。
 *    网易云额外单独探一次**齐杰镜像**（用户关注点：换源后镜像是否还活着）。
 *  - **结果 TTL 缓存**：重进页面不用重跑；点「测试」（`forceRefresh = true`）时才真发请求。
 */
object SourceConnectivityProbe {

    private const val PROBE_KEYWORD = "晴天"

    /** 搜索/取播阶段的硬超时。这两步走各自仓库链路（可能含镜像降级），给得宽一些。 */
    private const val STAGE_TIMEOUT_MS = 9_000L

    /** 端点可达阶段（一次 GET，不解析业务）的超时。 */
    private const val REACH_TIMEOUT_MS = 5_000L

    /** 探测结果缓存有效期：这一段时间内重进页面直接复用。 */
    private const val CACHE_TTL_MS = 60_000L

    /** 网易云官方端点（免登录，实测 200 / ~200ms）。 */
    private const val NETEASE_OFFICIAL_PROBE = "https://music.163.com/api/personalized/playlist?limit=1"

    /** 齐杰镜像端点——用户 2026-09-25 换的源，单独探一次以便直接看出它是否还活着。 */
    private const val NETEASE_MIRROR_PROBE = "https://musicapi.qijieya.cn/personalized?limit=1"

    private class Cached(val status: SourceStatus, val at: Long)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Cached>()

    /** 专用探测 client：短超时、跟随 302（meting 的 url 接口就是 302）。不与主链路共用配置。 */
    private val probeClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** 读缓存的探测结果（TTL 内有效），用于进页面时预填，避免"每次都从零转圈"。 */
    fun cached(source: MusicSource): SourceStatus? =
        cache[source.server]
            ?.takeIf { System.currentTimeMillis() - it.at < CACHE_TTL_MS }
            ?.status

    /** 清缓存：[source] 为 null 清全部。 */
    fun invalidate(source: MusicSource? = null) {
        if (source == null) cache.clear() else cache.remove(source.server)
    }

    /**
     * 探测一个源（IO 线程执行）。返回 null 仅当源没有任何实现（封存占位源）。
     *
     * @param forceRefresh true = 忽略结果缓存，真发请求（点击「测试」按钮时）。
     */
    suspend fun probe(
        context: Context,
        source: MusicSource,
        forceRefresh: Boolean = true
    ): SourceStatus? = withContext(Dispatchers.IO) {
        if (!forceRefresh) cached(source)?.let { return@withContext it }

        val repo = MusicRepository.getInstance(context.applicationContext)
        val stages = mutableListOf<ProbeStage>()
        val startedAt = System.currentTimeMillis()

        // ---------- 阶段 1：端点可达（纯 HTTP，不碰业务缓存） ----------
        reachabilityUrls(source).forEach { (label, url) -> stages += reach(url, label) }

        // ---------- 阶段 2：搜索（**禁用缓存**，否则等于没测） ----------
        var firstSongId: String? = null
        var firstSongMid: String? = null
        var firstName = ""

        val searchOutcome = runStage("搜索", STAGE_TIMEOUT_MS) {
            repo.search(PROBE_KEYWORD, source, bypassCache = true)
        }
        var searchStage = searchOutcome.stage
        when (val sr = searchOutcome.value) {
            is ApiResult.Success -> {
                val first = sr.data.firstOrNull()
                if (first == null) {
                    searchStage = searchStage.copy(ok = false, note = "无结果")
                } else {
                    firstSongId = first.id
                    firstSongMid = first.mid
                    firstName = first.name
                    searchStage = searchStage.copy(note = "${sr.data.size} 条")
                }
            }
            is ApiResult.Error -> searchStage = searchStage.copy(
                ok = false,
                note = sr.exception.message?.take(40) ?: "异常"
            )
            is ApiResult.Loading -> searchStage = searchStage.copy(ok = false, note = "加载中")
            null -> Unit // 超时 / 异常：stage 里已带说明
        }
        stages += searchStage

        val playId = firstSongId
        if (playId == null) {
            return@withContext finish(source, false, stages, startedAt)
        }

        // ---------- 阶段 3：取播 ----------
        val playOutcome = runStage("取播", STAGE_TIMEOUT_MS) {
            repo.getSongUrl(playId, source, firstSongMid)
        }
        val url = playOutcome.value
        val hasUrl = !url.isNullOrBlank()
        val playStage = playOutcome.stage.copy(
            ok = hasUrl,
            note = when {
                playOutcome.stage.note.isNotEmpty() -> playOutcome.stage.note
                hasUrl -> firstName.take(18)
                else -> "无地址"
            }
        )
        stages += playStage

        val ok = stages.all { it.ok }
        if (ok) {
            android.util.Log.i("SourceProbe", "${source.server} 探测通过：${stages.joinToString(" | ") { it.summary }}")
        }
        finish(source, ok, stages, startedAt)
    }

    // ============================================================
    // 内部工具
    // ============================================================

    /** 一个阶段的执行结果：值 + 阶段记录。值为 null 表示超时或抛异常。 */
    private class StageOutcome<T>(val value: T?, val stage: ProbeStage)

    /**
     * 跑一个阶段：计时 + 硬超时 + 异常转文案。
     * 调用方不需要自己 try/catch——网络异常在这里统一变成 [ProbeStage.note]。
     */
    private suspend fun <T> runStage(
        label: String,
        timeoutMs: Long,
        block: suspend () -> T
    ): StageOutcome<T> {
        var value: T? = null
        var error: String? = null
        val start = System.currentTimeMillis()
        val finished = withTimeoutOrNull(timeoutMs) {
            try {
                value = block()
            } catch (e: Exception) {
                error = e.javaClass.simpleName + (e.message?.let { ": " + it.take(40) } ?: "")
            }
            true
        }
        val ms = System.currentTimeMillis() - start
        val err = error
        return when {
            finished == null -> StageOutcome(null, ProbeStage(label, false, ms, "超时"))
            err != null -> StageOutcome(null, ProbeStage(label, false, ms, err))
            else -> StageOutcome(value, ProbeStage(label, true, ms))
        }
    }

    /** 汇总成 [SourceStatus] 并入缓存。 */
    private fun finish(
        source: MusicSource,
        ok: Boolean,
        stages: List<ProbeStage>,
        startedAt: Long
    ): SourceStatus {
        val failed = stages.firstOrNull { !it.ok }
        val status = SourceStatus(
            source = source,
            ok = ok,
            elapsedMs = System.currentTimeMillis() - startedAt,
            detail = if (ok) {
                stages.joinToString(" · ") { it.summary }
            } else {
                failed?.let { "${it.label}失败${if (it.note.isEmpty()) "" else "：" + it.note}" } ?: "无可用链路"
            },
            stages = stages
        )
        cache[source.server] = Cached(status, System.currentTimeMillis())
        return status
    }

    /**
     * 各源用于「端点可达」阶段的轻量 URL。返回空列表 = 跳过端点阶段
     * （咪咕等需签名的源，裸 GET 不反映业务可用性，直接交搜索阶段判定）。
     */
    private fun reachabilityUrls(source: MusicSource): List<Pair<String, String>> = when (source) {
        MusicSource.NETEASE -> listOf(
            "官方端点" to NETEASE_OFFICIAL_PROBE,
            "齐杰镜像" to NETEASE_MIRROR_PROBE
        )
        MusicSource.QQ -> listOf("QQ 端点" to "https://u.y.qq.com/cgi-bin/musicu.fcg")
        MusicSource.KUGOU -> listOf(
            "酷狗端点" to "https://songsearch.kugou.com/song_search_v2?keyword=a&page=1&pagesize=1" +
                "&userid=0&clientver=&platform=WebFilter&filter=2&iscorrection=1&privilege_filter=0&area_code=1"
        )
        MusicSource.KUWO -> listOf(
            "酷我端点" to "http://search.kuwo.cn/r.s?client=kt&all=a&pn=0&rn=1&uid=794762570" +
                "&ver=kwplayer_ar_9.2.2.1&vipver=1&show_copyright_off=1&newver=1&ft=music" +
                "&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1"
        )
        MusicSource.BILI -> listOf("B站端点" to "https://api.bilibili.com/x/web-interface/view?aid=1")
        // 咪咕（需签名）/ 汽水（自有链路）/ 自定义 / 封存源：跳过端点阶段
        else -> emptyList()
    }

    /** 一次 GET，只看 HTTP 状态码。2xx/3xx 记可达。 */
    private fun reach(url: String, label: String): ProbeStage {
        val start = System.currentTimeMillis()
        return try {
            var code = -1
            val req = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()
            probeClient.newCall(req).execute().use { code = it.code }
            val ms = System.currentTimeMillis() - start
            ProbeStage(label, code in 200..399, ms, if (code in 200..399) "" else "HTTP $code")
        } catch (e: Exception) {
            ProbeStage(label, false, System.currentTimeMillis() - start, e.javaClass.simpleName)
        }
    }
}
