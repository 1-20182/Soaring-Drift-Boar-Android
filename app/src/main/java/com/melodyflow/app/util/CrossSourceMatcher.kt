package com.melodyflow.app.util

import android.util.Log
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.Song
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * ponytail: 跨源同曲匹配。归一化歌名+歌手名后计算 Levenshtein 相似度。
 * 天花板：纯字符串匹配，不处理翻唱/remix/现场版判同。升级路径：音频指纹(acoustid)。
 */
object CrossSourceMatcher {

    data class SongMatch(
        val original: Song,
        val matches: List<Song>
    )

    suspend fun findMatches(song: Song, repository: MusicRepository): SongMatch {
        val query = "${song.name} ${song.artist}"
        val results = mutableListOf<Song>()

        val sources = when (song.source?.lowercase()) {
            "netease" -> listOf(MusicSource.QQ, MusicSource.KUGOU, MusicSource.MIGU, MusicSource.KUWO)
            "tencent", "qq" -> listOf(MusicSource.NETEASE, MusicSource.KUGOU, MusicSource.MIGU, MusicSource.KUWO)
            "kugou" -> listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.MIGU, MusicSource.KUWO)
            "migu" -> listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUGOU, MusicSource.KUWO)
            "kuwo" -> listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUGOU, MusicSource.MIGU)
            else -> listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUGOU, MusicSource.MIGU, MusicSource.KUWO)
        }

        coroutineScope {
            val deferreds = sources.map { source ->
                async {
                    try {
                        Log.d("CrossSourceMatcher", "Searching $source for: $query")
                        repository.search(query, source)
                    } catch (e: Exception) {
                        Log.w("CrossSourceMatcher", "Search failed for $source", e)
                        null
                    }
                }
            }

            // ponytail: 每源只取最佳匹配（最高 matchScore），避免同源多结果噪声
            deferreds.forEachIndexed { i, deferred ->
                val source = sources[i]
                val searchResult = deferred.await()
                if (searchResult is com.melodyflow.app.data.ApiResult.Success<*>) {
                    val songs = searchResult.data as? List<Song> ?: emptyList()
                    Log.d("CrossSourceMatcher", "Got ${songs.size} candidates from $source")
                    var best: Song? = null
                    var bestScore = -1
                    for (candidate in songs) {
                        if (isSameSong(song, candidate)) {
                            val score = matchScore(song.name, song.artist, candidate.name, candidate.artist)
                            Log.d("CrossSourceMatcher", "match: ${candidate.name}/${candidate.artist} score=$score")
                            if (score > bestScore) {
                                bestScore = score
                                best = candidate.copy(source = source.server)
                            }
                        }
                    }
                    best?.let { results.add(it) }
                } else {
                    Log.w("CrossSourceMatcher", "Search returned non-success: $searchResult")
                }
            }
        }

        Log.d("CrossSourceMatcher", "Total matches: ${results.size}")
        return SongMatch(song, results.distinctBy { it.id })
    }

    // ponytail: 纯函数 — 判定两首歌是否为同一首（Song 重载委托到字段版）
    fun isSameSong(a: Song, b: Song): Boolean =
        isSameSong(a.name, a.artist, b.name, b.artist)

    /**
     * ponytail: 字段级判同。自适应阈值：
     * - 任一侧无歌手（本地文件常见）→ 仅靠标题 ≥0.7，避免 0.3*0 拖垮评分
     * - 标题高度匹配(≥0.9) → 歌手放宽到 >0.3，容忍跨平台细微差异/简繁体
     * - 标题较匹配(≥0.7) → 歌手 >0.5
     * 天花板：跨语言歌手名（周杰伦 vs Jay Chou）仍会漏匹配；升级路径：音频指纹。
     */
    fun isSameSong(titleA: String, artistA: String, titleB: String, artistB: String): Boolean {
        val titleSim = similarity(normalize(titleA), normalize(titleB))
        if (artistA.isBlank() || artistB.isBlank()) return titleSim >= 0.7f
        val artistSim = similarity(normalize(artistA), normalize(artistB))
        return when {
            titleSim >= 0.9f -> artistSim > 0.3f
            titleSim >= 0.7f -> artistSim > 0.5f
            else -> false
        }
    }

    // ponytail: 综合相似度 0..100，供 UI 展示匹配度百分比。
    // 权重 0.7*title + 0.3*artist。天花板：与 isSameSong 的 AND-阈值判同不一致
    // （这里用加权分，isSameSong 用阈值交集），升级路径：统一为单一评分+阈值。
    fun matchScore(titleA: String, artistA: String, titleB: String, artistB: String): Int {
        val titleSim = similarity(normalize(titleA), normalize(titleB))
        val artistSim = similarity(normalize(artistA), normalize(artistB))
        val score = 0.7f * titleSim + 0.3f * artistSim
        return (score * 100f).toInt().coerceIn(0, 100)
    }

    // ponytail: 纯函数 — 归一化：去括号后缀、去空格、转小写、统一常见变体
    fun normalize(s: String): String {
        return s
            .lowercase()
            .replace(Regex("[（(].*?[)）]"), "") // 去括号及内容
            .replace("（", "")
            .replace("(", "")
            .replace("）", "")
            .replace(")", "")
            .replace(" ", "")
            .replace("　", "") // 全角空格
            .replace("/", "") // ponytail: F3 — 跨平台歌手名分隔符统一（QQ 用 / 分隔多人）
            .replace("feat.", "")
            .replace("featuring", "")
            .replace("&", "")
            .replace("and", "")
            .trim()
    }

    // ponytail: 纯函数 — Levenshtein 距离转相似度 (0..1)
    fun similarity(a: String, b: String): Float {
        if (a.isEmpty() && b.isEmpty()) return 1f
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1f

        val maxLen = maxOf(a.length, b.length)
        val dist = levenshtein(a, b)
        return 1f - dist.toFloat() / maxLen
    }

    private fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        val dp = Array(m + 1) { IntArray(n + 1) }

        for (i in 0..m) dp[i][0] = i
        for (j in 0..n) dp[0][j] = j

        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost
                )
            }
        }
        return dp[m][n]
    }
}
