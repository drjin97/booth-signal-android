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
import java.net.URI
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.TimeUnit

private const val EVENT_ID_KEY = "eventId"
private const val ATTEMPT_KEY = "attempt"
private const val RUN_ID_KEY = "runId"
private const val ATTEMPTS_PER_ROUND = 3
private const val RETRY_ROUND_DELAY_MINUTES = 10L
class BoothNotFreeException(message: String) : Exception(message)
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
    private val dataDownloadUrl = Regex("data-download-url\\s*=\\s*[\\\"]([^\\\"]+)[\\\"]", RegexOption.IGNORE_CASE)
    private val downloadableHref = Regex("href\\s*=\\s*[\\\"]([^\\\"]*/downloadables/[^\\\"]+)[\\\"]", RegexOption.IGNORE_CASE)
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

    fun resolve(productUrl: String, cookie: String): String {
        require(BoothUrlValidator.isAllowed(productUrl)) { "Invalid BOOTH product URL" }
        val request = Request.Builder().url(productUrl).header("Cookie", cookie).get().build()
        client.newCall(request).execute().use { response ->
            if (response.isRedirect) throw BoothAuthenticationException("BOOTH login expired")
            classifyHttp(response.code, "BOOTH page")
            val html = response.body?.string().orEmpty()
            if (!BoothFreeItemDetector.isFree(html)) throw BoothNotFreeException("BOOTH item is not confirmed free")
            val downloadCandidates = candidates(productUrl, html)
            if (downloadCandidates.isEmpty()) throw BoothLinkGoneException("BOOTH download link is no longer present")
            downloadCandidates.firstOrNull()?.let { candidate ->
                // Reject a direct-link redirect before handing the URL to
                // DownloadManager. It prevents the authenticated cookie from
                // being intentionally sent to a cross-host Location header.
                val probe = Request.Builder().url(candidate).header("Cookie", cookie).get().build()
                client.newCall(probe).execute().use { direct ->
                    classifyHttp(direct.code, "BOOTH download")
                    if (direct.isRedirect) {
                        val location = direct.header("Location")
                            ?: throw BoothAuthenticationException("BOOTH download redirected without a target")
                        val redirected = runCatching { URI(candidate).resolve(location).toString() }
                            .getOrNull()?.takeIf(BoothUrlValidator::isAllowedDownload)
                        if (redirected != null) {
                            val finalProbe = Request.Builder().url(redirected).get().build()
                            client.newCall(finalProbe).execute().use { final ->
                                classifyHttp(final.code, "BOOTH file")
                                if (isBinaryDownload(final)) return redirected
                            }
                        } else throw BoothAuthenticationException("BOOTH login is required again")
                    } else if (isBinaryDownload(direct)) {
                        return candidate
                    }
                }
            }
        }
        // BOOTH can require JavaScript or a newer login flow to reveal a link.
        // A background worker cannot safely drive a WebView, so no guessed URL is used.
        throw BoothLinkGoneException("BOOTH download link is no longer usable")
    }

    internal fun candidates(productUrl: String, html: String): List<String> =
        (dataDownloadUrl.findAll(html) + downloadableHref.findAll(html))
            .mapNotNull { match ->
                runCatching { URI(productUrl).resolve(match.groupValues[1]).toString() }.getOrNull()
            }
            .filter(BoothUrlValidator::isAllowedDownload)
            .distinct()
            .toList()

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
        if (event.isSignalExpired()) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                BoothDatabase.get(context).events().setState(event.eventId, LocalState.EXPIRED.name)
            }
            return
        }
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

    fun retry(context: Context, event: BoothEvent) {
        WorkManager.getInstance(context).cancelAllWorkByTag(workTag(event.eventId))
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            BoothDatabase.get(context).events().setState(event.eventId, LocalState.PENDING.name)
            schedule(context, event, force = true)
        }
    }

    fun stop(context: Context, event: BoothEvent) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            BoothDatabase.get(context).events().setState(event.eventId, LocalState.STOPPED.name)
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
        if (event.state() == LocalState.STOPPED || event.state() == LocalState.COMPLETED) return Result.success()
        if (event.isSignalExpired()) {
            db.events().setState(id, LocalState.EXPIRED.name)
            return Result.success()
        }
        val session = BoothSessionStore(applicationContext).cookies()
            ?: return fail(db, id, "BOOTH login required")
        return runCatching {
            val link = BoothDownloadLinkResolver.resolve(event.productUrl, session)
            val latest = db.events().find(id) ?: return Result.success()
            if (latest.state() == LocalState.STOPPED) return Result.success()
            db.events().setState(id, DownloadStateMachine.next(latest.state(), DownloadAction.ENQUEUE).name)
            enqueue(link, session, event, attempt, runId)
            Result.success()
        }.getOrElse { failure ->
            when (failure) {
                is CancellationException -> throw failure
                is BoothNotFreeException -> db.events().setState(id, LocalState.NOT_FREE.name)
                is BoothLinkGoneException -> db.events().setState(id, LocalState.EXPIRED.name)
                is BoothAuthenticationException -> db.events().setState(id, LocalState.FAILED.name)
                is IOException -> {
                    db.events().setState(id, LocalState.RETRY_WAIT.name)
                    DownloadCoordinator.scheduleAfterTransientFailure(applicationContext, event, attempt, runId)
                }
                else -> db.events().setState(id, LocalState.FAILED.name)
            }
            Result.success()
        }
    }

    private suspend fun fail(db: BoothDatabase, id: String, message: String): Result {
        db.events().setState(id, LocalState.FAILED.name)
        return Result.failure(Data.Builder().putString("reason", message).build())
    }

    private suspend fun enqueue(link: String, cookie: String, event: BoothEvent, attempt: Int, runId: Long) {
        require(BoothUrlValidator.isAllowedDownload(link))
        val dm = applicationContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(link)).apply {
            setTitle(event.productName())
            setDescription("BOOTH Signal")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (Uri.parse(link).host.equals("booth.pm", true)) addRequestHeader("Cookie", cookie)
            setDestinationInExternalFilesDir(
                applicationContext, Environment.DIRECTORY_DOWNLOADS,
                "${safeName(event.title)}-$runId-$attempt.part"
            )
        }
        DownloadRegistry(applicationContext).put(dm.enqueue(request), DownloadTicket(event.eventId, attempt, runId))
    }

    private fun safeName(title: String): String = title.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(80).ifBlank { "booth-item" }
}

