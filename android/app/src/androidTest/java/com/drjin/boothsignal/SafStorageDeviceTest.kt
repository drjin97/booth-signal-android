package com.drjin.boothsignal

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SafStorageDeviceTest {
    @Test fun selectedFolderSupportsAtomicCopyReadAndCleanup() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tree = SafStorage.selectedTree(context)
        assumeTrue("Select a persistent save folder before running this device smoke test", tree != null)
        val selectedTree = requireNotNull(tree)
        val source = File(context.cacheDir, "saf-smoke-source.txt").apply {
            writeText("booth-saf-ok")
        }
        val destination = SafStorage.copyToTree(
            context, selectedTree, Uri.fromFile(source), "text/plain", "booth-saf-smoke.txt"
        ).getOrThrow()
        try {
            val value = SafStorage.openInput(context, destination).bufferedReader().use { it.readText() }
            assertEquals("booth-saf-ok", value)
        } finally {
            DocumentsContract.deleteDocument(context.contentResolver, destination)
            source.delete()
        }
    }

    @Test fun selectedFolderReusesProductSubdirectory() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tree = SafStorage.selectedTree(context)
        assumeTrue("Select a persistent save folder before running this device smoke test", tree != null)
        val selectedTree = requireNotNull(tree)
        val folderName = "booth-saf-folder-${System.currentTimeMillis()}"
        val first = SafStorage.findOrCreateDirectory(context, selectedTree, folderName)
        val second = SafStorage.findOrCreateDirectory(context, selectedTree, folderName)
        try {
            assertEquals(first, second)
        } finally {
            DocumentsContract.deleteDocument(context.contentResolver, first)
        }
    }
}
