package com.drjin.boothsignal

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** Repairs legacy SAF names that mistook date suffixes such as `8.24` for file extensions. */
object StoredDownloadRepair {
    suspend fun run(context: Context) {
        val db = BoothDatabase.get(context)
        val dao = db.events()
        val changedSources = mutableSetOf<String>()
        dao.completed().forEach { event ->
            val current = event.downloadUri?.let(Uri::parse) ?: return@forEach
            if (current.scheme != "content") return@forEach
            val currentName = SafStorage.displayName(context, current) ?: return@forEach
            val reportedMime = runCatching { context.contentResolver.getType(current).orEmpty() }.getOrDefault("")
            val mime = SafStorage.detectMime(context, current, reportedMime)
            val desired = SafStorage.fileName("${event.productName()}-${event.boothId}", mime)
            // A numbered file belongs to the download manifest. Renaming it
            // here would invalidate its URI on the next launch.
            val needsRename = currentName != desired && db.downloadFiles().forEvent(event.eventId).isEmpty()
            val finalUri = if (!needsRename) current else runCatching {
                DocumentsContract.renameDocument(context.contentResolver, current, desired)
            }.getOrNull() ?: current
            if (needsRename && SafStorage.displayName(context, finalUri) == desired) {
                dao.setDownloadUri(event.eventId, finalUri.toString())
                changedSources += event.sourcePageId
            }
            if (event.thumbnailUri.isNullOrBlank()) {
                runCatching { ThumbnailStorage.save(context, event) }
                    .getOrNull()?.let { dao.setThumbnailUri(event.eventId, it.toString()) }
            }
        }
        changedSources.forEach { SessionZipCoordinator.rebuild(context, it) }
    }
}
