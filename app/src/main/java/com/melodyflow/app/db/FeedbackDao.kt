package com.melodyflow.app.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface FeedbackDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(feedback: FeedbackEntity): Long

    @Query("SELECT * FROM feedbacks WHERE songId = :songId LIMIT 1")
    suspend fun getBySongId(songId: String): FeedbackEntity?

    @Query("SELECT * FROM feedbacks WHERE artist = :artist AND type = :type LIMIT 1")
    suspend fun getByArtist(artist: String, type: String = FeedbackType.DISLIKE_ARTIST.name): FeedbackEntity?

    @Query("SELECT DISTINCT songId FROM feedbacks WHERE type = :type")
    suspend fun getAllDislikedSongIds(type: String = FeedbackType.DISLIKE_SONG.name): List<String>

    @Query("SELECT DISTINCT artist FROM feedbacks WHERE type = :type")
    suspend fun getAllDislikedArtists(type: String = FeedbackType.DISLIKE_ARTIST.name): List<String>

    @Query("SELECT DISTINCT genre FROM feedbacks WHERE type = :type AND genre IS NOT NULL")
    suspend fun getAllDislikedGenres(type: String = FeedbackType.DISLIKE_GENRE.name): List<String>

    @Query("SELECT * FROM feedbacks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<FeedbackEntity>>

    @Query("SELECT COUNT(*) FROM feedbacks")
    suspend fun getCount(): Int

    @Query("DELETE FROM feedbacks WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 撤销「不感兴趣」：按 songId + type 删除（Snackbar 撤销时用） */
    @Query("DELETE FROM feedbacks WHERE songId = :songId AND type = :type")
    suspend fun deleteBySongAndType(songId: String, type: String)

    /** 撤销「不感兴趣歌手」：按 artist + type 删除 */
    @Query("DELETE FROM feedbacks WHERE artist = :artist AND type = :type")
    suspend fun deleteByArtistAndType(artist: String, type: String)

    /** 撤销「不感兴趣流派」：按 genre + type 删除 */
    @Query("DELETE FROM feedbacks WHERE genre = :genre AND type = :type")
    suspend fun deleteByGenreAndType(genre: String, type: String)

    @Query("DELETE FROM feedbacks")
    suspend fun clearAll()
}
