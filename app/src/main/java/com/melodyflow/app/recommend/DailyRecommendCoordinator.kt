package com.melodyflow.app.recommend

import android.content.Context
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.CustomPlaylistRepository
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.db.PlaylistEntity
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.ln

/**
 * 每日推荐编排：画像 → 多路召回 → 本地打分排序 → 每日专属歌单 / 无限续播。
 *
 * 设计要点（2026-10 推荐算法重构）：
 * - **画像以收藏为主**：用户全部收藏按 [TasteProfile.FAVORITE_WEIGHT] 计入歌手亲和度，
 *   再叠加分桶加权播放日志与历史弱信号；
 * - **本地算法主导**：服务端结果（每日推荐 / 热门）只作为候选池，排序完全交给
 *   [DailyRecommendEngine]，服务端顺序仅占极小权重；
 * - **无限续播**：[refill] 复用会话级候选池，播放到队列尾部时无需重新联网即可续上；
 * - **专属歌单**：算法产出的当日歌单整表写入 `playlists` 中 `source=daily` 的歌单；
 * - **「今日」只有一个定义**（2026-10-29）：日期键 / 时段 / 问候统一由 [AppClock] 提供，
 *   本类不再自己 `SimpleDateFormat`；排序额外带当日种子（yyyyMMdd），保证零点后产出的歌
 *   与昨天不同（原实现是确定性排序 → 每天都是同一张表）。
 */
class DailyRecommendCoordinator(private val context: Context) {

    private val repo = MusicRepository.getInstance(context)
    private val db = MusicDatabase.getInstance(context)
    private val playlists = CustomPlaylistRepository(db)

    companion object {
        /** 每日推荐专属歌单名 */
        const val DAILY_PLAYLIST_NAME = "每日推荐"

        const val DEFAULT_TARGET = 30
        const val REFILL_COUNT = 20

        /** 「尝点新东西」默认一批多少首（24 = 40%/40%/20% 各 10/10/5，取整不浪费） */
        const val DEFAULT_EXPLORE = 24

        private const val PREFS = "daily_recommend"
        private const val KEY_DATE = "cache_date"
        private const val KEY_DATA = "cache_data"
        private const val KEY_SIGNATURE = "cache_signature"

        /** 写入缓存时的时区。时区变了「今天」的边界就变了 → 旧缓存必须当过期（否则会拿昨天的表充今天）。 */
        private const val KEY_TZ = "cache_tz"

        /** 当日缓存里的「推荐理由」表（songId → 中文理由），前端一行小字用 */
        private const val KEY_REASONS = "cache_reasons"

        /** 「最近推过」记录：songId → 上次推荐日期（yyyyMMdd），跨天冷却用 */
        private const val KEY_SHOWN = "recent_shown_v2"

        private const val DAY_MS = 24L * 3600 * 1000

        /**
         * 推荐链路取证开关（tag=`RecDiag`）。
         *
         * 开 = 每次生成都打一份「候选池构成 + 排序结果分布 + 次日重排重合度」，
         * 并且**绕过当日缓存**（否则同一天里永远只能看到缓存，拿不到新数据）。
         * 常开时只多几十行日志，但会让当天缓存失效 → 默认 false，
         * 仅做推荐算法取证（`adb logcat -s RecDiag`）时临时改 true 重建。
         */
        const val DIAG_ENABLED = true

        private val DIAG_LOG get() = DIAG_ENABLED

        private const val PROFILE_ARTIST_LIMIT = 20

        /**
         * 歌手召回取画像前几名。
         *
         * 2026-11-28：4 → 7 → **10**。两个原因叠加：
         * ① 画像前几个里曾有三个是「A/B」复合串被当成独立歌手，等于实际只搜到 2~3 个人；
         * ② 单人占位收紧到 3 首/30 首（10%）后，**每个画像歌手最多只能贡献 3 个位子** ——
         *    7 个歌手 × 3 = 21 < 30，剩下 9 个位子只能给「非画像歌手」（曲风召回/补位），
         *    观感就是「对口味比例掉到 40%」。10 个歌手 × 3 = 30 才能把整张表压在对口味候选里。
         * 这些搜索是**并行**发出的，多 3 个约多 0.2~0.4s（整体限时 9s）。
         */
        private const val RECALL_ARTIST_LIMIT = 10

        /**
         * 曲风召回最多用几个标签（每个一次搜索，并行发出，不会串行累加等待）。
         *
         * 2026-11-28：1 → 3。真机画像里只有 5 个歌手时，单靠「歌手名搜索」召回的池子
         * 只覆盖 6 个不同艺人 → 30 个名额必然被这几个人占满（同一歌手 8/30）。
         * 多搜两个曲风标签能把池子扩到「同类但不同人」，配额才真的管得住。
         */
        private const val RECALL_TAG_LIMIT = 3

        /** 少于这个条数的列表（探索批次等）不做单人/同伙硬砍 —— 没有意义也会误伤 */
        private const val MIN_SIZE_FOR_DIVERSITY_CAP = 10

        /** 单人上限 10%（用户口径：同一歌手不超过 10~20%） */
        private const val PERSON_CAP_PERCENT = 10

        /** 「同一伙人」上限 15%（派伟俊 × mac ova seas 这类合作网络） */
        private const val CLUSTER_CAP_PERCENT = 15

        /** 每个曲风标签最多取几个歌单的曲目（每个歌单一次网络请求，并行发出） */
        private const val TAG_PLAYLIST_LIMIT = 2

        /** 每个歌单最多取多少首进候选池（歌单常有上千首，只取前若干） */
        private const val TAG_PLAYLIST_TAKE = 60

        /** 「尝点新东西」在基础召回之外**再多搜几个标签**（真机实测：只搜 1 个标签时同类曲风档只捞到 2 首） */
        private const val EXPLORE_EXTRA_TAG_LIMIT = 2

        /** 历史表只作弱信号：一次「点开过」远弱于一次完整播放，而且只补日志里没有的歌手 */
        private const val HISTORY_WEIGHT = 0.15

        /**
         * 真个性化候选（官方日推 + 私人 FM）至少凑多少首。
         *
         * 私人 FM 单次经常只回 1 首（`/weapi/v1/radio/get` 服务端限流），所以先用日推拉一批；
         * 不足这个数再用 [MusicRepository.getPersonalFmBatch] 循环多拉几次。
         */
        private const val SERVER_PICK_MIN = 12

        /**
         * 播放侧 log 压缩系数（2026-10-30）。
         *
         * 原始加权播放量是无上限的：一个歌手听 40 次就能把收藏侧彻底压死。压缩后
         * 「1 次完整收听 ≈ 8.3」「40 次 ≈ 22.2」，量级与「6 首收藏 × 8.0 = 48」可比，
         * 于是收藏歌手稳定在画像顶端、深度收听的歌手仍有一席之地 —— 两边都不极端。
         */
        private const val PLAY_LOG_SCALE = 6.0

        /**
         * 单歌手原始分占「画像总分」的上限（用户口径：同一个歌手不超过 10~20%，取 15%）。
         *
         * 歌手很少时 15% 数学上不可能（3 个歌手之和恒为 100%），所以下限取「均分」（1/歌手数），
         * 有 7 个以上歌手时 15% 才真正生效。
         */
        private const val MAX_ARTIST_SHARE = 0.15

        // 会话级候选池：首页生成与播放中续播共用，续播不必重新联网召回。
        // 画像指纹变化（收藏增删）时自然失效。
        @Volatile
        private var poolCache: RecallResult? = null

        @Volatile
        private var poolSignature: String = ""

        /**
         * 最近一次生成的推荐理由（songId → 中文理由），供 `Bridge` 拼进 `home.daily[].why`。
         *
         * 放在 companion：`WebPlayerActivity` 每次都是 `DailyRecommendCoordinator(this)` 新建实例，
         * 实例字段活不过那一次调用。
         */
        @Volatile
        private var reasonCache: Map<String, String> = emptyMap()

        /** 读最近一次生成的推荐理由（含当日缓存里存下来的那份）；无则空表。 */
        fun reasonsSnapshot(): Map<String, String> = reasonCache

        /**
         * 「尝点新东西」的会话级缓存：进入页面不重抽，只有点「换一批」([explore] force=true) 才重算。
         * 不落 SharedPreferences —— 探索本来就不该"每天固定一批"（用户口径：手动刷新）。
         */
        @Volatile
        private var exploreCache: ExploreBatch? = null

        /** 今日推荐「换一批」次数：同一天内每次手动刷新都要抽到不同的一批（抖种子用） */
        @Volatile
        private var dailyRefreshNonce: Int = 0

        /**
         * 「曲风标签 → 歌单 id」的会话缓存。
         *
         * 歌单不会一小时一变，但歌单搜索是**最容易被打限流**的接口（真机实测：连点几次
         * 每日推荐就会被上游回 405「操作频繁」，然后整条曲风召回变空）。
         * 缓存 6 小时，一次 App 生命周期内同标签最多请求一次。
         */
        @Volatile
        private var tagPlaylistCache: Map<String, Pair<List<String>, Long>> = emptyMap()

        private const val TAG_PLAYLIST_CACHE_MS = 6L * 3600 * 1000
    }

