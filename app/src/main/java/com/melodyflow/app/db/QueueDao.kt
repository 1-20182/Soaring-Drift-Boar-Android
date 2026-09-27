package com.melodyflow.app.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface QueueDao {
    @Query("SELECT * FROM playback_queue WHERE id = 0")
    suspend fun getQueue(): QueueEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveQueue(entity: QueueEntity)

    @Query("DELETE FROM playback_queue")
    suspend fun clear()
}
