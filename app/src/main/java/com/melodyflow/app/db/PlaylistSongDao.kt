package com.melodyflow.app.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistSongDao {
    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY orderIndex ASC")
    fun getSongsFlow(playlistId: Long): Flow<List<PlaylistSongEntity>>

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY orderIndex ASC")
    suspend fun getSongs(playlistId: Long): List<PlaylistSongEntity>

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId LIMIT 1")
    suspend fun findSong(playlistId: Long, songId: String): PlaylistSongEntity?

    @Insert
    suspend fun insert(song: PlaylistSongEntity)

    @Insert
    suspend fun insertAll(songs: List<PlaylistSongEntity>)

    @Delete
    suspend fun delete(song: PlaylistSongEntity)

    @Query("DELETE FROM playlist_songs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylistId(playlistId: Long)

    @Query("SELECT COUNT(*) FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun getCount(playlistId: Long): Int

    @Query("UPDATE playlist_songs SET orderIndex = :index WHERE id = :id")
    suspend fun updateOrderIndex(id: Long, index: Int)

    /** 拖拽排序：一次事务内重写全部 orderIndex，避免逐条更新触发多次 Flow 发射 */
    @Transaction
    suspend fun reorder(ordered: List<PlaylistSongEntity>) {
        ordered.forEachIndexed { index, entity ->
            updateOrderIndex(entity.id, index)
        }
    }
}