    // ============================================================
    // 对外入口
    // ============================================================

    /** 生成今日推荐（带当日缓存 + 专属歌单落库）。 */
    suspend fun fetchDaily(target: Int = DEFAULT_TARGET, force: Boolean = false): List<Song> =
        withContext(Dispatchers.IO) {
        // ⚠️ 2026-10-29：本次调用的「今天」只取一次。原实现读缓存用 todayKey()、写缓存到末尾再取
        // 一次 todayKey() —— 跨零点时（23:59 开始算、00:00 才写完）会把**昨天的内容写成今天键下的缓存**，
        // 之后一整天都"合法命中"昨天那张表，重算也救不回来。现在读/写/校验共用同一个 dayKey。
        val dayKey = todayKey()
        val profile = buildProfile()

        // ⚠️ 2026-10-28：原来要求 `cached.size >= target`。候选池不足 30 首时（网络差 / 召回
        // 不全）这条永远不成立 → 每次启动都重算 → 首页要等 8 次搜索网络（实测 1 分钟+）。
        // 现在只要当天有缓存且条数说得过去就直接用，宁可少几首也不再让首屏干等。
        // 负反馈优先级最高：先把不喜欢的剔掉，再判断缓存是否还够用
        val disliked = dislikedIds()
        // 2026-11-28 诊断开关（默认关）：结构化成因日志 + 「次日重排」对照。见 [logDayOverlap]。
        if (DIAG_LOG) android.util.Log.i("RecDiag", "--- fetchDaily force=$force target=$target ---")
        // 2026-10-30：force = 用户点了「换一批」，**绕过当日缓存**重算（用户口径：不指望零点自动换）
        if (!force && !DIAG_LOG) {
            val cached = readCache(profile.signature, dayKey)
            if (cached != null) {
                // ⚠️ 之前只判断"剔除后数量够不够"，返回的却仍是**原缓存**（含不喜欢的那首），
                // 所以怎么点不喜欢都还在。这里先真过滤再判断。
                val filtered = cached.filterNot { it.id in disliked }
                if (filtered.size >= cachedMinimum(target)) {
                    ensureDailyPlaylist(filtered)
                    return@withContext filtered
                }
            }
        }

        // 召回整体限时：宁可先返回已有候选，也不让首页无限等（首次生成曾要 30s+）
        val recall = withTimeoutOrNull(9000L) {
            recallPool(profile)
        } ?: recallPool(profile)
        val relevant = recall.relevant.filterNot { isLocalish(it) }
        val filler = recall.filler.filterNot { isLocalish(it) }
        // 曲风来源标注（歌单名命中的标签）：引擎据此给「名字里没写曲风」的歌打分、写理由
        val tagHints = recall.tagHints
        val pool = (relevant + filler).distinctBy { it.id }
        // ⚠️ 2026-10-28：推荐与收藏重合度过高 —— 根因是原实现只排除「历史」，没排除「收藏」，
        // 而 recall() 又把整份收藏塞进候选池，等于自己把自己推回来。
        // 现在：先排除「收藏 + 历史」；候选不足时才放宽为「只排除收藏」；再不够才允许重播。
        val favoriteIds = profile.favoriteSongs.mapTo(HashSet()) { it.id }
        // 当日种子：同一天内恒定（缓存 / 重算 / 续播一致），换一天整批轮换。
        // 2026-10-30：手动「换一批」时叠加刷新计数 —— 同一天里点几次就换几批（用户要求手动刷新）。
        val seed = if (force) {
            daySeed() + (++dailyRefreshNonce).toLong() * 7919L
        } else {
            daySeed()
        }

        // ---- 选歌：分四轮，越往后越妥协（用户口径：宁可少几首，也别塞不对口味的）----
        // ① 对口味候选 + 「7 天内推过」全排除（主路径）
        // ② 仍不够 → 用泛热门/榜单补位，同样排除最近推过的
        // ③ 仍不够 → 放开「最近推过」（收回去听得早的老歌也比空表强）
        // ④ 仍不够 → 放开「听过的 / 收藏过的」（整套召回都被排空时的兵底）
        // 网络抽风时的兜底（2026-11-28 真机抓到）：搜索接口整条路返回 0 时，候选池只剩「新歌榜」，
        // 推出来就是一张与口味无关的榜单。此时优先复用**上一次成功的推荐列表**（哪怕不是今天），
        // 它至少是按口味算出来的；榜单只作最后的补位。
        var relevantPool = relevant
        if (relevantPool.size < target / 2) {
            val stale = readAnyCache().orEmpty().filterNot { isLocalish(it) }
            if (stale.size > relevantPool.size) {
                android.util.Log.w(
                    "RecDiag",
                    "recall.staleFallback relevant=${relevantPool.size} stale=${stale.size} " +
                        "(搜索接口返回空，改用上次成功的推荐列表)",
                )
                relevantPool = (relevantPool + stale).distinctBy { it.id }
            }
        }

        // 「最近推过」的冷却窗口是自适应的：默认 7 天，但如果池子撑不住（可用候选 < 目标条数），
        // 逐级缩短到 3 天 / 1 天 / 不冷却 —— 宁可少几天不重复，也不要为了不重复去推"听过的"。
        val windowDays = chooseWindowDays(profile, relevantPool, disliked, dayKey, target)
        val recentShown = recentShownInWindow(dayKey, windowDays)
        val pickedRanks = LinkedHashMap<String, RankedSong>()
        fun take(list: List<RankedSong>) {
            list.forEach { item -> pickedRanks.putIfAbsent(item.song.id, item) }
        }
        fun remaining(): Int = target - pickedRanks.size
        /** 把已经选中的 id 还原成 Song（供配额跨档继承） */
        fun songsOf(ids: Set<String>): List<Song> = ids.mapNotNull { pickedRanks[it]?.song }
        fun have(): Set<String> = pickedRanks.keys.toSet()

        // 「同一伙人」聚类只算一次，所有分档共用（每档各自算会导致跨档继承的用量被摊薄）
        val clusterMap = RecommendKeys.clustersOf((relevantPool + filler).distinctBy { it.id })
        val strict = profile.playedIds + favoriteIds + disliked + recentShown
        take(rankTier(relevantPool, profile, strict, remaining(), seed, favoriteIds, tagHints, clusterMap, songsOf(have())))
        // 对口味候选被排空（窗口吃掉了池子 / 画像太窄）时才去拉榜新歌补位，不再一直白拉
        var fillerPool = filler
        if (remaining() > 0 && fillerPool.isEmpty()) {
            fillerPool = withTimeoutOrNull(6000L) { recallCharts() }.orEmpty()
                .filterNot { isLocalish(it) }
            if (DIAG_LOG) {
                android.util.Log.i("RecDiag", "recall.fillerLate size=${fillerPool.size}")
            }
        }
        if (remaining() > 0) take(rankTier(fillerPool, profile, strict + have(), remaining(), seed, favoriteIds, tagHints, clusterMap, songsOf(have())))
        val relaxedRecent = profile.playedIds + favoriteIds + disliked
        if (remaining() > 0) take(rankTier(relevantPool, profile, relaxedRecent + have(), remaining(), seed, favoriteIds, tagHints, clusterMap, songsOf(have())))
        if (remaining() > 0) take(rankTier(fillerPool, profile, relaxedRecent + have(), remaining(), seed, favoriteIds, tagHints, clusterMap, songsOf(have())))
        val noExclude = favoriteIds
        if (remaining() > 0) take(rankTier(relevantPool, profile, noExclude + have(), remaining(), seed, favoriteIds, tagHints, clusterMap, songsOf(have())))
        if (remaining() > 0) take(rankTier(fillerPool, profile, noExclude + have(), remaining(), seed, favoriteIds, tagHints, clusterMap, songsOf(have())))

        var picked = pickedRanks.values.take(target).map { it.song }
        // ---- 最后一道闸：把「单人 10% / 同伙 15%」在**最终列表**上再核一遍 ----
        // 引擎内部的配额会被"填满优先"的逐级放宽稀释（分档补位时尤其明显：
        // 真机实测配置 4 首却出了 5~6 首）。这里用**同一份聚类**在最终表上硬砍，
        // 砍完还不够就带着已选歌再问引擎要一批（配额会被继承），保证口径与报告一致。
        if (target >= MIN_SIZE_FOR_DIVERSITY_CAP) {
            picked = enforceDiversityCaps(
                picked = picked,
                clusterMap = clusterMap,
                // 整数除法 = 向下取整：30 首的 10% = 3 首、15% = 4 首（不能用 ceil 变成 5）
                personCap = maxOf(1, target * PERSON_CAP_PERCENT / 100),
                clusterCap = maxOf(1, target * CLUSTER_CAP_PERCENT / 100),
                topUp = { kept -> 
                    runCatching {
                        DailyRecommendEngine.rankWithReasons(
                            candidates = (relevantPool + fillerPool).distinctBy { it.id },
                            profile = profile,
                            excludedIds = kept.mapTo(HashSet()) { it.id },
                            limit = target - kept.size,
                            daySeed = seed,
                            pickedSoFar = kept,
                            tagHints = tagHints,
                            clusterMap = clusterMap,
                        ).map { it.song }
                    }.getOrDefault(emptyList())
                },
            )
        }
        if (DIAG_LOG) {
            logDayOverlap(relevantPool + fillerPool, profile, seed, target, favoriteIds)
            // 「明天」的真实模拟：把今天推过的 30 首放进冷却窗口后再排一次，
            // 看会不会撞车 / 会不会凑不满（这是 7 天冷却机制的直接验收数字）
            logNextDayOverlap(
                relevant = relevantPool,
                profile = profile,
                seed = seed,
                target = target,
                favoriteIds = favoriteIds,
                disliked = disliked,
                shown = recentShown + picked.map { it.id },
                today = picked.map { it.id }.toSet(),
            )
        }
        if (picked.isNotEmpty()) {
            // 只在「还是同一天」时落缓存：算完已经过了零点就不写（否则又会写出「昨天内容 + 今天键」）
            if (dayKey == todayKey()) {
                writeCache(profile.signature, picked, dayKey, pickedRanks.mapValues { it.value.reason.label })
                recordShown(picked.map { it.id }, dayKey)
            }
            ensureDailyPlaylist(picked)
        }
        reasonCache = pickedRanks.mapValues { it.value.reason.label }
        logPicked(
            picked = picked,
            pool = pool,
            profile = profile,
            tag = "daily.force=$force window=${windowDays}d",
            ranks = pickedRanks,
            tagRecall = recall.tagRecall,
            clusterMap = clusterMap,
        )
        picked
    }

