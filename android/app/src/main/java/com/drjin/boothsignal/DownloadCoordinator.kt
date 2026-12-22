package com.drjin.boothsignal

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val EVENT_ID_KEY = "eventId"
private const val ATTEMPT_KEY = "attempt"
private const val RUN_ID_KEY = "runId"
private const val ATTEMPTS_PER_ROUND = 3
private const val RETRY_ROUND_DELAY_MINUTES = 10L
class BoothTransientException(message: String) : IOException(message)
class BoothAuthenticationException(message: String) : Exception(message)
class BoothLinkGoneException(message: String) : Exception(message)

data class RetryStep(val attempt: Int, val delaySeconds: Long, val startsNewRound: Boolean)

object BoothRetryPolicy {
    fun afterFailure(attempt: Int): RetryStep = if (attempt + 1 < ATTEMPTS_PER_ROUND) {
        RetryStep(attempt + 1, 5L, false)
    } else {
        RetryStep(0, TimeUnit.MINUTES.toSeconds(RETRY_ROUND_DELAY_MINUTES), true)
    }
}

/** Resolves a direct link from a public BOOTH product page and fails closed. */
object BoothDownloadLinkResolver {
    private val dataDownloadUrl = Regex("""data-download-url\s*=\s*[\"']([^\"']+)[\"']""", RegexOption.IGNORE_CASE)
    private val downloadableHref = Regex("""href\s*=\s*[\"']([^\"']*/downloadables/[^\"']+)[\"']""", RegexOption.IGNORE_CASE)
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

    fun resolve(productUrl: String, cookie: String): String = resolveAll(productUrl, cookie).first()

    /** Resolves every usable candidate on the product page. One stale link must not hide others. */
    fun resolveAll(productUrl: String, cookie: String, hosts: Set<String> = emptySet()): List<String> {
        require(BoothUrlValidator.isAllowed(productUrl)) { "Invalid BOOTH product URL" }
        val request = Request.Builder().url(productUrl).header("Cookie", cookie).get().build()
        client.newCall(request).execute().use { response ->
            if (response.isRedirect) throw BoothAuthenticationException("BOOTH login expired")
            classifyHttp(response.code, "BOOTH page")
            val html = response.body?.string().orEmpty()
            val downloadCandidates = candidates(productUrl, html, hosts)
            if (downloadCandidates.isEmpty()) throw BoothLinkGoneException("BOOTH download link is no longer present")
            val failures = mutableListOf<Throwable>()
            val usable = downloadCandidates.mapNotNull { candidate ->
                runCatching { resolveCandidate(candidate, cookie, hosts) }
                    .onFailure { failures += it }
                    .getOrNull()
            }.distinct()
            // A blocked shard could shift every later file's manifest index.
            failures.filterIsInstance<BoothDownloadHostException>().firstOrNull()?.let { throw it }
            if (usable.isNotEmpty()) return usable
            throw failures.firstOrNull() ?: BoothLinkGoneException("BOOTH download link is no longer usable")
        }
    }

    private fun resolveCandidate(candidate: String, cookie: String, hosts: Set<String>): String {
        var url = candidate
        repeat(5) { hop ->
            val request = Request.Builder().url(url)
            if (hop == 0) {
                BoothNetworkPolicy.cookieForDownload(url, cookie)?.let { request.header("Cookie", it) }
            }
            client.newCall(request.get().build()).execute().use { response ->
                classifyHttp(response.code, if (hop == 0) "BOOTH download" else "BOOTH file")
                if (!response.isRedirect) {
                    if (isBinaryDownload(response)) return url
                    throw BoothLinkGoneException("BOOTH did not return a file")
                }
                val location = response.header("Location")
                    ?: throw BoothLinkGoneException("Missing redirect target")
                url = redirectTarget(url, location, hosts)
            }
        }
        throw BoothLinkGoneException("Too many BOOTH redirects")
    }

