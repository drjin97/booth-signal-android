package com.drjin.boothsignal

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BoothDao {
    @Query("SELECT * FROM events WHERE (:sourcePageId = '' OR sourcePageId = :sourcePageId) ORDER BY detectedAt DESC, eventId DESC")
    fun observeAll(sourcePageId: String): Flow<List<BoothEvent>>

    @Query("SELECT * FROM events WHERE eventId = :id LIMIT 1")
    suspend fun find(id: String): BoothEvent?

    @Query("SELECT COUNT(*) FROM events WHERE (:sourcePageId = '' OR sourcePageId = :sourcePageId)")
    suspend fun countForSource(sourcePageId: String): Int

    @Query("SELECT * FROM events WHERE localState = 'PENDING' ORDER BY detectedAt ASC, eventId ASC")
    suspend fun pending(): List<BoothEvent>

    @Query("SELECT * FROM events WHERE localState IN ('PENDING', 'RETRY_WAIT') ORDER BY detectedAt ASC, eventId ASC")
    suspend fun awaitingDownloads(): List<BoothEvent>

    @Query("SELECT * FROM events WHERE (:sourcePageId = '' OR sourcePageId = :sourcePageId) AND localState IN ('PENDING', 'OPENED', 'DOWNLOADING', 'RETRY_WAIT')")
    suspend fun serverManagedEvents(sourcePageId: String): List<BoothEvent>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNew(events: List<BoothEvent>)

    @Query("UPDATE events SET localState = :state WHERE eventId = :id")
    suspend fun setState(id: String, state: String)

    @Query("UPDATE events SET localState = 'PENDING' WHERE eventId = :id AND localState = 'FAILED' AND NOT EXISTS (SELECT 1 FROM download_files WHERE eventId = :id)")
    suspend fun retryUnresolved(id: String): Int

    @Query("SELECT * FROM events WHERE sourcePageId = :sourcePageId AND localState = 'COMPLETED' ORDER BY detectedAt ASC, eventId ASC")
    suspend fun completedBySource(sourcePageId: String): List<BoothEvent>

    @Query("SELECT * FROM events WHERE localState = 'COMPLETED' AND downloadUri IS NOT NULL ORDER BY detectedAt ASC")
    suspend fun completed(): List<BoothEvent>

    @Query("UPDATE events SET localState = :state, downloadUri = :downloadUri WHERE eventId = :id")
    suspend fun setDownloadCompleted(id: String, state: String, downloadUri: String)

    @Query("UPDATE events SET downloadUri = :downloadUri WHERE eventId = :id")
    suspend fun setDownloadUri(id: String, downloadUri: String)

    @Query("UPDATE events SET displayTitle = :displayTitle, thumbnailUrl = :thumbnailUrl WHERE eventId = :id")
    suspend fun setMetadata(id: String, displayTitle: String?, thumbnailUrl: String?)

    @Query("UPDATE events SET thumbnailUri = :thumbnailUri WHERE eventId = :id")
    suspend fun setThumbnailUri(id: String, thumbnailUri: String)

    @Query("SELECT * FROM events WHERE displayTitle IS NULL OR thumbnailUrl IS NULL ORDER BY detectedAt DESC LIMIT :limit")
    suspend fun missingMetadata(limit: Int): List<BoothEvent>

    @Query("UPDATE events SET zipUri = :zipUri WHERE eventId = :id")
    suspend fun setZipUri(id: String, zipUri: String)

    @Query("DELETE FROM events WHERE title LIKE '[TEST%'")
    suspend fun deleteDevelopmentTestEvents()

    @Query("DELETE FROM events WHERE localState != 'COMPLETED'")
    suspend fun deleteUnfinishedEvents()

    @Query("UPDATE events SET localState = 'PENDING' WHERE localState IN ('DOWNLOADING', 'RETRY_WAIT')")
    suspend fun resetInterruptedDownloads()
}