    /**
     * 最终列表上的多样性硬约束：单人 ≤ [personCap]、同一伙人 ≤ [clusterCap]。
     *
     * 为什么要放在这里而不是全交给引擎：引擎内部为了"填满 30 首"会逐级放宽配额，
     * 分档补位时每档各自算均分上限，实测出现过「配置 4 首、结果 5~6 首」。
     * 验收看的是**最终表**，所以最后必须用同一份聚类再核一遍。
     *
     * 砍掉的位子会再问引擎要（[topUp]），且把已选歌作为 `pickedSoFar` 传进去，
     * 所以补上来的歌也不会突破上限；补不满就少几首（上层还有补位池）。
     */
    private fun enforceDiversityCaps(
        picked: List<Song>,
        clusterMap: Map<String, String>,
        personCap: Int,
        clusterCap: Int,
        topUp: (List<Song>) -> List<Song>,
    ): List<Song> {
        fun keepOnly(list: List<Song>): List<Song> {
            val personUsed = HashMap<String, Int>()
            val clusterUsed = HashMap<String, Int>()
            val out = ArrayList<Song>(list.size)
            for (song in list) {
                val people = RecommendKeys.artistParts(song.artist)
                    .ifEmpty { listOf(RecommendKeys.normalizeArtist(song.artist)) }
                if (people.any { (personUsed[it] ?: 0) >= personCap }) continue
                val clusters = RecommendKeys.clustersOfSong(song, clusterMap)
                    .ifEmpty { setOf(RecommendKeys.normalizeArtist(song.artist)) }
                if (clusters.any { (clusterUsed[it] ?: 0) >= clusterCap }) continue
                out += song
                people.forEach { personUsed[it] = (personUsed[it] ?: 0) + 1 }
                clusters.forEach { clusterUsed[it] = (clusterUsed[it] ?: 0) + 1 }
            }
            return out
        }
        val kept = keepOnly(picked)
        if (kept.size == picked.size) return kept
        android.util.Log.i(
            "RecDiag",
            "diversity.trim before=${picked.size} after=${kept.size} personCap=$personCap clusterCap=$clusterCap",
        )
        return keepOnly(kept + topUp(kept))
    }

    /**
     * 一档选歌：先按标准排除集排，不够时两级放宽（与旧实现一致）。
     *
     * 返回带理由的排序结果，调用方负责去重与总数控制。
     */
    private fun rankTier(
        candidates: List<Song>,
        profile: TasteProfile,
        excludedIds: Set<String>,
        target: Int,
        seed: Long,
        favoriteIds: Set<String>,
        tagHints: Map<String, Set<String>> = emptyMap(),
        clusterMap: Map<String, String>? = null,
        // 上层已经排进这张表的歌 —— 配额（歌手/专辑/同曲/单人/同伙）必须一起继承，
        // 否则每开一档配额就从零数，最终「同一人 4 首 / 同一伙 6 首」会突破上限（真机踩过）。
        alreadyPicked: List<Song> = emptyList(),
    ): List<RankedSong> {
        if (target <= 0 || candidates.isEmpty()) return emptyList()
        val out = LinkedHashMap<String, RankedSong>()
        fun run(exclude: Set<String>) {
            if (out.size >= target) return
            DailyRecommendEngine.rankWithReasons(
                candidates = candidates,
                profile = profile,
                excludedIds = exclude,
                limit = target - out.size,
                daySeed = seed,
                pickedSoFar = alreadyPicked + out.values.map { it.song },
                tagHints = tagHints,
                clusterMap = clusterMap,
            ).forEach { out.putIfAbsent(it.song.id, it) }
        }
        run(excludedIds)
        run(favoriteIds + out.keys)
        run(out.keys.toSet())
        return out.values.toList()
    }

    /**
     * 推荐链路取证日志（tag = `RecDiag`）。
     *
     * 2026-11-27：用户反馈「推荐体验不好」，但推荐列表本身不落可读日志 —— 只能看到最终 UI，
     * 看不到「这 30 首是从哪几路召回、重合度多高、有多少是听过的」。这里把每次生成的
     * 候选池构成与最终结果的分布打成结构化行，方便 `adb logcat -s RecDiag` 直接取证。
     * 只在「真正生成」时打（缓存命中不打），量很小。
     */
    /**
     * 跨天重合度对照：同一候选池 + 同一画像，把种子 +1（= 「明天」）再排一次，
     * 计算与当日结果的 Jaccard / 相同歌曲数。
     *
     * 为什么可以这样量：真实「明天」的差别只有两处 —— 候选池重新拉一遍（召回结果高度重叠）
     * 与日种子变化。本地算法里日期只影响种子，所以种子 +1 是跨天重合度的**上界估计**。
     */
    private fun logDayOverlap(
        pool: List<Song>,
        profile: TasteProfile,
        seed: Long,
        target: Int,
        favoriteIds: Set<String>,
    ) {
        runCatching {
            val excluded = profile.playedIds + favoriteIds
            val today = DailyRecommendEngine.rank(pool, profile, excluded, target, daySeed = seed)
            val next = DailyRecommendEngine.rank(pool, profile, excluded, target, daySeed = seed + 1)
            val a = today.mapTo(HashSet()) { it.id }
            val b = next.mapTo(HashSet()) { it.id }
            val inter = a.count { it in b }
            val union = (a + b).size
            android.util.Log.i(
                "RecDiag",
                "dayoverlap today=${a.size} next=${b.size} same=$inter jaccard=" +
                    String.format(Locale.ROOT, "%.2f", if (union == 0) 0.0 else inter.toDouble() / union),
            )
        }
    }