    internal fun redirectTarget(base: String, location: String, hosts: Set<String>): String {
        val target = runCatching { URI(base).resolve(location) }.getOrNull()
            ?: throw BoothDownloadHostException(null)
        val host = BoothUrlValidator.httpsHost(target.toString())
        if ((host == "booth.pm" || host == "accounts.booth.pm") &&
            target.path.orEmpty().endsWith("/users/sign_in")
        ) throw BoothAuthenticationException("BOOTH login is required again")
        if (host == null || !BoothUrlValidator.isDownloadHost(host, hosts)) {
            throw BoothDownloadHostException(host)
        }
        return target.toString()
    }

    internal fun candidates(productUrl: String, html: String, hosts: Set<String> = emptySet()): List<String> {
        val links = (dataDownloadUrl.findAll(html) + downloadableHref.findAll(html))
            .mapNotNull { match ->
                runCatching { URI(productUrl).resolve(match.groupValues[1]).toString() }.getOrNull()
            }
            .distinct().toList()
        val allowed = links.filter { BoothUrlValidator.isAllowedDownload(it, hosts) }
        if (allowed.size != links.size) {
            val unknown = (links - allowed.toSet()).mapNotNull(BoothUrlValidator::httpsHost)
                .firstOrNull(BoothUrlValidator::isBoothSubdomain)
            if (unknown != null || allowed.isEmpty()) throw BoothDownloadHostException(unknown)
        }
        return allowed
    }

    private fun isBinaryDownload(response: okhttp3.Response): Boolean {
        if (!response.isSuccessful) return false
        val type = response.header("Content-Type").orEmpty().lowercase()
        return type.isNotBlank() && !type.contains("text/html") && !type.contains("application/json")
    }

    internal fun classifyHttp(code: Int, label: String) {
        when {
            code in 200..399 -> Unit
            code == 401 || code == 403 -> throw BoothAuthenticationException("$label authentication failed ($code)")
            code == 404 || code == 410 -> throw BoothLinkGoneException("$label disappeared ($code)")
            code == 408 || code == 425 || code == 429 || code in 500..599 ->
                throw BoothTransientException("$label is temporarily unavailable ($code)")
            else -> error("$label request failed ($code)")
        }
    }
}

object DownloadCoordinator {
    private fun workName(eventId: String, runId: Long, attempt: Int) = "booth-download-$eventId-$runId-$attempt"
    private fun workTag(eventId: String) = "booth-event-$eventId"

    fun schedule(
        context: Context,
        event: BoothEvent,
        force: Boolean = false,
        attempt: Int = 0,
        runId: Long = System.currentTimeMillis(),
        delay: Long = 0,
        delayUnit: TimeUnit = TimeUnit.SECONDS
    ) {
        if (event.state() in setOf(
                LocalState.STOPPED, LocalState.COMPLETED, LocalState.SERVER_REMOVED,
                LocalState.EXPIRED
            )) return
        val settings = SettingsStore(context).read()
        if ((!settings.autoDownload && !force) || !BoothSessionStore(context).hasSession()) return
        val network = if (settings.downloadWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val constraints = Constraints.Builder().setRequiredNetworkType(network)
            .setRequiresCharging(settings.chargingOnly).build()
        val input = Data.Builder().putString(EVENT_ID_KEY, event.eventId)
            .putInt(ATTEMPT_KEY, attempt).putLong(RUN_ID_KEY, runId).build()
        val builder = OneTimeWorkRequestBuilder<BoothDownloadWorker>()
            .setInputData(input).setConstraints(constraints).addTag(workTag(event.eventId))
        if (delay > 0) builder.setInitialDelay(delay, delayUnit)
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(event.eventId, runId, attempt), ExistingWorkPolicy.KEEP, builder.build()
        )
    }

