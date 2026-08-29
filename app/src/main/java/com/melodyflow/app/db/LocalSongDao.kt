package com.melodyflow.app.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalSongDao {
    @Query("SELECT * FROM local_songs ORDER BY title COLLATE NOCASE ASC")
    fun getAll(): Flow<List<LocalSongEntity>>

    @Query("SELECT * FROM local_songs WHERE filePath = :path")
    suspend fun getByPath(path: String): LocalSongEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(song: LocalSongEntity)

    @Update
    suspend fun update(song: LocalSongEntity)

    @Delete
    suspend fun delete(song: LocalSongEntity)

    @Query("DELETE FROM local_songs WHERE filePath NOT IN (:paths)")
    suspend fun deleteNotInPaths(paths: List<String>)

    @Query("SELECT COUNT(*) FROM local_songs")
    suspend fun getCount(): Int

    /** FEAT-B：待分析 BPM 的曲目（bpm=0=未分析；-1=解码失败不再重试） */
    @Query("SELECT * FROM local_songs WHERE bpm = 0 ORDER BY dateAdded DESC")
    suspend fun getPendingBpm(): List<LocalSongEntity>

    @Query("UPDATE local_songs SET bpm = :bpm WHERE dbId = :dbId")
    suspend fun updateBpm(dbId: Long, bpm: Int)

    /** FEAT-E 预留：Camelot 调性写入 */
    @Query("UPDATE local_songs SET musicKey = :key WHERE dbId = :dbId")
    suspend fun updateMusicKey(dbId: Long, key: String?)

    @Query("DELETE FROM local_songs")
    suspend fun clearAll()
}