    /**
     * 「明天」模拟：今天推过的歌进入 7 天冷却窗口后，明天还能排出多少、与今天重合多少。
     *
     * 这是跨天重复的**直接验收数字**（无法真的等到明天，就按同一套排除逻辑重排一次）：
     * - `tomorrow` = 明日能排出的条数（< target 说明冷却窗口把候选吃干了，需要放宽）
     * - `same` / `jaccard` = 与今天的重合度（应当接近 0）
     */
    private fun logNextDayOverlap(
        relevant: List<Song>,
        profile: TasteProfile,
        seed: Long,
        target: Int,
        favoriteIds: Set<String>,
        disliked: Set<String>,
        shown: Set<String>,
        today: Set<String>,
    ) {
        runCatching {
            val excluded = profile.playedIds + favoriteIds + disliked + shown
            val tomorrow = rankTier(relevant, profile, excluded, target, seed + 1, favoriteIds)
                .map { it.song.id }
            val a = today
            val b = tomorrow.toSet()
            val inter = a.count { it in b }
            val union = (a + b).size
            android.util.Log.i(
                "RecDiag",
                "nextday today=${a.size} tomorrow=${b.size} same=$inter jaccard=" +
                    String.format(Locale.ROOT, "%.2f", if (union == 0) 0.0 else inter.toDouble() / union),
            )
        }
    }

    private fun logPicked(
        picked: List<Song>,
        pool: List<Song>,
        profile: TasteProfile,
        tag: String,
        ranks: Map<String, RankedSong> = emptyMap(),
        tagRecall: Map<String, Int> = emptyMap(),
        // 必须与引擎**同一份**聚类：日志自己重算一遍会得到不同的族划分，
        // 于是出现「引擎按 4 首限流、日志报 5 首」的口径分裂（真机踩过）。
        clusterMap: Map<String, String>? = null,
    ) {
        runCatching {
            val played = profile.playedIds
            val favIds = profile.favoriteSongs.mapTo(HashSet()) { it.id }
            val profileArtists = profile.artists.mapTo(HashSet()) { RecommendKeys.normalizeArtist(it.name) }
            val favoriteArtists = profile.favoriteArtists.mapTo(HashSet()) {
                RecommendKeys.normalizeArtist(it)
            }
            val tagAffinity = profile.tags.mapTo(HashSet()) { it.name }
            val playedCount = picked.count { it.id in played }
            val favCount = picked.count { it.id in favIds }
            // 2026-11-28：多歌手串必须拆开判——`派伟俊/mac ova seas` 里有我们认识的歌手
            val artistMatch = picked.count { s ->
                RecommendKeys.artistParts(s.artist).any { part -> part in profileArtists }
            }
            val tagMatch = picked.count {
                MusicTagger.tagsOf(it.name, it.album, it.artist).any { t -> t in tagAffinity }
            }
            // ⚠️ 2026-11-28（核验反馈）：两种口径必须分开报，不能拿宽松的那个当成绩。
            // `artistHitFirst` = 每行 §artistHit 字段（只看歌手串的**第一位**）
            // `artistMatchAny` = 任一位合作者在画像里（引擎打分/配额用的口径）
            val artistHitFirst = picked.count { s ->
                RecommendKeys.artistParts(s.artist).firstOrNull()?.let { it in profileArtists } == true
            }
            // 「30 首里到底有几首能对上画像」= 歌手命中 ∪ 曲风命中（按 song.id 去重）
            val profileUnion = picked.count { s ->
                val artistOk = RecommendKeys.artistParts(s.artist).any { it in profileArtists }
                val tagOk = MusicTagger.tagsOf(s.name, s.album, s.artist).any { it in tagAffinity }
                artistOk || tagOk
            }
            val n = picked.size
            val tagRecallText = tagRecall.entries.joinToString("+") { "${it.key}:${it.value}" }
                .ifEmpty { "-" }
            // 「同一伙人」：合作网络聚类后，单族最大占位
            val clusterOf = clusterMap ?: RecommendKeys.clustersOf(pool)
            val clusterCounts = picked
                .flatMap { RecommendKeys.clustersOfSong(it, clusterOf) }
                .groupingBy { it }.eachCount()
            val maxCluster = clusterCounts.maxByOrNull { it.value }
            // 池子里一共几伙人 —— 单人/同伙上限能不能达成，取决于这个数（30 首 ÷ 簇数 是数学下限）
            val distinctClusters = clusterOf.values.toHashSet().size
            val primaryArtists = picked.map { s ->
                RecommendKeys.artistParts(s.artist).firstOrNull().orEmpty()
            }
            // 「同一个人」按每一位合作者计（用户口径的口径），主歌手只作为参考
            val persons = picked.flatMap { RecommendKeys.artistParts(it.artist) }
            val personCounts = persons.groupingBy { it }.eachCount()
            val maxArtistShare = personCounts.values.maxOrNull() ?: 0
            val maxPerson = personCounts.maxByOrNull { it.value }
            val fresh = picked.count { it.id !in played }
            val titles = picked.map { RecommendKeys.baseTitle(it.name) }.distinct().size
            android.util.Log.i(
                "RecDiag",
                "pick.summary[$tag] pool=${pool.size} picked=${picked.size} played=$playedCount fav=$favCount " +
                    // 口径固定（核验要求）：artistHit=主艺人 / artistMatch=任一合作者 / tagMatch=曲风 /
                // profileUnion=歌手∩曲风的并集（按 song.id 去重）
                "artistHit=$artistHitFirst/$n artistMatch=${artistMatch}/${n} " +
                    "tagMatch=$tagMatch/$n profileUnion=$profileUnion/$n " +
                    "tagRecall=[$tagRecallText] fresh=$fresh " +
                    "distinctArtists=${primaryArtists.distinct().size} distinctPeople=${personCounts.size} " +
                    // maxPerson = 按「每一位合作者」计；maxCluster = 按「同一伙人」计（核验要求的那个数）
                    "maxPerson=${maxPerson?.value ?: 0}(${maxPerson?.key ?: "-"}) " +
                    "maxCluster=${maxCluster?.value ?: 0}(${maxCluster?.key ?: "-"}) " +
                    "poolClusters=$distinctClusters " +
                    "distinctTitles=$titles",
            )
            android.util.Log.i(
                "RecDiag",
                "profile artists=" + profile.artists.take(12).joinToString("/") {
                    "${it.name}:${String.format(Locale.ROOT, "%.2f", it.score)}"
                } + " tags=" + profile.tags.joinToString("/") {
                    "${it.name}:${String.format(Locale.ROOT, "%.2f", it.score)}"
                } + " favSongs=${profile.favoriteSongs.size} playedIds=${profile.playedIds.size}",
            )
            val top = primaryArtists.groupingBy { it }.eachCount()
                .entries.sortedByDescending { it.value }.take(8)
                .joinToString(", ") { "${it.key}:${it.value}" }
            android.util.Log.i("RecDiag", "pick.summary[$tag] topArtists=$top")
            picked.forEachIndexed { i, s ->
                val ak = RecommendKeys.artistParts(s.artist).firstOrNull().orEmpty()
                val tags = MusicTagger.tagsOf(s.name, s.album, s.artist)
                android.util.Log.i(
                    "RecDiag",
                    "pick[$tag] #${i + 1} ${s.name} - ${s.artist} | album=${s.album} | src=${s.source} | " +
                        "played=${s.id in played} fav=${s.id in favIds} artistHit=${ak in profileArtists} " +
                        "favArtist=${ak in favoriteArtists} tags=${tags.joinToString("+")} " +
                        "why=${ranks[s.id]?.reason?.key ?: "-"} id=${s.id}",
                )
            }
        }
    }

