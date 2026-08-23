package com.drjin.boothsignal

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SafStorageDeviceTest {
    @Test fun selectedFolderSupportsAtomicCopyReadAndCleanup() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tree = requireNotNull(SafStorage.selectedTree(context))
        val source = File(context.cacheDir, "saf-smoke-source.txt").apply {
            writeText("booth-saf-ok")
        }
        val destination = SafStorage.copyToTree(
            context, tree, Uri.fromFile(source), "text/plain", "booth-saf-smoke.txt"
        ).getOrThrow()
        try {
            val value = SafStorage.openInput(context, destination).bufferedReader().use { it.readText() }
            assertEquals("booth-saf-ok", value)
        } finally {
            DocumentsContract.deleteDocument(context.contentResolver, destination)
            source.delete()
        }
    }
}
