package com.drjin.boothsignal

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [BoothEvent::class, DownloadFile::class], version = 5, exportSchema = false)
abstract class BoothDatabase : RoomDatabase() {
    abstract fun events(): BoothDao
    abstract fun downloadFiles(): DownloadFileDao

    companion object {
        @Volatile private var instance: BoothDatabase? = null
        fun get(context: Context): BoothDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, BoothDatabase::class.java, "booth-signal.db")
                .addMigrations(*allMigrations).build().also { instance = it }
        }

        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE events ADD COLUMN sourcePageId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE events ADD COLUMN downloadUri TEXT")
                db.execSQL("ALTER TABLE events ADD COLUMN zipUri TEXT")
                db.execSQL("UPDATE events SET sourcePageId = 'legacy:' || eventId WHERE sourcePageId = ''")
            }
        }

        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE events ADD COLUMN displayTitle TEXT")
                db.execSQL("ALTER TABLE events ADD COLUMN thumbnailUrl TEXT")
                db.execSQL("ALTER TABLE events ADD COLUMN thumbnailUri TEXT")
            }
        }

        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS download_files (" +
                        "eventId TEXT NOT NULL, " +
                        "candidateIndex INTEGER NOT NULL, " +
                        "localUri TEXT, " +
                        "state TEXT NOT NULL, " +
                        "PRIMARY KEY(eventId, candidateIndex))"
                )
                // 1.0.5 accidentally created this index even though DownloadFile
                // does not declare it. Remove it so Room's expected schema and
                // the on-disk schema are identical, including after a partial
                // failed upgrade that left the index behind at user_version 3.
                db.execSQL("DROP INDEX IF EXISTS index_download_files_eventId")
            }
        }

        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // EXPIRED was produced only by the old client-side 36-hour
                // rule. Remove those unfinished rows so a new server snapshot
                // can re-add an actually active item without preserving a
                // false local expiration label.
                db.execSQL("DELETE FROM events WHERE localState = 'EXPIRED'")
                // Older clients also made a local free/paid decision. Treat
                // those rows as server-managed history; a current snapshot
                // can re-add the event only after the server confirms it.
                db.execSQL("UPDATE events SET localState = 'SERVER_REMOVED' WHERE localState = 'NOT_FREE'")
                db.execSQL(
                    "DELETE FROM download_files WHERE eventId NOT IN (SELECT eventId FROM events)"
                )
            }
        }

        private val allMigrations
            get() = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
    }
}