    /**
     * 无限续播：按同一画像继续产出 [count] 首，排除队列里已有的歌。
     *
     * 优先复用会话候选池（不联网）；池子耗尽时才重新召回。
     */
    suspend fun refill(existingIds: Set<String>, count: Int = REFILL_COUNT): List<Song> =
        withContext(Dispatchers.IO) {
            if (count <= 0) return@withContext emptyList()
            val profile = buildProfile()
            // 召回整体限时：宁可先返回已有候选，也不让首页无限等（首次生成曾要 30s+）
            val recall = withTimeoutOrNull(9000L) {
                recallPool(profile)
            } ?: recallPool(profile)
            // 续播优先用对口味候选，不够再接补位池（真机：池子被已播历史压干时别整段断掉）
            val pool = recall.relevant.filterNot { isLocalish(it) } +
                recall.filler.filterNot { isLocalish(it) }
            if (pool.isEmpty()) return@withContext emptyList()
            val favoriteIds = profile.favoriteSongs.mapTo(HashSet()) { it.id }
            val fresh = DailyRecommendEngine.rank(
                candidates = pool,
                profile = profile,
                excludedIds = existingIds + profile.playedIds + favoriteIds,
                limit = count,
                daySeed = daySeed(),
            )
            if (fresh.isNotEmpty()) return@withContext fresh
            // 池子被「已播历史」压干时放宽一次：允许重播老歌，也好过队列断掉
            DailyRecommendEngine.rank(
                candidates = pool,
                profile = profile,
                excludedIds = existingIds,
                limit = count,
                daySeed = daySeed(),
            )
        }

    // ============================================================
    // 「尝点新东西」（2026-10-30 新增）
    // ============================================================

    /**
     * 平衡推荐：**按档位配额**给歌（熟悉 40% / 同类曲风 40% / 全新 20%），对抗信息茧房。
     *
     * 与 [fetchDaily] 的区别：
     * - 不按「总分」排序，而是先分档、再各取名额（[ExploreEngine] 负责）；
     * - **不落「每日推荐」歌单**，也不写当日缓存 —— 探索是"临时尝鲜"，不该污染主页；
     * - 手动刷新：只有 [force] = true（前端点「换一批」）才重抽，否则复用会话缓存。
     *
     * 排除面比今日推荐更狠：收藏本体 + 听过 + 不喜欢全部不出现（探索应当是"没听过的东西"）；
     * 池子太小导致一半都凑不齐时，退一步允许"很久以前听过的"（总比给一张空表好）。
     */
    suspend fun explore(count: Int = DEFAULT_EXPLORE, force: Boolean = false): ExploreBatch =
        withContext(Dispatchers.IO) {
            if (count <= 0) return@withContext ExploreBatch(emptyList(), 0)
            if (!force) {
                exploreCache?.let { if (it.picks.isNotEmpty()) return@withContext it }
            }

            val profile = buildProfile()
            val pool = withTimeoutOrNull(9000L) {
                recallExplore(profile).filterNot { isLocalish(it) }
            } ?: recallExplore(profile).filterNot { isLocalish(it) }
            if (pool.isEmpty()) {
                val empty = ExploreBatch(emptyList(), 0)
                exploreCache = empty
                return@withContext empty
            }

            val favoriteIds = profile.favoriteSongs.mapTo(HashSet()) { it.id }
            val disliked = dislikedIds()
            // 每次重抽换一个种子：同一天连点两次「换一批」也必须换出不同的歌
            val seed = System.currentTimeMillis() / 1000L

            var batch = ExploreEngine.plan(
                candidates = pool,
                profile = profile,
                excludedIds = favoriteIds + profile.playedIds + disliked,
                limit = count,
                seed = seed,
            )
            if (batch.picks.size < count / 2) {
                // 听得多的人「没听过的」候选很少：放宽到「不排除已听」，至少别让探索页空着
                batch = ExploreEngine.plan(
                    candidates = pool,
                    profile = profile,
                    excludedIds = favoriteIds + disliked,
                    limit = count,
                    seed = seed,
                )
            }
            exploreCache = batch
            batch
        }

    // ============================================================
    // 画像
    // ============================================================

    /** 「不喜欢」的歌曲 id：来自播放页的负反馈，推荐时直接排除。 */
    private fun dislikedIds(): Set<String> = runCatching {
        context.getSharedPreferences("web_dislike", Context.MODE_PRIVATE)
            .getStringSet("ids", emptySet()) ?: emptySet()
    }.getOrDefault(emptySet())


    /** 本地文件（MediaStore / 私有缓存）不参与推荐：它们不是"歌"，只是手机里的音频文件。 */
    private fun isLocalish(song: Song): Boolean {
        val id = song.id
        return id.startsWith("/") || id.startsWith("content:", ignoreCase = true) ||
            id.startsWith("file:", ignoreCase = true) || song.source == "local" || song.source == "cache"
    }

    private suspend fun buildProfile(): TasteProfile {
        val now = System.currentTimeMillis()
        // addedAt DESC → 头部即「最近收藏」，FavoriteSampler 的"头部 3 首"依赖这个顺序
        val favorites = db.favoriteDao().getAllOnce()
        val latestAdded = db.favoriteDao().getLatestAddedAt() ?: 0L

        // 完成度加权：听完 ×2 / 正常 ×1 / 点开就切 ×0.15，再乘时间桶（DAO 侧实数聚合）
        val weighted = db.listeningLogDao().getCompletionWeightedTopArtists(
            since = now - 90 * DAY_MS,
            recentSince = now - 7 * DAY_MS,
            midSince = now - 30 * DAY_MS,
            limit = PROFILE_ARTIST_LIMIT,
        )
        val historyArtists = db.historyDao().getArtistPlayCounts(limit = PROFILE_ARTIST_LIMIT)
        val playedIds = db.historyDao().getAllIdsOnce().toHashSet()

        // 歌手原始分：抽样收藏（最强） + 压缩后的加权播放 + 历史弱信号
        val rawScores = LinkedHashMap<String, Double>()
        val favoriteArtistCounts = LinkedHashMap<String, Int>()

        // ① 收藏：不再"按首数无限累加"，交给 FavoriteSampler 做配额抽样
        //    （每歌手 ≤6 首 / 头部 3 首来自不同歌手 / 尾部 50% 随机 3 首）
        // 2026-11-28：`Song.artist` 是**多歌手拼接串**（`派伟俊/mac ova seas`），
        // 直接拿整串当 key 会把同一个人拆成几条互不相干的画像条目 —— 亲和度被摊薄、
        // 召回还会拿这个复合串去当搜索词。统一拆成「实实在在的歌手」。
        FavoriteSampler.pick(favorites, seed = latestAdded).forEach { favorite ->
            RecommendKeys.artistParts(favorite.artist).forEach { artist ->
                rawScores[artist] = (rawScores[artist] ?: 0.0) + TasteProfile.FAVORITE_WEIGHT
            }
        }
        // 「收藏歌手」集合仍按**全部**收藏统计：抽样只调权重，不改变"这个人我收藏过"这个事实
        favorites.forEach { favorite ->
            RecommendKeys.artistParts(favorite.artist).forEach { artist ->
                favoriteArtistCounts[artist] = (favoriteArtistCounts[artist] ?: 0) + 1
            }
        }

        // ② 播放（隐式信号）：先完成度/时间加权，再 log 压缩 —— 刷榜歌手不再一家独大
        val loggedArtists = HashSet<String>(weighted.size)
        weighted.forEach { item ->
            val parts = RecommendKeys.artistParts(item.artist)
            if (parts.isEmpty()) return@forEach
            val compressed = ln(1.0 + item.weight.coerceAtLeast(0.0)) * PLAY_LOG_SCALE
            parts.forEach { artist ->
                loggedArtists += artist
                rawScores[artist] = (rawScores[artist] ?: 0.0) + compressed
            }
        }

        // ③ 历史（最弱信号）：只补"点开过、但播放日志里没有"的歌手 —— 同一次跳过不再算第二遍
        historyArtists.forEach { item ->
            val parts = RecommendKeys.artistParts(item.artist)
            if (parts.isEmpty() || parts.all { it in loggedArtists }) return@forEach
            parts.forEach part@ { artist ->
                if (artist in loggedArtists) return@part
                rawScores[artist] = (rawScores[artist] ?: 0.0) + item.playCount * HISTORY_WEIGHT
            }
        }

        // ④ 单歌手占比上限：一个人不能吃掉整张画像（用户口径 10~20%，取 15%，下限为均分）
        capArtistShare(rawScores)

        val maxScore = rawScores.values.maxOrNull() ?: 0.0
        val artists = if (maxScore <= 0.0) {
            emptyList()
        } else {
            rawScores.entries
                .sortedByDescending { it.value }
                .take(PROFILE_ARTIST_LIMIT)
                .map {
                    TasteArtist(
                        name = it.key,
                        score = it.value / maxScore,
                        favorite = it.key in favoriteArtistCounts,
                    )
                }
        }

        // ---- 曲风标签画像：把「听谁的歌」扩成「听哪一类歌」 ----
        // 采样来源：收藏（强信号 ×FAVORITE_WEIGHT）+ 历史（弱信号 ×0.5）；
        // 文本取 歌名/专辑/歌手 —— 曲库没有 genre 字段，靠标题里的「民谣/说唱/OST/粤语」等词推断。
        val tagSamples = ArrayList<Pair<Set<String>, Double>>(favorites.size + 120)
        favorites.forEach { f ->
            val tags = MusicTagger.tagsOf(f.name, f.album, f.artist)
            if (tags.isNotEmpty()) tagSamples += tags to MusicTagger.FAVORITE_WEIGHT
        }
        runCatching {
            db.historyDao().getAllOnce().take(120).forEach { h ->
                val tags = MusicTagger.tagsOf(h.name, h.album, h.artist)
                if (tags.isNotEmpty()) tagSamples += tags to 1.0
            }
        }
        val tags = MusicTagger.aggregate(tagSamples)

        return TasteProfile(
            artists = artists,
            tags = tags,
            favoriteArtists = favoriteArtistCounts.keys.toSet(),
            favoriteSongs = favorites.mapNotNull { it.toSongOrNull() },
            playedIds = playedIds,
            signature = buildSignature(favorites.size, latestAdded, favoriteArtistCounts),
        )
    }

