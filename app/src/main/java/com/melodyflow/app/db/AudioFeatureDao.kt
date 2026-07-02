package com.melodyflow.app.db

import androidx.room.*

@Dao
interface AudioFeatureDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(feature: AudioFeatureEntity)

    @Query("SELECT * FROM audio_features WHERE songId = :songId LIMIT 1")
    suspend fun getBySongId(songId: String): AudioFeatureEntity?

    @Query("SELECT songId FROM audio_features")
    suspend fun getAllSongIdsWithFeatures(): List<String>

    @Query("SELECT * FROM audio_features")
    suspend fun getAll(): List<AudioFeatureEntity>

    @Query("SELECT COUNT(*) FROM audio_features")
    suspend fun getCount(): Int

    @Query("DELETE FROM audio_features WHERE songId = :songId")
    suspend fun deleteBySongId(songId: String)
}
