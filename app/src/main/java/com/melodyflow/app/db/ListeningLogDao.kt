package com.melodyflow.app.db

import androidx.room.*

data class ArtistPlayCount(val artist: String, val playCount: Int)

/**
 * 歌手加权分（**实数**）：完成度系数 0.15 这类小数必须保留，
 * 否则「点开就切」会被 SQL 的整数截断直接吃掉。
 */
data class ArtistWeight(val artist: String, val weight: Double)

/** ponytail: V4 音迹报告 — 每日听歌统计 */
data class DailyListenStat(val date: String, val totalDuration: Long)

/** ponytail: V4 音迹报告 — 高峰时段统计 */
data class HourPlayCount(val hour: Int, val playCount: Int)

/** ponytail: V4 音迹报告 — Top 歌曲带名字和歌手 */
data class TopSongDetail(
    val songId: String,
    val songName: String,
    val artist: String,
    val playCount: Int
)

@Dao
interface ListeningLogDao {
    @Query("SELECT * FROM listening_logs WHERE listenedAt >= :start AND listenedAt < :end ORDER BY listenedAt DESC")
    suspend fun getLogsInRange(start: Long, end: Long): List<ListeningLog>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: ListeningLog): Long

    @Query("SELECT songId, COUNT(*) as playCount FROM listening_logs WHERE listenedAt >= :start AND listenedAt < :end GROUP BY songId ORDER BY playCount DESC")
    suspend fun getTopSongsInRange(start: Long, end: Long): List<SongPlayCount>

    @Query("SELECT * FROM listening_logs WHERE eventId IS NULL AND listenedAt >= :start AND listenedAt <= :end")
    suspend fun getUnassociatedLogsInRange(start: Long, end: Long): List<ListeningLog>

    @Query("UPDATE listening_logs SET eventId = :eventId WHERE id = :logId")
    suspend fun associateLogWithEvent(logId: Long, eventId: Long)

    @Query("SELECT COALESCE(SUM(duration), 0) FROM listening_logs WHERE listenedAt >= :since")
    suspend fun getTotalDuration(since: Long): Long

    @Query("SELECT COUNT(DISTINCT songId) FROM listening_logs WHERE listenedAt >= :since")
    suspend fun getUniqueSongCount(since: Long): Int

    @Query("""
        SELECT artist, COUNT(*) as playCount
        FROM listening_logs WHERE listenedAt >= :since
        GROUP BY artist ORDER BY playCount DESC LIMIT :limit
    """)
    suspend fun getTopArtistsByLog(since: Long, limit: Int): List<ArtistPlayCount>

    /**
     * 「听完 / 跳过」加权的歌手亲和度（推荐画像主信号之一）。
     *
     * 原来只看**播放次数**：点开 3 秒切走和完整听 4 分钟算等价，画像会跑偏。
     * 2026-10-30 重新平衡后按本次收听时长给三档系数：
     *  - ≥120s：听完倾向 → ×2.0
     *  - 20~120s：正常 → ×1.0
     *  - <20s ：点开就切 → **×0.15**（用户口径：不能给 0.25，那等于「没听完也算喜欢」；
     *            但也不能压到 0 —— 至少「点开过」说明有兴趣，只是不能和完整收听一个量级）
     * 再叠加时间衰减（近 7 天 ×3 / 30 天 ×2 / 更早 ×1）。
     *
     * ⚠️ 返回**实数**而不是 Int：0.15 这种系数用 `CAST(... AS INTEGER)` 会被截断成 0，
     * 于是「跳过」在 SQL 侧直接消失、与加入 0.15 的初衷相反。
     *
     * 纯 SQL 聚合，不新增表、不改 schema（无需 Room 迁移）。
     */
    @Query("""
        SELECT artist,
               SUM(
                 CASE WHEN duration >= 120000 THEN 2.0
                      WHEN duration >= 20000 THEN 1.0
                      ELSE 0.15
                 END
                 * CASE
                     WHEN listenedAt >= :recentSince THEN 3
                     WHEN listenedAt >= :midSince THEN 2
                     ELSE 1
                   END
               ) as weight
        FROM listening_logs WHERE listenedAt >= :since
        GROUP BY artist ORDER BY weight DESC LIMIT :limit
    """)
    suspend fun getCompletionWeightedTopArtists(
        since: Long,
        recentSince: Long,
        midSince: Long,
        limit: Int,
    ): List<ArtistWeight>

    // ===== V4 音迹报告查询 =====

    /** 按日聚合听歌时长（sparkline / 每日趋势图）。ponytail: localtime 按本地时区分桶，避免 UTC 偏移 */
    @Query("""
        SELECT strftime('%Y-%m-%d', listenedAt / 1000, 'unixepoch', 'localtime') as date,
               SUM(duration) as totalDuration
        FROM listening_logs WHERE listenedAt >= :since AND listenedAt < :before
        GROUP BY date ORDER BY date
    """)
    suspend fun getDailyStats(since: Long, before: Long = System.currentTimeMillis()): List<DailyListenStat>

    /** 按小时聚合播放次数（夜猫子 / 高峰时段分析）。ponytail: localtime 按本地时区分桶，夜行宫计算依赖此 */
    @Query("""
        SELECT CAST(strftime('%H', listenedAt / 1000, 'unixepoch', 'localtime') AS INTEGER) as hour,
               COUNT(*) as playCount
        FROM listening_logs WHERE listenedAt >= :since
        GROUP BY hour ORDER BY hour
    """)
    suspend fun getHourlyDistribution(since: Long): List<HourPlayCount>

    /** Top 歌曲（带名字和歌手，用于报告展示） */
    @Query("""
        SELECT ll.songId, ll.songName, ll.artist, COUNT(*) as playCount
        FROM listening_logs ll WHERE ll.listenedAt >= :since
        GROUP BY ll.songId ORDER BY playCount DESC LIMIT :limit
    """)
    suspend fun getTopSongDetails(since: Long, limit: Int): List<TopSongDetail>

    /** 不同歌手数量 */
    @Query("SELECT COUNT(DISTINCT artist) FROM listening_logs WHERE listenedAt >= :since")
    suspend fun getUniqueArtistCount(since: Long): Int

    /** 总播放次数 */
    @Query("SELECT COUNT(*) FROM listening_logs WHERE listenedAt >= :since")
    suspend fun getTotalPlayCount(since: Long): Int
}

data class SongPlayCount(
    val songId: String,
    val playCount: Int
)