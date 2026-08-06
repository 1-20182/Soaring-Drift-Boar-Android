package com.melodyflow.app.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

data class ArtistCount(val artist: String, val cnt: Int)
data class SourceCount(val source: String, val cnt: Int)

@Dao
interface PlayHistoryDao {
    @Insert
    suspend fun insert(entry: PlayHistoryEntity)

    // ponytail: 批量插入——单事务提交 N 个采样，比 N 次独立事务快 N 倍
    @Insert
    suspend fun insertAll(entries: List<PlayHistoryEntity>)

    @Query("SELECT * FROM play_history WHERE timestamp >= :since ORDER BY timestamp ASC")
    suspend fun getSince(since: Long): List<PlayHistoryEntity>

    @Query("DELETE FROM play_history WHERE timestamp < :before")
    suspend fun deleteBefore(before: Long)

    @Query("SELECT COUNT(*) FROM play_history")
    suspend fun count(): Int

    @Query("""
        SELECT artist, COUNT(*) as cnt FROM play_history
        WHERE timestamp >= :since GROUP BY artist ORDER BY cnt DESC LIMIT :limit
    """)
    suspend fun getTopArtists(since: Long, limit: Int): List<ArtistCount>

    @Query("""
        SELECT source, COUNT(*) as cnt FROM play_history
        WHERE timestamp >= :since GROUP BY source ORDER BY cnt DESC
    """)
    suspend fun getSourceDistribution(since: Long): List<SourceCount>
}
