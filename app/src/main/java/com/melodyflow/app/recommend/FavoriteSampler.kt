package com.melodyflow.app.recommend

import com.melodyflow.app.db.FavoriteEntity
import java.util.Locale
import kotlin.random.Random

/**
 * 收藏选样：把「我喜欢」从「按首数线性累加」改成**有配额的抽样**。
 *
 * 为什么需要（2026-10-30 用户口径）：
 * - 原实现是「全部收藏 × [TasteProfile.FAVORITE_WEIGHT] 直接累加」——收藏 30 首的歌手
 *   仅凭数量就能压死别人，一个人的三十首歌把整张推荐表吃满。
 * - 用户要求：**同一歌手最多计 6 首**；这 6 首里 **3 首取收藏列表头部**（最近收藏的、
 *   最能代表当下口味），另 **3 首从列表尾部 50% 里随机抽**（老收藏也要有机会，避免
 *   「永远是最近那几张专辑在吃权重」）；且**头部 3 首必须来自 3 个不同歌手**，
 *   免得头部全是同一个人。
 *
 * 纯函数（无 IO / 无时间）：给定同一份收藏 + 同一个 [seed]，结果恒定 → JVM 单测可钉死。
 */
object FavoriteSampler {

    /** 单个歌手最多计入画像的收藏首数 */
    const val MAX_PER_ARTIST = 6

    /** 头部取几首（且这 3 首必须来自不同歌手） */
    const val HEAD_PICKS = 3

    /** 尾部随机再取几首 */
    const val TAIL_PICKS = 3

    /** 「尾部」从列表的哪个位置开始算（50% → 老收藏那一半） */
    private const val TAIL_START_FRACTION = 0.5

    /**
     * 抽样入口。
     *
     * @param favorites 收藏列表，**必须按「最近收藏在前」排好**（`FavoriteDao.getAllOnce()`
     *   的 `ORDER BY addedAt DESC` 已满足）。顺序即"头部/尾部"的含义，本函数不再排序。
     * @param seed 尾部随机用的种子（调用方可传日期或时间戳）：同 seed 结果可复现。
     */
    fun pick(favorites: List<FavoriteEntity>, seed: Long): List<FavoriteEntity> {
        if (favorites.isEmpty()) return emptyList()

        val picked = ArrayList<FavoriteEntity>(HEAD_PICKS + TAIL_PICKS)
        val perArtist = HashMap<String, Int>()

        fun tryAdd(favorite: FavoriteEntity): Boolean {
            val artist = key(favorite.artist)
            if (artist.isEmpty()) return false
            if ((perArtist[artist] ?: 0) >= MAX_PER_ARTIST) return false
            if (picked.any { it.id == favorite.id }) return false
            picked += favorite
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
            return true
        }

        // ① 头部：从上往下取，同一歌手只认第一首 —— 保证这 3 首来自 3 个不同歌手
        val headArtists = HashSet<String>()
        for (favorite in favorites) {
            if (picked.size >= HEAD_PICKS) break
            if (!headArtists.add(key(favorite.artist))) continue
            tryAdd(favorite)
        }

        // ② 尾部：老收藏那一半里随机抽，补齐到 6 首（同歌手仍受 MAX_PER_ARTIST 约束）
        if (picked.size < HEAD_PICKS + TAIL_PICKS && favorites.size > 1) {
            val start = (favorites.size * TAIL_START_FRACTION).toInt()
                .coerceIn(0, favorites.size - 1)
            val tail = favorites.subList(start, favorites.size)
            val random = Random(seed)
            for (index in tail.indices.shuffled(random)) {
                if (picked.size >= HEAD_PICKS + TAIL_PICKS) break
                tryAdd(tail[index])
            }
        }

        return picked
    }

    /** 归一化歌手名：忽略首尾空白与大小写（与 [DailyRecommendEngine] 的 key() 同口径） */
    private fun key(value: String?): String = value?.trim()?.lowercase(Locale.ROOT).orEmpty()
}
