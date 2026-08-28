package com.drjin.boothsignal

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

enum class DownloadFileState { PENDING, DOWNLOADING, COMPLETED, FAILED }

/** One resolved BOOTH download candidate belonging to an event. */
@Entity(
    tableName = "download_files",
    primaryKeys = ["eventId", "candidateIndex"]
)
data class DownloadFile(
    val eventId: String,
    val candidateIndex: Int,
    val localUri: String? = null,
    val state: String = DownloadFileState.PENDING.name
)

@Dao
interface DownloadFileDao {
    @Query("SELECT * FROM download_files WHERE eventId = :eventId ORDER BY candidateIndex ASC")
    suspend fun forEvent(eventId: String): List<DownloadFile>

    @Query("SELECT * FROM download_files WHERE eventId = :eventId AND candidateIndex = :candidateIndex LIMIT 1")
    suspend fun find(eventId: String, candidateIndex: Int): DownloadFile?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(files: List<DownloadFile>)

    @Query("DELETE FROM download_files WHERE eventId = :eventId AND candidateIndex = :candidateIndex")
    suspend fun delete(eventId: String, candidateIndex: Int)

    @Query("UPDATE download_files SET state = :state, localUri = :localUri WHERE eventId = :eventId AND candidateIndex = :candidateIndex")
    suspend fun setCompleted(eventId: String, candidateIndex: Int, state: String, localUri: String)

    @Query("UPDATE download_files SET state = :state WHERE eventId = :eventId AND candidateIndex = :candidateIndex")
    suspend fun setState(eventId: String, candidateIndex: Int, state: String)

    @Query("UPDATE download_files SET state = 'PENDING' WHERE eventId = :eventId AND state != 'COMPLETED'")
    suspend fun resetIncomplete(eventId: String)

    @Query("UPDATE download_files SET state = 'PENDING' WHERE state = 'DOWNLOADING'")
    suspend fun resetInterrupted()
}
