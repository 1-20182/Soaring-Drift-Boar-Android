package com.melodyflow.app.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC")
    fun getAll(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PlaylistEntity?

    @Insert
    suspend fun insert(playlist: PlaylistEntity): Long

    @Update
    suspend fun update(playlist: PlaylistEntity)

    @Delete
    suspend fun delete(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE playlists SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: Long, name: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET songCount = songCount + 1, updatedAt = :now WHERE id = :id")
    suspend fun incrementCount(id: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET songCount = songCount - 1, updatedAt = :now WHERE id = :id")
    suspend fun decrementCount(id: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET coverUrl = :url, updatedAt = :now WHERE id = :id")
    suspend fun updateCoverUrl(id: Long, url: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long = System.currentTimeMillis())

    /**
     * 把 songCount 直接置为指定值（去重 / 批量删除后一次性校准）。
     * 批量场景下用 ±1 的 increment/decrement 会产生 N 次写放大，并发时还容易漂移。
     */
    @Query("UPDATE playlists SET songCount = :count, updatedAt = :now WHERE id = :id")
    suspend fun setCount(id: Long, count: Int, now: Long = System.currentTimeMillis())
}