    /**
     * 缓存指纹只跟「收藏」走：收藏变了当天立即重算，播放行为变了不重算，
     * 避免听一首歌就把当天歌单换掉。
     */
    private fun buildSignature(
        favoriteCount: Int,
        latestAdded: Long,
        favoriteArtists: Map<String, Int>,
    ): String {
        val artistPart = favoriteArtists.entries.joinToString(",") { "${it.key}:${it.value}" }
        return "$favoriteCount|$latestAdded|$artistPart"
    }

    /**
     * 歌手名归一化：trim + 小写（现在统一走 [RecommendKeys]，本类不再自己实现一份）。
     *
     * ⚠️ 必须和 [DailyRecommendEngine] / [ExploreEngine] 的 `key()` 同口径：用户收藏里
     * 「周杰伦」「周杰伦 」这种带尾空格的数据会把同一个人拆成两个画像条目，权重被摊薄。
     */
    private fun normalizeArtist(value: String?): String = RecommendKeys.normalizeArtist(value)

    /**
     * 单歌手原始分上限（原地修改）。
     *
     * 用户口径：同一个歌手的权重不该超过整体的 10~20%，这里取 [MAX_ARTIST_SHARE] = 15%。
     * 但歌手很少时 15% 在数学上不可能（3 个歌手之和恒为 100%），所以下限取「均分」：
     * 实际上限 = max(15%, 1/歌手数) × 总分。7 个以上歌手时 15% 才真正开始生效。
     *
     * 上限之后再按最大值归一化 —— 于是「刷榜歌手」的亲和度会被压到 1.0 以下，
     * 画像整体变平，顺带也缓解了信息茧房。
     */
    private fun capArtistShare(rawScores: MutableMap<String, Double>) {
        if (rawScores.isEmpty()) return
        val total = rawScores.values.sum()
        if (total <= 0.0) return
        val floorShare = 1.0 / rawScores.size
        val cap = maxOf(MAX_ARTIST_SHARE, floorShare) * total
        for (artist in rawScores.keys.toList()) {
            val value = rawScores[artist] ?: continue
            if (value > cap) rawScores[artist] = cap
        }
    }

    // ============================================================
    // 召回（只提供候选，不决定顺序）
    // ============================================================

    /** 缓存可用下限：目标条数的 60%（30 → 18）。低于这个才重算。 */
    private fun cachedMinimum(target: Int): Int = (target * 6) / 10

    /**
     * 召回结果分两层（2026-11-28）：
     * - [relevant]：与画像相关的候选（收藏歌手 / 曲风标签 / 真个性化推荐）。
     *   推荐主要只从这里选 —— 真机取证显示原实现把「热门」搜索结果也当普通候选，
     *   结果 30 首里只有 5 首能跟画像对上（剩下的是林俊杰/曹格/起风了这类泛热门）。
     * - [filler]：**排在对口味候选之后**的补位池（榜新歌/热歌）。只有 relevant 凑不满
     *   [DailyRecommendCoordinator.DEFAULT_TARGET] 首时才会被用上。
     */
    private data class RecallResult(
        val relevant: List<Song>,
        val filler: List<Song>,
        /** songId → 来源曲风（歌单名命中的标签），供引擎按曲风打分与写理由 */
        val tagHints: Map<String, Set<String>> = emptyMap(),
        /** 曲风标签 → 该标签这一路召回多少首（核验要求：分路命中数必须可见） */
        val tagRecall: Map<String, Int> = emptyMap(),
    ) {
        val all: List<Song> = (relevant + filler).distinctBy { it.id }
    }

    private suspend fun recallPool(profile: TasteProfile): RecallResult {
        poolCache?.let { cached ->
            if (poolSignature == profile.signature) return cached
        }

        val fresh = recall(profile)
        android.util.Log.i(
            "RecDiag",
            "recall.pool relevant=${fresh.relevant.size} filler=${fresh.filler.size} distinct=${fresh.all.size}",
        )
        if (fresh.all.isNotEmpty()) {
            poolCache = fresh
            poolSignature = profile.signature
        }
        return fresh
    }

    /**
     * 「尝点新东西」专用召回：在 [recall] 的基础上**多搜两个曲风标签**。
     *
     * 为什么要单独一份：真机实测只搜 1 个标签时，「同类曲风 · 新人」这一档只捞到 2 首候选，
     * 整档被饿死（配比变成 6/2/16）。多两个标签搜索换来这一档有货，代价是两次并行搜索。
     */
    private suspend fun recallExplore(profile: TasteProfile): List<Song> {
        val base = recall(profile)
        val extraTags = profile.tags
            .drop(RECALL_TAG_LIMIT)
            .take(EXPLORE_EXTRA_TAG_LIMIT)
            .map { it.name }
        if (extraTags.isEmpty()) return base.all
        val extra = coroutineScope {
            extraTags.map { name -> async { recallByTag(name) } }.awaitAll()
        }
        return (base.all + extra.flatten()).distinctBy { it.id }
    }

