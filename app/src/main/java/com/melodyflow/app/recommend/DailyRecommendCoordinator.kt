package com.melodyflow.app.recommend

import android.content.Context
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.CustomPlaylistRepository
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.db.PlaylistEntity
import com.melodyflow.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 每日推荐编排：画像 → 多路召回 → 本地打分排序 → 每日专属歌单 / 无限续播。
 *
 * 设计要点（2026-10 推荐算法重构）：
 * - **画像以收藏为主**：用户全部收藏按 [TasteProfile.FAVORITE_WEIGHT] 计入歌手亲和度，
 *   再叠加分桶加权播放日志与历史弱信号；
 * - **本地算法主导**：服务端结果（每日推荐 / 热门）只作为候选池，排序完全交给
 *   [DailyRecommendEngine]，服务端顺序仅占极小权重；
 * - **无限续播**：[refill] 复用会话级候选池，播放到队列尾部时无需重新联网即可续上；
 * - **专属歌单**：算法产出的当日歌单整表写入 `playlists` 中 `source=daily` 的歌单。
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

        private const val PREFS = "daily_recommend"
        private const val KEY_DATE = "cache_date"
        private const val KEY_DATA = "cache_data"
        private const val KEY_SIGNATURE = "cache_signature"

        private const val DAY_MS = 24L * 3600 * 1000
        private const val PROFILE_ARTIST_LIMIT = 20
        private const val RECALL_ARTIST_LIMIT = 4

        /** 曲风召回最多用几个标签（每个一次搜索，太多会拖慢首屏） */
        private const val RECALL_TAG_LIMIT = 1

        /** 历史表只作弱信号：一次「点开过」远弱于一次完整播放 */
        private const val HISTORY_WEIGHT = 0.5

        // 会话级候选池：首页生成与播放中续播共用，续播不必重新联网召回。
        // 画像指纹变化（收藏增删）时自然失效。
        @Volatile
        private var poolCache: List<Song> = emptyList()

        @Volatile
        private var poolSignature: String = ""
    }

    // ============================================================
    // 对外入口
    // ============================================================

    /** 生成今日推荐（带当日缓存 + 专属歌单落库）。 */
    suspend fun fetchDaily(target: Int = DEFAULT_TARGET): List<Song> = withContext(Dispatchers.IO) {
        val profile = buildProfile()

        // ⚠️ 2026-10-28：原来要求 `cached.size >= target`。候选池不足 30 首时（网络差 / 召回
        // 不全）这条永远不成立 → 每次启动都重算 → 首页要等 8 次搜索网络（实测 1 分钟+）。
        // 现在只要当天有缓存且条数说得过去就直接用，宁可少几首也不再让首屏干等。
        // 负反馈优先级最高：先把不喜欢的剔掉，再判断缓存是否还够用
        val disliked = dislikedIds()
        val cached = readCache(profile.signature)
        if (cached != null) {
            // ⚠️ 之前只判断"剔除后数量够不够"，返回的却仍是**原缓存**（含不喜欢的那首），
            // 所以怎么点不喜欢都还在。这里先真过滤再判断。
            val filtered = cached.filterNot { it.id in disliked }
            if (filtered.size >= cachedMinimum(target)) {
                ensureDailyPlaylist(filtered)
                return@withContext filtered
            }
        }

        // 召回整体限时：宁可先返回已有候选，也不让首页无限等（首次生成曾要 30s+）
        val pool = withTimeoutOrNull(9000L) {
            recallPool(profile).filterNot { isLocalish(it) }
        } ?: recallPool(profile).filterNot { isLocalish(it) }
        // ⚠️ 2026-10-28：推荐与收藏重合度过高 —— 根因是原实现只排除「历史」，没排除「收藏」，
        // 而 recall() 又把整份收藏塞进候选池，等于自己把自己推回来。
        // 现在：先排除「收藏 + 历史」；候选不足时才放宽为「只排除收藏」；再不够才允许重播。
        val favoriteIds = profile.favoriteSongs.mapTo(HashSet()) { it.id }
        var picked = DailyRecommendEngine.rank(
            candidates = pool,
            profile = profile,
            excludedIds = profile.playedIds + favoriteIds + dislikedIds(),
            limit = target,
        )
        if (picked.size < target) {
            val have = picked.mapTo(HashSet()) { it.id }
            val more = DailyRecommendEngine.rank(
                candidates = pool,
                profile = profile,
                excludedIds = favoriteIds + have,
                limit = target - picked.size,
            )
            if (more.isNotEmpty()) picked = picked + more
        }
        if (picked.size < target) {
            val have = picked.mapTo(HashSet()) { it.id }
            val more = DailyRecommendEngine.rank(
                candidates = pool,
                profile = profile,
                excludedIds = have,
                limit = target - picked.size,
            )
            if (more.isNotEmpty()) picked = picked + more
        }
        if (picked.isNotEmpty()) {
            writeCache(profile.signature, picked)
            ensureDailyPlaylist(picked)
        }
        picked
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
        val pool = withTimeoutOrNull(9000L) {
            recallPool(profile).filterNot { isLocalish(it) }
        } ?: recallPool(profile).filterNot { isLocalish(it) }
            if (pool.isEmpty()) return@withContext emptyList()
            val favoriteIds = profile.favoriteSongs.mapTo(HashSet()) { it.id }
            val fresh = DailyRecommendEngine.rank(
                candidates = pool,
                profile = profile,
                excludedIds = existingIds + profile.playedIds + favoriteIds,
                limit = count,
            )
            if (fresh.isNotEmpty()) return@withContext fresh
            // 池子被「已播历史」压干时放宽一次：允许重播老歌，也好过队列断掉
            DailyRecommendEngine.rank(
                candidates = pool,
                profile = profile,
                excludedIds = existingIds,
                limit = count,
            )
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
        val favorites = db.favoriteDao().getAllOnce()
        val latestAdded = db.favoriteDao().getLatestAddedAt() ?: 0L

        // 完成度加权：听完的 ×2、点开就切的 ×0.25 —— 比「点开次数」更接近真实喜好
        val weighted = db.listeningLogDao().getCompletionWeightedTopArtists(
            since = now - 90 * DAY_MS,
            recentSince = now - 7 * DAY_MS,
            midSince = now - 30 * DAY_MS,
            limit = PROFILE_ARTIST_LIMIT,
        )
        val historyArtists = db.historyDao().getArtistPlayCounts(limit = PROFILE_ARTIST_LIMIT)
        val playedIds = db.historyDao().getAllIdsOnce().toHashSet()

        // 歌手原始分：收藏（最强） + 分桶加权播放 + 历史弱信号
        val rawScores = LinkedHashMap<String, Double>()
        val favoriteArtistCounts = LinkedHashMap<String, Int>()
        favorites.forEach { favorite ->
            val artist = favorite.artist.trim()
            if (artist.isEmpty()) return@forEach
            rawScores[artist] = (rawScores[artist] ?: 0.0) + TasteProfile.FAVORITE_WEIGHT
            favoriteArtistCounts[artist] = (favoriteArtistCounts[artist] ?: 0) + 1
        }
        weighted.forEach { item ->
            val artist = item.artist.trim()
            if (artist.isEmpty()) return@forEach
            rawScores[artist] = (rawScores[artist] ?: 0.0) + item.playCount
        }
        historyArtists.forEach { item ->
            val artist = item.artist.trim()
            if (artist.isEmpty()) return@forEach
            rawScores[artist] = (rawScores[artist] ?: 0.0) + item.playCount * HISTORY_WEIGHT
        }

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

    // ============================================================
    // 召回（只提供候选，不决定顺序）
    // ============================================================

    /** 缓存可用下限：目标条数的 60%（30 → 18）。低于这个才重算。 */
    private fun cachedMinimum(target: Int): Int = (target * 6) / 10

    private suspend fun recallPool(profile: TasteProfile): List<Song> {
        val cached = poolCache
        if (cached.isNotEmpty() && poolSignature == profile.signature) return cached

        val fresh = recall(profile)
        if (fresh.isNotEmpty()) {
            poolCache = fresh
            poolSignature = profile.signature
        }
        return fresh
    }

    private suspend fun recall(profile: TasteProfile): List<Song> {
        val artistNames = profile.artists.take(RECALL_ARTIST_LIMIT).map { it.name.trim() }

        val byArtist = if (artistNames.isEmpty()) {
            emptyList()
        } else {
            coroutineScope {
                artistNames.map { name ->
                    async {
                        runCatching { repo.search(name) }.getOrNull()
                            .let { (it as? ApiResult.Success)?.data.orEmpty() }
                    }
                }.awaitAll()
            }
        }

        // 曲风召回：用户画像里的 Top 标签直接当关键词搜（「纯音乐」「说唱」…）。
        // 只有排序没有召回时，爱听纯音乐但没收藏过纯音乐歌手的用户永远推不到纯音乐。
        val tagNames = profile.tags.take(RECALL_TAG_LIMIT).map { it.name }
        val byTag = if (tagNames.isEmpty()) {
            emptyList()
        } else {
            coroutineScope {
                tagNames.map { name ->
                    async {
                        runCatching { repo.search(name) }.getOrNull()
                            .let { (it as? ApiResult.Success)?.data.orEmpty() }
                    }
                }.awaitAll()
            }
        }

        // 服务端日推 / 热门仅作为候选池补充，排序交给本地引擎
        val serverPicks = runCatching { repo.getRecommendSongs() }.getOrNull()
            .let { (it as? ApiResult.Success)?.data.orEmpty() }
        val coldPool = runCatching { repo.search("热门") }.getOrNull()
            .let { (it as? ApiResult.Success)?.data.orEmpty() }

        return buildList {
            addAll(profile.favoriteSongs)
            byArtist.forEach { addAll(it) }
            addAll(serverPicks)
            byTag.forEach { addAll(it) }
            addAll(coldPool)
        }.distinctBy { it.id }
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

    private fun readCache(signature: String): List<Song>? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_DATE, "") != todayKey()) return null
        if (prefs.getString(KEY_SIGNATURE, "") != signature) return null
        val json = prefs.getString(KEY_DATA, null) ?: return null
        com.google.gson.Gson().fromJson(json, Array<Song>::class.java).toList()
    }.getOrNull()

    private fun writeCache(signature: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_DATE, todayKey())
                .putString(KEY_SIGNATURE, signature)
                .putString(KEY_DATA, com.google.gson.Gson().toJson(songs))
                .apply()
        }
    }

    private fun todayKey(): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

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
