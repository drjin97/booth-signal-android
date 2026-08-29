package com.drjin.boothsignal

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoothDatabaseMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun v3DatabaseFromFailedV1_0_5UpgradeMigratesToV5() {
        val name = databaseName("failed-105")
        try {
            createV3Database(name)
            withOpenDatabase(name) { database ->
                assertLegacyEventStillExists(database)
                assertNoUnexpectedDownloadFileIndex(database)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun partialV3DatabaseWithBadIndexIsRepairedDuringMigration() {
        val name = databaseName("partial")
        try {
            createV3Database(name, includeBadDownloadIndex = true)
            withOpenDatabase(name) { database ->
                assertLegacyEventStillExists(database)
                assertNoUnexpectedDownloadFileIndex(database)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun existingV1_0_5V4DatabaseOpens() {
        val name = databaseName("existing-105")
        try {
            createRawDatabase(name, 4) {
                createEventsTable(this)
                createDownloadFilesTable(this)
            }
            withOpenDatabase(name) { database -> assertNoUnexpectedDownloadFileIndex(database) }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun legacyClientExpiredRowsAreRemovedBeforeTheServerSnapshot() {
        val name = databaseName("legacy-expired")
        try {
            createRawDatabase(name, 4) {
                createEventsTable(this)
                createDownloadFilesTable(this)
                execSQL(
                    "INSERT INTO events " +
                        "(eventId, sourcePageId, boothId, title, productUrl, detectedAt, localState) " +
                        "VALUES ('old-expired', 'legacy-page', '123', 'Old item', " +
                        "'https://booth.pm/ko/items/123', '2026-08-20T00:00:00+09:00', 'EXPIRED')"
                )
                execSQL(
                    "INSERT INTO download_files (eventId, candidateIndex, state) " +
                        "VALUES ('old-expired', 0, 'FAILED')"
                )
                execSQL(
                    "INSERT INTO events " +
                        "(eventId, sourcePageId, boothId, title, productUrl, detectedAt, localState) " +
                        "VALUES ('old-not-free', 'legacy-page', '456', 'Old item', " +
                        "'https://booth.pm/ko/items/456', '2026-08-20T00:00:00+09:00', 'NOT_FREE')"
                )
            }
            withOpenDatabase(name) { database ->
                database.openHelper.writableDatabase.query(
                    "SELECT COUNT(*) FROM events WHERE localState = 'EXPIRED'"
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                }
                database.openHelper.writableDatabase.query(
                    "SELECT localState FROM events WHERE eventId = 'old-not-free'"
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(LocalState.SERVER_REMOVED.name, cursor.getString(0))
                }
                database.openHelper.writableDatabase.query(
                    "SELECT COUNT(*) FROM download_files WHERE eventId = 'old-expired'"
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun freshInstallCreatesTheExpectedV5Schema() {
        val name = databaseName("fresh")
        try {
            withOpenDatabase(name) { database -> assertNoUnexpectedDownloadFileIndex(database) }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun openDatabase(name: String): BoothDatabase =
        Room.databaseBuilder(context, BoothDatabase::class.java, name)
            .addMigrations(
                BoothDatabase.MIGRATION_1_2,
                BoothDatabase.MIGRATION_2_3,
                BoothDatabase.MIGRATION_3_4,
                BoothDatabase.MIGRATION_4_5
            )
            .allowMainThreadQueries()
            .build()

    private fun withOpenDatabase(name: String, block: (BoothDatabase) -> Unit) {
        val database = openDatabase(name)
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun createV3Database(name: String, includeBadDownloadIndex: Boolean = false) {
        createRawDatabase(name, 3) {
            createEventsTable(this)
            execSQL(
                "INSERT INTO events " +
                    "(eventId, sourcePageId, boothId, title, productUrl, detectedAt, localState) " +
                    "VALUES ('legacy-event', 'legacy-page', '123', 'Legacy item', " +
                    "'https://booth.pm/ko/items/123', '2026-08-28T00:00:00+09:00', 'COMPLETED')"
            )
            if (includeBadDownloadIndex) {
                createDownloadFilesTable(this)
                execSQL("CREATE INDEX index_download_files_eventId ON download_files(eventId)")
            }
        }
    }

    private fun createRawDatabase(name: String, version: Int, block: SQLiteDatabase.() -> Unit) {
        val database = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        try {
            database.version = version
            database.block()
        } finally {
            database.close()
        }
    }

    private fun createEventsTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE events (" +
                "eventId TEXT NOT NULL, sourcePageId TEXT NOT NULL, boothId TEXT NOT NULL, " +
                "title TEXT NOT NULL, productUrl TEXT NOT NULL, detectedAt TEXT NOT NULL, " +
                "localState TEXT NOT NULL, downloadUri TEXT, zipUri TEXT, displayTitle TEXT, " +
                "thumbnailUrl TEXT, thumbnailUri TEXT, PRIMARY KEY(eventId))"
        )
        db.execSQL("CREATE UNIQUE INDEX index_events_eventId ON events(eventId)")
    }

    private fun createDownloadFilesTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE download_files (" +
                "eventId TEXT NOT NULL, candidateIndex INTEGER NOT NULL, localUri TEXT, " +
                "state TEXT NOT NULL, PRIMARY KEY(eventId, candidateIndex))"
        )
    }

    private fun assertLegacyEventStillExists(database: BoothDatabase) {
        database.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM events WHERE eventId = 'legacy-event'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
    }

    private fun assertNoUnexpectedDownloadFileIndex(database: BoothDatabase) {
        val names = mutableListOf<String>()
        database.openHelper.writableDatabase.query("PRAGMA index_list('download_files')").use { cursor ->
            while (cursor.moveToNext()) names += cursor.getString(1)
        }
        assertFalse(names.contains("index_download_files_eventId"))
    }

    private fun databaseName(label: String) = "booth-migration-$label-${System.nanoTime()}.db"
}
