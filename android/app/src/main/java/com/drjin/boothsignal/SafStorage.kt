package com.drjin.boothsignal

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream

/** Storage Access Framework helpers for the user-selected download tree. */
object SafStorage {
    fun selectedTree(context: Context): Uri? =
        SettingsStore(context).read().saveLocation?.let(Uri::parse)

    fun createDocument(context: Context, tree: Uri, mimeType: String, displayName: String): Uri {
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree)
        )
        return requireNotNull(
            DocumentsContract.createDocument(
                context.contentResolver,
                parent,
                mimeType.ifBlank { "application/octet-stream" },
                safeFileName(displayName)
            )
        ) { "Could not create a document in the selected folder" }
    }

    fun copyToTree(
        context: Context,
        tree: Uri,
        source: Uri,
        mimeType: String,
        displayName: String
    ): Result<Uri> = runCatching {
        val finalName = safeFileName(displayName)
        val partial = createDocument(context, tree, mimeType, "$finalName.part")
        try {
            openInput(context, source).use { input ->
                requireNotNull(context.contentResolver.openOutputStream(partial, "w")) {
                    "Could not open the selected destination"
                }.use { output -> input.copyTo(output) }
            }
            DocumentsContract.renameDocument(context.contentResolver, partial, finalName)
                ?: run {
                    val destination = createDocument(context, tree, mimeType, finalName)
                    try {
                        openInput(context, source).use { input ->
                            requireNotNull(context.contentResolver.openOutputStream(destination, "w"))
                                .use { output -> input.copyTo(output) }
                        }
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, partial) }
                        destination
                    } catch (failure: Throwable) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, destination) }
                        throw failure
                    }
                }
        } catch (failure: Throwable) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, partial) }
            throw failure
        }
    }

    fun openInput(context: Context, uri: Uri): InputStream =
        if (uri.scheme.equals("file", true)) {
            FileInputStream(File(requireNotNull(uri.path)))
        } else {
            requireNotNull(context.contentResolver.openInputStream(uri)) { "Could not open downloaded file" }
        }

    fun openOutput(context: Context, uri: Uri): OutputStream =
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Could not open output file" }

    fun fileName(title: String, mimeType: String): String {
        val base = safeFileName(title).ifBlank { "booth-item" }
        val expected = extensionForMime(mimeType)
        if (expected != ".bin" && base.endsWith(expected, ignoreCase = true)) return base
        val recognized = setOf(".zip", ".pdf", ".png", ".jpg", ".jpeg", ".webp", ".unitypackage")
        if (expected == ".bin" && recognized.any { base.endsWith(it, ignoreCase = true) }) return base
        return base + expected
    }

    fun safeFileName(value: String): String =
        value.replace(Regex("[\\p{Cc}/\\\\:*?\"<>|]+"), "_")
            .replace(Regex("\\s+"), " ")
            .take(100)
            .trim { it == ' ' || it == '.' || it == '_' }
            .ifBlank { "booth-item" }

    fun extensionForMime(mimeType: String): String = when (mimeType.lowercase().substringBefore(';')) {
        "application/zip", "application/x-zip-compressed" -> ".zip"
        "application/pdf" -> ".pdf"
        "image/png" -> ".png"
        "image/jpeg" -> ".jpg"
        "image/webp" -> ".webp"
        else -> ".bin"
    }

    fun detectMime(context: Context, uri: Uri, reported: String = ""): String = runCatching {
        openInput(context, uri).use { input ->
            val signature = ByteArray(4)
            val count = input.read(signature)
            if (count == 4 && signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte() &&
                (signature[2] == 0x03.toByte() || signature[2] == 0x05.toByte() || signature[2] == 0x07.toByte())
            ) "application/zip" else reported
        }
    }.getOrDefault(reported)

    fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        }
    }.getOrNull()
}