/** Maps DownloadManager IDs to event IDs without storing any session material. */
data class DownloadTicket(val eventId: String, val attempt: Int, val runId: Long)

class DownloadRegistry(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("download-registry", Context.MODE_PRIVATE)
    fun put(id: Long, ticket: DownloadTicket) = prefs.edit().putString(
        id.toString(), "${ticket.eventId}|${ticket.attempt}|${ticket.runId}"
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
        return if (parts.size == 3) {
            DownloadTicket(parts[0], parts[1].toIntOrNull() ?: 0, parts[2].toLongOrNull() ?: 0L)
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
    suspend fun process(context: Context, id: Long) {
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
            if (outcome == "complete") {
                val actualMime = SafStorage.detectMime(context, Uri.parse(localUri), mediaType)
                val finalUri = SafStorage.selectedTree(context)?.let { tree ->
                    SafStorage.copyToTree(
                        context, tree, Uri.parse(localUri), actualMime,
                        SafStorage.fileName("${event.productName()}-${event.boothId}", actualMime)
                    ).getOrElse {
                        db.events().setState(eventId, LocalState.FAILED.name)
                        registry.remove(id)
                        return
                    }
                } ?: Uri.parse(localUri)
                db.events().setDownloadCompleted(eventId, LocalState.COMPLETED.name, finalUri.toString())
                runCatching { ThumbnailStorage.save(context, event) }
                    .getOrNull()?.let { db.events().setThumbnailUri(eventId, it.toString()) }
                registry.remove(id)
                if (finalUri.toString() != localUri) manager.remove(id)
                runCatching {
                    SessionZipCoordinator.rebuild(context, event.sourcePageId)
                }
            } else if (outcome == "failed" && isTransientDownloadFailure(it)) {
                db.events().setState(eventId, LocalState.RETRY_WAIT.name)
                registry.remove(id)
                DownloadCoordinator.scheduleAfterTransientFailure(context, event, ticket.attempt, ticket.runId)
            } else {
                val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                db.events().setState(
                    eventId,
                    if (reason == 404 || reason == 410) LocalState.EXPIRED.name else LocalState.FAILED.name
                )
                registry.remove(id)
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
    suspend fun rebuild(context: Context, sourcePageId: String) {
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
                    val uri = Uri.parse(item.downloadUri)
                    val extension = extensionOf(context, uri)
                    val name = "%02d-%s-%s%s".format(index + 1, safePart(item.productName()).ifBlank { "item" }, item.boothId, extension)
                    out.putNextEntry(ZipEntry(name))
                    SafStorage.openInput(context, uri).use { input ->
                        BufferedInputStream(input).use { it.copyTo(out) }
                    }
                    out.closeEntry()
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
