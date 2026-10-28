package com.melodyflow.app.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY playedAt DESC LIMIT 100")
    fun getAll(): Flow<List<HistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(history: HistoryEntity)

    @Query("UPDATE history SET playCount = playCount + 1, lastPlayedAt = :playedAt, playedAt = :playedAt WHERE id = :songId")
    suspend fun updatePlayStats(songId: String, playedAt: Long)

    @Query("DELETE FROM history WHERE dbId NOT IN (SELECT dbId FROM history ORDER BY playedAt DESC LIMIT 200)")
    suspend fun trimOldRecords()

    @Query("DELETE FROM history")
    suspend fun clearAll()

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM history ORDER BY playedAt DESC")
    suspend fun getAllOnce(): List<HistoryEntity>

    /** 只取歌曲 id（推荐去重用的排除集合），不拉封面/歌名等整行字段 */
    @Query("SELECT id FROM history")
    suspend fun getAllIdsOnce(): List<String>

    /** 历史歌手聚合：推荐画像的弱信号，用于召回「点开过但没听完」的歌手 */
    @Query("SELECT artist, COUNT(*) as playCount FROM history GROUP BY artist ORDER BY playCount DESC LIMIT :limit")
    suspend fun getArtistPlayCounts(limit: Int = 30): List<ArtistPlayCount>

    @Query("SELECT * FROM history WHERE id = :id LIMIT 1")
    suspend fun getByIdOnce(id: String): HistoryEntity?

    /**
     * 记录条数。供资料库"我的音乐"计数使用 —— 只回一个 int，
     * 不像 [getAllOnce] 那样把整表实体（含封面 URL/歌词字段）都拉进内存。
     */
    @Query("SELECT COUNT(*) FROM history")
    suspend fun getCount(): Int
}