    /**
     * 多路召回。**每一路都必须能说清「为什么它会合口味」**：
     *
     * ① 画像歌手（[RECALL_ARTIST_LIMIT] 人）：拿歌手名搜索，**再按歌手字段过滤**。
     *    不过滤就会把 `<歌名> (Cover XXX)` / `[Free] XXX Type Beat` / `XXX (Sped Up)`
     *    当候选（真机 30 首里 6 首是同一首的变体）—— 这就是「不对口味 + 重复」的头号来源。
     *    过滤口径与 `MusicRepository.searchArtist()` 一致（该方法本身也是搜索+按歌手字段过滤）；
     *    这里不用它而用 `search()`，是为了保留网易云的封面信息与官方搜索兜底。
     * ② 曲风标签（[RECALL_TAG_LIMIT] 个）：「爱听哪一类」而不是「爱听谁」，
     *    并要求候选本身能打出这个标签，否则搜索结果里混进的无关歌也算「同类曲风」了。
     * ③ 真个性化：**登录网易云时优先用官方日推 / 私人 FM**（`getRecommendSongsWeapi` /
     *    `getPersonalFmBatch`），它们才是「基于我真实收听史」的推荐流；
     *    未登录时只能退到通用日推（旧 163api 镜像，真机实测常返回 0 首）。
     * ④ 补位（榜新歌）：只有前三路凑不满目标条数时才拉，**不再**用 `search("热门")` ——
     *    它返回的是「标题里带热门」的泛热门歌（真机里是林俊杰/曹格/起风了），与口味无关。
     */
    /**
     * 按曲风标签召回：**官方歌单搜索（type=1000）→ 取歌单曲目**，不是拿标签搜歌名。
     *
     * 歌单名本身就是曲风标签（「电子合成器浪潮」「国风纯音乐精选」…），所以按标签搜歌单、
     * 再取整张歌单，得到的是一整片同类曲风，而不是"标题里恰好有这两个字"的零散歌。
     *
     * 只取名字里真的带该标签的歌单（严格），不够 2 个才放宽到搜索结果前 2 个；
     * 曲目照样过质量闸（翻唱/加速/伴奏工程不要）。
     */
    private suspend fun recallByTag(tag: String): List<Song> {
        val now = System.currentTimeMillis()
        val cachedIds = tagPlaylistCache[tag]?.takeIf { now - it.second < TAG_PLAYLIST_CACHE_MS }?.first
        val playlistIds = cachedIds ?: runCatching {
            repo.searchPlaylistsOfficial(tag, limit = 6)
                .sortedByDescending { it.name.contains(tag, ignoreCase = true) }
                .filter { it.name.contains(tag, ignoreCase = true) }
                .ifEmpty { repo.searchPlaylistsOfficial(tag, limit = 2) }
                .take(TAG_PLAYLIST_LIMIT)
                .map { it.id }
        }.getOrDefault(emptyList())
        if (playlistIds.isEmpty()) {
            android.util.Log.i("RecDiag", "recall.tagPlaylist tag=$tag playlists=0 → fallback 关键词搜索")
            return runCatching { repo.search(tag) }.getOrNull()
                .let { (it as? ApiResult.Success)?.data.orEmpty() }
                .filterNot { isLocalish(it) }
                .filterNot { RecommendKeys.isLowQuality(it) }
                .filter { song -> tag in MusicTagger.tagsOf(song.name, song.album, song.artist) }
        }
        tagPlaylistCache = tagPlaylistCache + (tag to (playlistIds to now))
        val tracks = coroutineScope {
            playlistIds.map { id ->
                async {
                    runCatching { repo.getPlaylist(id) }.getOrDefault(emptyList())
                        .take(TAG_PLAYLIST_TAKE)
                }
            }.awaitAll()
        }.flatten()
        val songs = tracks
            .filterNot { isLocalish(it) }
            .filterNot { RecommendKeys.isLowQuality(it) }
            .distinctBy { it.id }
        android.util.Log.i(
            "RecDiag",
            "recall.tagPlaylist tag=$tag playlists=$playlistIds songs=${songs.size} cached=${cachedIds != null}",
        )
        return songs
    }

    private suspend fun recall(profile: TasteProfile): RecallResult {
        val artistNames = profile.artists
            .take(RECALL_ARTIST_LIMIT)
            .map { it.name.trim() }
            .filter { it.isNotBlank() }

        val byArtist = if (artistNames.isEmpty()) {
            emptyList()
        } else {
            coroutineScope {
                artistNames.map { name ->
                    async {
                        runCatching { repo.search(name) }.getOrNull()
                            .let { (it as? ApiResult.Success)?.data.orEmpty() }
                            // 只要这个人自己的歌（合作曲也算），不要同名翻唱 / 伴奏 / Type Beat
                            .filter { song ->
                                !RecommendKeys.isLowQuality(song) &&
                                    RecommendKeys.artistMatches(song.artist, name)
                            }
                    }
                }.awaitAll()
            }
        }
        android.util.Log.i(
            "RecDiag",
            "recall.artist names=${artistNames.joinToString("|")} perSource=${byArtist.map { it.size }}",
        )

        // 曲风召回：**走歌单**，不再拿标签当歌名关键词搜。
        // 原因（2026-11-28 核验）：`search("电子")` 返回的是标题里带「电子」的歌，
        // 真机 30 首里大半是伴奏工程/土味改编，被质量闸挡掉后只剩 2~4 首 →
        // 「爱听电子但电子歌全漏掉」。歌单维度天然是整张都属于这个曲风。
        val tagNames = profile.tags.take(RECALL_TAG_LIMIT).map { it.name }
        val byTag = if (tagNames.isEmpty()) {
            emptyList()
        } else {
            coroutineScope {
                tagNames.map { name -> async { recallByTag(name) } }.awaitAll()
            }
        }
        // 把「这首歌来自哪个曲风歌单」记下来（歌单名就是曲风事实）
        val tagHints = HashMap<String, MutableSet<String>>()
        tagNames.forEachIndexed { index, tag ->
            byTag.getOrNull(index).orEmpty().forEach { song ->
                tagHints.getOrPut(song.id) { LinkedHashSet() } += tag
            }
        }

        val serverPicks = recallServer(artistNames)
        android.util.Log.i(
            "RecDiag",
            "recall.tag names=${tagNames.joinToString("|")} perSource=${byTag.map { it.size }} " +
                "serverPicks=${serverPicks.size} favorites=${profile.favoriteSongs.size}",
        )

        val relevant = buildList {
            addAll(profile.favoriteSongs)
            byArtist.forEach { addAll(it) }
            addAll(serverPicks)
            byTag.forEach { addAll(it) }
        }.filterNot { RecommendKeys.isLowQuality(it) }.distinctBy { it.id }

        // 补位池只在「对口味候选不够 30 首」时才去拉（省一次网络往返，也避免泛热门顶着推荐位）
        val filler = if (relevant.size >= DEFAULT_TARGET) {
            emptyList()
        } else {
            recallCharts().filterNot { RecommendKeys.isLowQuality(it) }
        }
        val tagRecall = tagNames.mapIndexed { index, tag ->
            tag to byTag.getOrNull(index).orEmpty().size
        }.toMap()
        return RecallResult(
            relevant = relevant,
            filler = filler,
            tagHints = tagHints,
            tagRecall = tagRecall,
        )
    }

    /**
     * 真个性化候选：登录时优先官方日推 + 私人 FM，未登录才退到通用日推。
     *
     * 为什么不把它们当唯一来源：私人 FM 一次只回十几首甚至 1 首（需要循环多拉），
     * 而本地排序还要拿画像歌手/标签去撑多样性 —— 三者**通常是候选池的三块**，不是替代关系。
     */
    private suspend fun recallServer(artistNames: List<String>): List<Song> {
        val merged = LinkedHashMap<String, Song>()
        val loggedIn = runCatching {
            com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn()
        }.getOrDefault(false)
        if (loggedIn) {
            runCatching { repo.getRecommendSongsWeapi() }.getOrNull()
                .let { (it as? ApiResult.Success)?.data.orEmpty() }
                .forEach { if (it.id.isNotBlank()) merged.putIfAbsent(it.id, it) }
            if (merged.size < SERVER_PICK_MIN) {
                runCatching { repo.getPersonalFmBatch(SERVER_PICK_MIN, 3) }.getOrNull()
                    .let { (it as? ApiResult.Success)?.data.orEmpty() }
                    .forEach { if (it.id.isNotBlank()) merged.putIfAbsent(it.id, it) }
            }
        }
        if (merged.isEmpty()) {
            // 通用日推（旧镜像）。真机实测常为 0 首，但接口恢复时它是免登录用户唯一的口味源。
            runCatching { repo.getRecommendSongs() }.getOrNull()
                .let { (it as? ApiResult.Success)?.data.orEmpty() }
                .forEach { if (it.id.isNotBlank()) merged.putIfAbsent(it.id, it) }
        }
        android.util.Log.i(
            "RecDiag",
            "recall.server loggedIn=$loggedIn picks=${merged.size} artists=${artistNames.size}",
        )
        return merged.values.toList()
    }

    /**
     * 补位池：网易云「新歌榜」优先（比热歌榜更少“满屏都在放”的老热歌），拉不到再说。
     *
     * 旧实现用 `search("热门")` —— 真机拿到的是标题里带「热门」的歌，与用户口味零关系。
     */
    private suspend fun recallCharts(): List<Song> {
        val charts = runCatching { repo.getCharts() }.getOrDefault(emptyList())
        val newSongChart = charts.firstOrNull { it.name.contains("新歌") } ?: charts.firstOrNull()
        if (newSongChart == null) return emptyList()
        val songs = runCatching { repo.getPlaylist(newSongChart.id) }.getOrDefault(emptyList())
        android.util.Log.i(
            "RecDiag",
            "recall.charts name=${newSongChart.name} songs=${songs.size}",
        )
        return songs.take(60)
    }

