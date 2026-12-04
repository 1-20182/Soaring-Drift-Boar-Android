package com.melodyflow.app.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * 播放历史（最近播放）保留上限。
 *
 * 2026-11-01 按用户要求从 200 提到 **1000**：历史表是「按歌曲 id 去重」的，
 * 同一首反复听只更新 playedAt / playCount，不占新行，所以 1000 行 ≈ 1000 首不同的歌，
 * 表体积仍在百 KB 量级（封面只存 URL）。
 *
 * ⚠️ 这个数字同时决定两件事，改一处必须两处一起改（[HistoryDao.getAll] 的 LIMIT 与
 * [HistoryDao.trimOldRecords] 的保留数），否则会出现「列表只显示 1000、库里却留了别的量」。
 */
const val HISTORY_LIMIT: Int = 1000

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY playedAt DESC LIMIT $HISTORY_LIMIT")
    fun getAll(): Flow<List<HistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(history: HistoryEntity)

    @Query("UPDATE history SET playCount = playCount + 1, lastPlayedAt = :playedAt, playedAt = :playedAt WHERE id = :songId")
    suspend fun updatePlayStats(songId: String, playedAt: Long)

    @Query("DELETE FROM history WHERE dbId NOT IN (SELECT dbId FROM history ORDER BY playedAt DESC LIMIT $HISTORY_LIMIT)")
    suspend fun trimOldRecords()

    @Query("DELETE FROM history")
    suspend fun clearAll()

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun deleteById(id: String)

    /** 全表（按最近播放倒序）。同样受 [HISTORY_LIMIT] 约束 ——
     *  「资料库计数 / 最近播放列表 / 备份导出」三条路径都从这里取，口径必须一致。 */
    @Query("SELECT * FROM history ORDER BY playedAt DESC LIMIT $HISTORY_LIMIT")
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
