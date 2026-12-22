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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    companion object {
        private val refreshLock = Mutex()
    }

    private val db = BoothDatabase.get(context)
    private val settings = SettingsStore(context)
    private val client = BoothFeedClient()

    suspend fun refresh(notify: Boolean): Int = refreshLock.withLock {
        val current = settings.read()
        // The server projection is the source of truth. Fetch a complete,
        // bounded snapshot on every refresh so events removed by the server do
        // not remain in the local download queue indefinitely.
        val page = fetchSnapshot()
        val allowed = current.allowedBoothIds
        val incoming = page.events.filter { allowed.isEmpty() || it.boothId in allowed }
        settings.setAppUpdate(page.appUpdate)
        settings.setDownloadHosts(page.downloadHosts)
        NotificationHelper(context).notifyUpdate(page.appUpdate)
        val existingStates = incoming.mapNotNull { event ->
            db.events().find(event.eventId)?.let { event.eventId to it.state() }
        }.toMap()
        val newEvents = incoming.filter { db.events().find(it.eventId) == null }
        // Public event IDs are immutable. Existing user state is preserved, but
        // a server-removed event is allowed to re-enter when the server sends it
        // again later.
        db.events().insertNew(incoming)
        incoming.filter {
            existingStates[it.eventId] in setOf(LocalState.SERVER_REMOVED, LocalState.EXPIRED)
        }.forEach { db.events().setState(it.eventId, LocalState.PENDING.name) }
        val activeIds = incoming.map { it.eventId }.toSet()
        db.events().serverManagedEvents(BuildConfig.SOURCE_PAGE_ID).forEach { event ->
            if (event.eventId !in activeIds) {
                db.events().setState(event.eventId, LocalState.SERVER_REMOVED.name)
            }
        }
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
        if (current.autoDownload && BoothSessionStore(context).hasSession()) {
            val failures = DownloadFailures(context)
            incoming.filter { existingStates[it.eventId] == LocalState.FAILED }.forEach { event ->
                if (shouldRecover(failures.read(event.eventId), page.downloadHosts)) {
                    db.events().retryUnresolved(event.eventId)
                }
            }
            db.events().pending().filter { it.eventId in activeIds }
                .forEach { DownloadCoordinator.scheduleIfNeeded(context, it) }
        }
        settings.setCursor(page.nextCursor)
        if (notify && current.notifications) NotificationHelper(context).notifyNew(newEvents)
        incoming.size
    }

    private suspend fun fetchSnapshot(): FeedPage {
        val events = mutableListOf<BoothEvent>()
        var after: String? = null
        var appUpdate: AppUpdateInfo? = null
        var downloadHosts: Set<String> = emptySet()
        for (pageIndex in 0 until 100) {
            val page = client.fetch(after)
            events += page.events
            if (appUpdate == null) appUpdate = page.appUpdate
            if (pageIndex == 0) downloadHosts = page.downloadHosts
            val next = page.nextCursor
            if (next == null || next == after || page.events.isEmpty()) {
                return FeedPage(events, next ?: after, appUpdate, downloadHosts)
            }
            after = next
        }
        throw FeedException("Feed snapshot exceeded the page limit")
    }
}
