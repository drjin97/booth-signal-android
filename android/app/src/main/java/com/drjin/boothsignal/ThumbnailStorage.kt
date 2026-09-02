package com.drjin.boothsignal

import android.content.Context
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Downloads a public BOOTH preview into the same user-selected tree as the item. */
object ThumbnailStorage {
    private const val MAX_THUMBNAIL_BYTES = 10L * 1024L * 1024L
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    suspend fun save(context: Context, event: BoothEvent): Uri? = withContext(Dispatchers.IO) {
        val url = event.thumbnailUrl?.takeIf(::isAllowedThumbnail) ?: return@withContext null
        val temporary = File.createTempFile("booth-preview-", ".tmp", context.cacheDir)
        try {
            val request = Request.Builder().url(url).header("Accept", "image/*").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (!contentType.substringBefore(';').startsWith("image/")) return@withContext null
                val extension = when {
                    contentType.contains("png") -> ".png"
                    contentType.contains("webp") -> ".webp"
                    else -> ".jpg"
                }
                val mimeType = when (extension) {
                    ".png" -> "image/png"
                    ".webp" -> "image/webp"
                    else -> "image/jpeg"
                }
                val body = response.body ?: return@withContext null
                if (body.contentLength() > MAX_THUMBNAIL_BYTES) return@withContext null
                body.byteStream().use { input ->
                    temporary.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_THUMBNAIL_BYTES) return@withContext null
                            output.write(buffer, 0, count)
                        }
                    }
                }
                val base = SafStorage.safeFileName("${event.productName()}-${event.boothId}-preview")
                val name = base + extension
                val tree = SafStorage.selectedTree(context)
                if (tree != null) {
                    val productDirectory = SafStorage.findOrCreateDirectory(
                        context, tree, SafStorage.productDirectoryName(event)
                    )
                    SafStorage.findChild(context, productDirectory, name)
                        ?: SafStorage.copyToTree(
                            context, productDirectory, Uri.fromFile(temporary), mimeType, name
                        ).getOrNull()
                } else {
                    val directory = File(
                        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                        SafStorage.productDirectoryName(event)
                    ).apply { mkdirs() }
                    val destination = File(directory, name)
                    temporary.copyTo(destination, overwrite = true)
                    Uri.fromFile(destination)
                }
            }
        } finally {
            temporary.delete()
        }
    }
}