    // ============================================================
    // 每日专属歌单
    // ============================================================

    private suspend fun ensureDailyPlaylist(songs: List<Song>) {
        if (songs.isEmpty()) return

        val existing = playlists.getPlaylistsOnce()
            .firstOrNull { it.source == PlaylistEntity.SOURCE_DAILY }

        val playlistId = existing?.id ?: run {
            val name = if (playlists.isNameTaken(DAILY_PLAYLIST_NAME)) {
                "$DAILY_PLAYLIST_NAME · 专属"
            } else {
                DAILY_PLAYLIST_NAME
            }
            playlists.createPlaylist(name, PlaylistEntity.SOURCE_DAILY)
        }

        val currentIds = playlists.getPlaylistSongsAsSong(playlistId).map { it.id }
        if (currentIds == songs.map { it.id }) return

        playlists.replacePlaylistSongs(playlistId, songs)
    }

    // ============================================================
    // 当日缓存
    // ============================================================

    /**
     * 只读「今天已经算好的推荐」，纯本地（SharedPreferences + Gson），毫秒级。
     *
     * 用途（2026-10-28）：首页首帧直接渲染当天结果，**不再先兜底一次收藏随机再替换**。
     * 与 [fetchDaily] 的区别：这里**不校验画像指纹** —— 收藏变了也不该让首页先空一屏，
     * 指纹不匹配只意味着 [fetchDaily] 会重算，重算结果回来再覆盖即可。
     *
     * [dayKey] 由调用方传入「它认定的今天」（默认取当前日期键）：首页判断跨天与读缓存必须同一个键。
     */
    fun readTodayCache(dayKey: String = todayKey()): List<Song>? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!isCacheFresh(prefs, dayKey)) return null
        val json = prefs.getString(KEY_DATA, null) ?: return null
        val songs = com.google.gson.Gson().fromJson(json, Array<Song>::class.java)
            ?.toList()
            ?.takeIf { it.isNotEmpty() }
        if (songs != null) reasonCache = readReasons(prefs)
        songs
    }.getOrNull()

    /**
     * 读**任意一天**的推荐缓存（不看日期/时区/画像指纹）。
     *
     * 唯一用途：搜索接口整条路挂掉时的兜底 —— 用上次成功的推荐列表，
     * 总好过给用户一张与口味无关的「新歌榜」。
     */
    private fun readAnyCache(): List<Song>? = runCatching {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DATA, null) ?: return null
        com.google.gson.Gson().fromJson(json, Array<Song>::class.java)
            ?.toList()
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun readCache(signature: String, dayKey: String = todayKey()): List<Song>? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!isCacheFresh(prefs, dayKey)) return null
        if (prefs.getString(KEY_SIGNATURE, "") != signature) return null
        val json = prefs.getString(KEY_DATA, null) ?: return null
        val songs = com.google.gson.Gson().fromJson(json, Array<Song>::class.java).toList()
        // 首帧直出缓存时也要能显示推荐理由（与缓存同时写入的同一张表）
        reasonCache = readReasons(prefs)
        songs
    }.getOrNull()

    @Suppress("unchecked")
    private fun readReasons(prefs: android.content.SharedPreferences): Map<String, String> = runCatching {
        val json = prefs.getString(KEY_REASONS, null) ?: return emptyMap()
        val map = com.google.gson.Gson().fromJson(json, Map::class.java) as? Map<*, *>
            ?: return emptyMap()
        map.entries
            .mapNotNull { (k, v) ->
                val key = k as? String ?: return@mapNotNull null
                val value = v as? String ?: return@mapNotNull null
                key to value
            }
            .toMap()
    }.getOrDefault(emptyMap())

    private fun writeCache(
        signature: String,
        songs: List<Song>,
        dayKey: String = todayKey(),
        reasons: Map<String, String> = emptyMap(),
    ) {
        if (songs.isEmpty()) return
        runCatching {
            val gson = com.google.gson.Gson()
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_DATE, dayKey)
                .putString(KEY_TZ, AppClock.timeZoneId())
                .putString(KEY_SIGNATURE, signature)
                .putString(KEY_DATA, gson.toJson(songs))
                .putString(KEY_REASONS, gson.toJson(reasons))
                .apply()
        }
    }

    // ============================================================
    // 「最近推过」记录（跨天不重复）
    // ============================================================

    /** 窗口内推过的歌曲 id —— 推荐时先排除，避开「连着几天推同一批」。 */
    private fun recentShownInWindow(dayKey: String, windowDays: Int): Set<String> {
        if (windowDays <= 0) return emptySet()
        return RecommendHistory.windowIds(readShown(), dayKey, windowDays)
    }

    /**
     * 选冷却窗口：7 → 3 → 1 → 0 天，取第一个「排除后还剩得下目标条数」的档。
     *
     * 为什么要自适应：真机画像只有 5~7 个歌手时，一次召回也就一百多首；
     * 7 天窗口要把 210 首挡在外面 —— 数学上不可能，硬撑的结果只能是"为了不重复去推听过的歌"。
     * 宁可缩短窗口，也不要让推荐退化成"反正都听过了"。
     */
    private fun chooseWindowDays(
        profile: TasteProfile,
        relevant: List<Song>,
        disliked: Set<String>,
        dayKey: String,
        target: Int,
    ): Int {
        val favorites = profile.favoriteSongs.mapTo(HashSet()) { it.id }
        val baseExcluded = profile.playedIds + favorites + disliked
        val candidates = relevant.filterNot { it.id in baseExcluded }
        if (candidates.size < target) return 0
        val today = todayKey()
        for (days in intArrayOf(RecommendHistory.DEFAULT_WINDOW_DAYS, 3, 1)) {
            val shown = if (dayKey == today) recentShownInWindow(dayKey, days) else emptySet()
            val left = candidates.count { it.id !in shown }
            if (DIAG_LOG) {
                android.util.Log.i("RecDiag", "window.days=$days candidates=${candidates.size} left=$left")
            }
            if (left >= target) return days
        }
        return 0
    }

    @Suppress("unchecked")
    private fun readShown(): Map<String, String> = runCatching {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SHOWN, null) ?: return emptyMap()
        val map = com.google.gson.Gson().fromJson(json, Map::class.java) as? Map<*, *>
            ?: return emptyMap()
        map.entries
            .mapNotNull { (k, v) ->
                val key = k as? String ?: return@mapNotNull null
                val value = v as? String ?: return@mapNotNull null
                key to value
            }
            .toMap()
    }.getOrDefault(emptyMap())

    /** 记下今天推了哪些歌（并随手清掉过期条目）。 */
    private fun recordShown(ids: Collection<String>, dayKey: String) {
        if (ids.isEmpty()) return
        runCatching {
            val merged = RecommendHistory.withToday(readShown(), ids, dayKey)
            val pruned = RecommendHistory.prune(merged, dayKey)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SHOWN, com.google.gson.Gson().toJson(pruned))
                .apply()
        }
    }

    /**
     * 当日缓存是否仍然「属于今天」。
     *
     * 两条同时成立才认：① 日期键 == 调用方认定的今天（零点自然过期，系统时间被改也过期）；
     * ② 写入时与现在的时区一致（跨时区飞行后「今天」的边界变了，旧表不能充数）。
     */
    private fun isCacheFresh(prefs: android.content.SharedPreferences, dayKey: String): Boolean {
        if (prefs.getString(KEY_DATE, "") != dayKey) return false
        return prefs.getString(KEY_TZ, "") == AppClock.timeZoneId()
    }

    /** 今天的日期键（`yyyyMMdd`，本地时区）——与首页标签、开屏问候共用 [AppClock] 一套判断。 */
    private fun todayKey(): String = AppClock.dateKey()

    /** 当日排序种子（`yyyyMMdd` 的数字形式）；解析失败退化为 0（不轮换）。 */
    private fun daySeed(): Long = AppClock.dateKey().toLongOrNull() ?: 0L

    private fun FavoriteEntity.toSongOrNull(): Song? {
        if (id.isBlank()) return null
        return Song(
            id = id,
            name = name,
            artist = artist,
            album = album,
            pic = pic,
            url = url,
            source = source,
            vid = vid,
            mid = mid,
        )
    }
}
