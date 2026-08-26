package com.drjin.boothsignal

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!InitialSetup.isComplete(applicationContext)) return Result.success()
        return runCatching { AppRepository(applicationContext).refresh(notify = true) }
            .fold(onSuccess = { Result.success() }, onFailure = { Result.retry() })
    }

    companion object {
        private const val NAME = "booth-signal-periodic-refresh"
        private const val KICK_NAME = "booth-signal-watchdog-refresh"
        fun schedule(context: Context, settings: AppSettings) {
            val wm = WorkManager.getInstance(context)
            if (!settings.periodicRefresh) {
                wm.cancelUniqueWork(NAME)
                wm.cancelUniqueWork(KICK_NAME)
                RefreshWatchdog.cancel(context)
                return
            }
            val constraints = Constraints.Builder().setRequiredNetworkType(
                if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            ).build()
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            RefreshWatchdog.schedule(context)
        }

        fun enqueueNow(context: Context) {
            val settings = SettingsStore(context).read()
            if (!settings.periodicRefresh) return
            val constraints = Constraints.Builder().setRequiredNetworkType(
                if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            ).build()
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(KICK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}

class AppRepository(private val context: Context) {
    private val db = BoothDatabase.get(context)
    private val settings = SettingsStore(context)
    private val client = BoothFeedClient()

    suspend fun refresh(notify: Boolean): Int {
        val current = settings.read()
        val baseline = settings.needsFeedBaseline() ||
            (current.cursor != null && db.events().countForSource(BuildConfig.SOURCE_PAGE_ID) == 0)
        val page = if (baseline) {
            val baselineEvents = mutableListOf<BoothEvent>()
            var cursor: String? = null
            do {
                val nextPage = client.fetch(cursor)
                baselineEvents += nextPage.events
                val next = nextPage.nextCursor
                if (next == null || next == cursor) {
                    cursor = next ?: cursor
                    break
                }
                cursor = next
            } while (nextPage.events.isNotEmpty())
            // A fresh install needs the baseline to populate the feed. Remove
            // unfinished rows from an older feed scope, then insert the current
            // baseline through the same path used by normal refreshes.
            db.events().deleteUnfinishedEvents()
            FeedPage(baselineEvents, cursor)
        } else {
            client.fetch(current.cursor)
        }
        val allowed = current.allowedBoothIds
        val incoming = page.events.filter { allowed.isEmpty() || it.boothId in allowed }
        settings.setAppUpdate(page.appUpdate)
        val newEvents = incoming.filter { db.events().find(it.eventId) == null }
        // Public event IDs are immutable.  Ignoring existing rows preserves
        // the user's local OPENED/SKIPPED/EXPIRED state across later polls.
        db.events().insertNew(incoming)
        // BOOTH's public page supplies the product-facing title and preview.
        // This request intentionally uses a cookie-less client and is bounded
        // so a large historical feed cannot turn refresh into a scraper.
        val metadataCandidates = (incoming + db.events().missingMetadata(20))
            .distinctBy { it.eventId }
            .filter { it.displayTitle == null || it.thumbnailUrl == null }
            .take(20)
        var metadataChanged = false
        metadataCandidates.forEach { event ->
                val storedEvent = db.events().find(event.eventId) ?: event
                val metadata = client.fetchMetadata(event.productUrl)
                if (metadata != null) {
                    val nextTitle = storedEvent.displayTitle ?: metadata.title
                    val nextThumbnail = storedEvent.thumbnailUrl ?: metadata.thumbnailUrl
                    if (nextTitle != storedEvent.displayTitle || nextThumbnail != storedEvent.thumbnailUrl) {
                        db.events().setMetadata(event.eventId, nextTitle, nextThumbnail)
                        metadataChanged = true
                    }
                }
            }
        // Upgrades existing completed downloads after a schema migration: use
        // the new product name and place the newly learned preview beside it.
        if (metadataChanged) StoredDownloadRepair.run(context)
        if (!baseline && current.autoDownload && BoothSessionStore(context).hasSession()) {
            (newEvents + db.events().pending())
                .distinctBy { it.eventId }
                .forEach { DownloadCoordinator.scheduleIfNeeded(context, it) }
        }
        settings.setCursor(page.nextCursor)
        val expiry = Instant.now().minus(36, ChronoUnit.HOURS)
        db.events().pending().forEach { event ->
            if (runCatching { OffsetDateTime.parse(event.detectedAt).toInstant() }.getOrNull()?.isBefore(expiry) == true) {
                db.events().setState(event.eventId, LocalState.EXPIRED.name)
            }
        }
        if (notify && current.notifications) NotificationHelper(context).notifyNew(newEvents)
        return incoming.size
    }
}
