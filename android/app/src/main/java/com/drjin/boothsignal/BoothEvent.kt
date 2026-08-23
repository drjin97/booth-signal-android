package com.drjin.boothsignal

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime

enum class LocalState { PENDING, OPENED, DOWNLOADING, RETRY_WAIT, COMPLETED, FAILED, STOPPED, NOT_FREE, SKIPPED, EXPIRED }

@Entity(tableName = "events", indices = [Index(value = ["eventId"], unique = true)])
data class BoothEvent(
    @PrimaryKey val eventId: String,
    val sourcePageId: String = "",
    val boothId: String,
    val title: String,
    val productUrl: String,
    val detectedAt: String,
    val localState: String = LocalState.PENDING.name,
    val downloadUri: String? = null,
    val zipUri: String? = null,
    /** Public BOOTH metadata; never contains account/session data. */
    val displayTitle: String? = null,
    val thumbnailUrl: String? = null,
    val thumbnailUri: String? = null
)

fun BoothEvent.state(): LocalState = runCatching { LocalState.valueOf(localState) }.getOrDefault(LocalState.PENDING)

/** A product-facing name, with BOOTH's site suffix removed for cards and filenames. */
fun BoothEvent.productName(): String = (displayTitle ?: title)
    .removeSuffix(" - BOOTH")
    .trim()
    .ifBlank { "BOOTH $boothId" }

private val SIGNAL_LIFETIME: Duration = Duration.ofHours(36)

fun BoothEvent.isSignalExpired(now: Instant = Instant.now()): Boolean =
    runCatching { OffsetDateTime.parse(detectedAt).toInstant().plus(SIGNAL_LIFETIME) <= now }
        .getOrDefault(true)