    suspend fun scheduleIfNeeded(context: Context, event: BoothEvent): Boolean = withContext(Dispatchers.IO) {
        val workManager = WorkManager.getInstance(context)
        val hasActiveWork = runCatching {
            workManager.getWorkInfosByTag(workTag(event.eventId)).get().any { info ->
                info.state == WorkInfo.State.ENQUEUED ||
                    info.state == WorkInfo.State.RUNNING ||
                    info.state == WorkInfo.State.BLOCKED
            }
        }.getOrDefault(false)
        if (hasActiveWork) false else {
            schedule(context, event)
            true
        }
    }

    fun scheduleAfterTransientFailure(context: Context, event: BoothEvent, attempt: Int, runId: Long) {
        val next = BoothRetryPolicy.afterFailure(attempt)
        schedule(
            context, event, force = true, attempt = next.attempt,
            runId = if (next.startsNewRound) System.currentTimeMillis() else runId,
            delay = next.delaySeconds
        )
    }

    /** Rebuilds waiting WorkManager requests so newly selected constraints take effect. */
    suspend fun reapplyQueuedConstraints(context: Context) = withContext(Dispatchers.IO) {
        val settings = SettingsStore(context).read()
        val workManager = WorkManager.getInstance(context)
        val db = BoothDatabase.get(context)
        db.events().awaitingDownloads().forEach { event ->
            workManager.cancelAllWorkByTag(workTag(event.eventId))
            db.events().setState(event.eventId, LocalState.PENDING.name)
            if (settings.autoDownload && BoothSessionStore(context).hasSession()) {
                schedule(context, event, force = true)
            }
        }
    }

    /** Stops pending automatic work without turning it into a terminal failure. */
    suspend fun cancelQueued(context: Context) = withContext(Dispatchers.IO) {
        val workManager = WorkManager.getInstance(context)
        val registry = DownloadRegistry(context)
        registry.entries().values.map { it.eventId }.distinct().forEach { eventId ->
            workManager.cancelAllWorkByTag(workTag(eventId))
        }
        val db = BoothDatabase.get(context)
        db.events().awaitingDownloads().forEach { event ->
            workManager.cancelAllWorkByTag(workTag(event.eventId))
        }
        db.events().resetInterruptedDownloads()
        db.downloadFiles().resetInterrupted()
    }

    /** Logout must leave work resumable after the next login, and remove active DM jobs. */
    fun cancelForSessionClear(context: Context) {
        val app = context.applicationContext
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            val registry = DownloadRegistry(app)
            val manager = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            registry.entries().forEach { (id, ticket) ->
                runCatching { manager.remove(id) }
                registry.remove(id)
                WorkManager.getInstance(app).cancelAllWorkByTag(workTag(ticket.eventId))
            }
            val db = BoothDatabase.get(app)
            db.events().awaitingDownloads().forEach { event ->
                WorkManager.getInstance(app).cancelAllWorkByTag(workTag(event.eventId))
            }
            db.events().resetInterruptedDownloads()
            db.downloadFiles().resetInterrupted()
        }
    }

    fun retry(context: Context, event: BoothEvent) {
        WorkManager.getInstance(context).cancelAllWorkByTag(workTag(event.eventId))
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val db = BoothDatabase.get(context)
            db.events().setState(event.eventId, LocalState.PENDING.name)
            db.downloadFiles().resetIncomplete(event.eventId)
            schedule(context, event, force = true)
        }
    }

    fun stop(context: Context, event: BoothEvent) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val db = BoothDatabase.get(context)
            db.events().setState(event.eventId, LocalState.STOPPED.name)
            db.downloadFiles().resetIncomplete(event.eventId)
            WorkManager.getInstance(context).cancelAllWorkByTag(workTag(event.eventId))
            DownloadRegistry(context).idsFor(event.eventId).forEach {
                (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(it)
                DownloadRegistry(context).remove(it)
            }
        }
    }

    suspend fun reconcile(context: Context) {
        DownloadRegistry(context).entries().keys.forEach { DownloadCompletionProcessor.process(context, it) }
    }
}

class BoothDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(EVENT_ID_KEY) ?: return Result.failure()
        val attempt = inputData.getInt(ATTEMPT_KEY, 0)
        val runId = inputData.getLong(RUN_ID_KEY, System.currentTimeMillis())
        val db = BoothDatabase.get(applicationContext)
        val event = db.events().find(id) ?: return Result.failure()
        if (event.state() in setOf(
                LocalState.STOPPED, LocalState.COMPLETED, LocalState.SERVER_REMOVED,
                LocalState.EXPIRED
            )) return Result.success()
        val session = BoothSessionStore(applicationContext).cookies()
            ?: return pendingForMissingSession(db, id)
        return runCatching {
            val hosts = SettingsStore(applicationContext).downloadHosts()
            val links = BoothDownloadLinkResolver.resolveAll(event.productUrl, session, hosts)
            val latest = db.events().find(id) ?: return Result.success()
            if (latest.state() in setOf(LocalState.STOPPED, LocalState.SERVER_REMOVED, LocalState.EXPIRED)) {
                return Result.success()
            }
            db.events().setState(id, DownloadStateMachine.next(latest.state(), DownloadAction.ENQUEUE).name)
            val fileDao = db.downloadFiles()
            val previous = fileDao.forEvent(id)
            val stale = previous.filter { it.candidateIndex >= links.size }
            stale.forEach { fileDao.delete(id, it.candidateIndex) }
            val manifest = links.mapIndexed { index, _ ->
                fileDao.find(id, index) ?: DownloadFile(
                    eventId = id,
                    candidateIndex = index
                )
            }
            fileDao.insert(manifest.filter { fileDao.find(id, it.candidateIndex) == null })
            manifest.filter {
                it.state == DownloadFileState.PENDING.name ||
                    it.state == DownloadFileState.FAILED.name
            }
                .forEach { file ->
                    enqueue(links[file.candidateIndex], session, event, file.candidateIndex, attempt, runId, hosts)
                    fileDao.setState(id, file.candidateIndex, DownloadFileState.DOWNLOADING.name)
                }
            Result.success()
        }.getOrElse { failure ->
            if (!BoothSessionStore(applicationContext).hasSession() && failure !is CancellationException) {
                db.events().setState(id, LocalState.PENDING.name)
            } else when (failure) {
                is CancellationException -> throw failure
                is IOException -> {
                    db.events().setState(id, LocalState.RETRY_WAIT.name)
                    DownloadCoordinator.scheduleAfterTransientFailure(applicationContext, event, attempt, runId)
                }
                else -> DownloadFailures(applicationContext).record(id, DownloadFailure.from(failure))
            }
            Result.success()
        }
    }

    private suspend fun pendingForMissingSession(db: BoothDatabase, id: String): Result {
        db.events().setState(id, LocalState.PENDING.name)
        return Result.success()
    }

    private fun enqueue(
        link: String, cookie: String, event: BoothEvent, candidateIndex: Int,
        attempt: Int, runId: Long, hosts: Set<String>
    ) {
        require(BoothUrlValidator.isAllowedDownload(link, hosts))
        val dm = applicationContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(link)).apply {
            setTitle(event.productName())
            setDescription("BOOTH Signal")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (Uri.parse(link).host.equals("booth.pm", true)) addRequestHeader("Cookie", cookie)
            setDestinationInExternalFilesDir(
                applicationContext, Environment.DIRECTORY_DOWNLOADS,
                "${safeName(event.title)}-${event.boothId}-$runId-$attempt-$candidateIndex.part"
            )
        }
        DownloadRegistry(applicationContext).put(dm.enqueue(request), DownloadTicket(event.eventId, attempt, runId, candidateIndex))
    }

    private fun safeName(title: String): String = title.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(80).ifBlank { "booth-item" }
}

/** Maps DownloadManager IDs to event IDs without storing any session material. */
data class DownloadTicket(val eventId: String, val attempt: Int, val runId: Long, val candidateIndex: Int = 0)

