package com.melodyflow.app.db

import androidx.room.*

data class ArtistPlayCount(val artist: String, val playCount: Int)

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