class DownloadRegistry(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("download-registry", Context.MODE_PRIVATE)
    fun put(id: Long, ticket: DownloadTicket) = prefs.edit().putString(
        id.toString(), "${ticket.eventId}|${ticket.attempt}|${ticket.runId}|${ticket.candidateIndex}"
    ).apply()
    fun ticketFor(id: Long): DownloadTicket? = parse(prefs.getString(id.toString(), null))
    fun eventIdFor(id: Long): String? = ticketFor(id)?.eventId
    fun idsFor(eventId: String): List<Long> = entries().filterValues { it.eventId == eventId }.keys.toList()
    fun entries(): Map<Long, DownloadTicket> = prefs.all.mapNotNull { (key, value) ->
        val id = key.toLongOrNull()
        val ticket = parse(value as? String)
        if (id == null || ticket == null) null else id to ticket
    }.toMap()
    fun remove(id: Long) = prefs.edit().remove(id.toString()).apply()

    private fun parse(value: String?): DownloadTicket? {
        if (value.isNullOrBlank()) return null
        val parts = value.split('|')
        return if (parts.size >= 3) {
            DownloadTicket(
                parts[0], parts[1].toIntOrNull() ?: 0, parts[2].toLongOrNull() ?: 0L,
                parts.getOrNull(3)?.toIntOrNull() ?: 0
            )
        } else DownloadTicket(value, 0, 0L)
    }
}

class DownloadCompletionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (id < 0) return
        if (DownloadRegistry(context).eventIdFor(id) == null) return
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try { DownloadCompletionProcessor.process(context, id) } finally { pending.finish() }
        }
    }
}

object DownloadCompletionProcessor {
    private val processingIds = ConcurrentHashMap.newKeySet<Long>()
    private val thumbnailLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun process(context: Context, id: Long) {
        if (!processingIds.add(id)) return
        try {
            processOnce(context, id)
        } finally {
            processingIds.remove(id)
        }
    }

    private suspend fun processOnce(context: Context, id: Long) {
        val registry = DownloadRegistry(context)
        val ticket = registry.ticketFor(id) ?: return
        val eventId = ticket.eventId
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val cursor: Cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return
        cursor.use {
            if (!it.moveToFirst()) return
            val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val mediaType = it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)).orEmpty().lowercase()
            val localUri = it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
            val outcome = when {
                status == DownloadManager.STATUS_SUCCESSFUL && localUri != null &&
                    !mediaType.contains("text/html") && !mediaType.contains("application/json") -> "complete"
                status == DownloadManager.STATUS_FAILED -> "failed"
                status == DownloadManager.STATUS_SUCCESSFUL -> "permanent"
                else -> return
            }
            val db = BoothDatabase.get(context)
            val event = db.events().find(eventId) ?: run { registry.remove(id); return }
            if (event.state() in setOf(
                    LocalState.STOPPED, LocalState.SERVER_REMOVED, LocalState.EXPIRED,
                    LocalState.NOT_FREE
                )) {
                registry.remove(id)
                runCatching { manager.remove(id) }
                return
            }
            if (outcome == "complete") {
                val fileDao = db.downloadFiles()
                val actualMime = SafStorage.detectMime(context, Uri.parse(localUri), mediaType)
                val finalUri = SafStorage.selectedTree(context)?.let { tree ->
                    runCatching {
                        val productDirectory = SafStorage.findOrCreateDirectory(
                            context, tree, SafStorage.productDirectoryName(event)
                        )
                        SafStorage.copyToTree(
                            context, productDirectory, Uri.parse(localUri), actualMime,
                            SafStorage.fileName(
                                "${event.productName()}-${event.boothId}-${(ticket.candidateIndex + 1).toString().padStart(2, '0')}",
                                actualMime
                            )
                        ).getOrThrow()
                    }.getOrElse {
                        // The DownloadManager transfer succeeded, but the
                        // user-selected destination may be unavailable. Leave
                        // this candidate retryable instead of marooning it in
                        // DOWNLOADING forever.
                        fileDao.setState(
                            eventId, ticket.candidateIndex, DownloadFileState.PENDING.name
                        )
                        DownloadFailures(context).record(eventId, FailureReason.STORAGE)
                        registry.remove(id)
                        runCatching { manager.remove(id) }
                        return
                    }
                } ?: Uri.parse(localUri)
                if (fileDao.find(eventId, ticket.candidateIndex) == null) {
                    fileDao.insert(listOf(DownloadFile(eventId, ticket.candidateIndex)))
                }
                fileDao.setCompleted(
                    eventId, ticket.candidateIndex, DownloadFileState.COMPLETED.name, finalUri.toString()
                )
                val files = fileDao.forEvent(eventId)
                val allComplete = files.isNotEmpty() && files.all { it.state == DownloadFileState.COMPLETED.name }
                if (allComplete) {
                    val primary = files.firstOrNull()?.localUri ?: finalUri.toString()
                    db.events().setDownloadCompleted(eventId, LocalState.COMPLETED.name, primary)
                } else if (db.events().find(eventId)?.state() !in setOf(
                        LocalState.STOPPED, LocalState.FAILED, LocalState.SERVER_REMOVED, LocalState.EXPIRED,
                        LocalState.NOT_FREE
                    )) {
                    db.events().setState(eventId, LocalState.DOWNLOADING.name)
                }
                if (allComplete) saveThumbnailOnce(context, db, eventId)
                registry.remove(id)
                if (finalUri.toString() != localUri) manager.remove(id)
                if (allComplete) runCatching { SessionZipCoordinator.rebuild(context, event.sourcePageId) }
            } else if (outcome == "failed" && isTransientDownloadFailure(it)) {
                db.events().setState(eventId, LocalState.RETRY_WAIT.name)
                db.downloadFiles().setState(eventId, ticket.candidateIndex, DownloadFileState.PENDING.name)
                registry.remove(id)
                DownloadCoordinator.scheduleAfterTransientFailure(context, event, ticket.attempt, ticket.runId)
            } else {
                db.downloadFiles().setState(
                    eventId, ticket.candidateIndex,
                    DownloadFileState.FAILED.name
                )
                // DownloadManager's 404/410 describes this signed file request,
                // not the server's signal validity. The next server snapshot
                // decides whether the event remains eligible.
                if (!BoothSessionStore(context).hasSession()) {
                    db.events().setState(eventId, LocalState.PENDING.name)
                } else {
                    DownloadFailures(context).record(eventId, FailureReason.TRANSFER)
                }
                registry.remove(id)
            }
        }
    }

    private suspend fun saveThumbnailOnce(context: Context, db: BoothDatabase, eventId: String) {
        val lock = thumbnailLocks.computeIfAbsent(eventId) { Mutex() }
        lock.withLock {
            val latest = db.events().find(eventId) ?: return@withLock
            if (latest.thumbnailUri.isNullOrBlank()) {
                runCatching { ThumbnailStorage.save(context, latest) }
                    .getOrNull()?.let { db.events().setThumbnailUri(eventId, it.toString()) }
            }
        }
    }

    private fun isTransientDownloadFailure(cursor: Cursor): Boolean {
        val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
        return reason == DownloadManager.ERROR_HTTP_DATA_ERROR ||
            reason == DownloadManager.ERROR_CANNOT_RESUME ||
            reason == DownloadManager.ERROR_TOO_MANY_REDIRECTS ||
            reason == DownloadManager.ERROR_UNHANDLED_HTTP_CODE ||
            reason == DownloadManager.ERROR_UNKNOWN ||
            reason == 408 || reason == 425 || reason == 429 || reason in 500..599
    }
}

/** Builds a private, local ZIP from completed downloads belonging to one feed page. */
object SessionZipCoordinator {
    // Downloads from the same post share a temporary archive and destination.
    private val lock = Mutex()

    suspend fun rebuild(context: Context, sourcePageId: String) = lock.withLock {
        rebuildLocked(context, sourcePageId)
    }

    private suspend fun rebuildLocked(context: Context, sourcePageId: String) {
        if (sourcePageId.isBlank()) return
        val db = BoothDatabase.get(context)
        val items = db.events().completedBySource(sourcePageId)
            .filter { !it.downloadUri.isNullOrBlank() }
        if (items.isEmpty()) return
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "sessions")
        if (!dir.exists()) dir.mkdirs()
        val zipName = "booth-${safePart(sourcePageId)}.zip"
        val zip = File(dir, zipName)
        val temporaryZip = File(dir, "$zipName.part")
        val selectedTree = SettingsStore(context).read().saveLocation?.let(Uri::parse)
        runCatching {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temporaryZip))).use { out ->
                items.forEachIndexed { index, item ->
                    val files = db.downloadFiles().forEvent(item.eventId)
                        .filter { it.state == DownloadFileState.COMPLETED.name && !it.localUri.isNullOrBlank() }
                    // Legacy events have only downloadUri. New events use one
                    // manifest row per resolved candidate.
                    val artifacts = if (files.isEmpty()) {
                        listOf(index to Uri.parse(requireNotNull(item.downloadUri)))
                    } else files.map { it.candidateIndex to Uri.parse(requireNotNull(it.localUri)) }
                    artifacts.forEach { (candidateIndex, uri) ->
                        val extension = extensionOf(context, uri)
                        val name = "%02d-%s-%s-%02d%s".format(
                            index + 1, safePart(item.productName()).ifBlank { "item" },
                            item.boothId, candidateIndex + 1, extension
                        )
                        out.putNextEntry(ZipEntry(name))
                        SafStorage.openInput(context, uri).use { input ->
                            BufferedInputStream(input).use { it.copyTo(out) }
                        }
                        out.closeEntry()
                    }
                    item.thumbnailUri?.let(Uri::parse)?.let { preview ->
                        val previewExtension = extensionOf(context, preview)
                        val previewName = "%02d-%s-%s-preview%s".format(
                            index + 1, safePart(item.productName()).ifBlank { "item" },
                            item.boothId, previewExtension
                        )
                        out.putNextEntry(ZipEntry(previewName))
                        SafStorage.openInput(context, preview).use { input ->
                            BufferedInputStream(input).use { it.copyTo(out) }
                        }
                        out.closeEntry()
                    }
                }
            }
            val resultUri = selectedTree?.let { tree ->
                SafStorage.copyToTree(
                    context, tree, Uri.fromFile(temporaryZip), "application/zip", zipName
                ).getOrThrow()
            } ?: run {
                temporaryZip.copyTo(zip, overwrite = true)
                Uri.fromFile(zip)
            }
            temporaryZip.delete()
            items.mapNotNull { it.zipUri }.map(Uri::parse)
                .filter { it.scheme == "content" && it != resultUri }
                .distinct().forEach { old ->
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, old) }
                }
            items.forEach { db.events().setZipUri(it.eventId, resultUri.toString()) }
        }.onFailure {
            temporaryZip.delete()
        }
    }

    private fun safePart(value: String): String = SafStorage.safeFileName(value).take(60)
    private fun extensionOf(context: Context, uri: Uri): String {
        val detected = SafStorage.detectMime(context, uri, context.contentResolver.getType(uri).orEmpty())
        val detectedExtension = SafStorage.extensionForMime(detected)
        if (detectedExtension != ".bin") return detectedExtension
        val value = Uri.decode(uri.lastPathSegment.orEmpty()).substringAfterLast('/')
        return Regex("\\.(?:zip|pdf|png|jpe?g|webp|unitypackage)$", RegexOption.IGNORE_CASE).find(value)?.value ?: ".bin"
    }
}
