package com.drjin.boothsignal

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [BoothEvent::class, DownloadFile::class], version = 4, exportSchema = false)
abstract class BoothDatabase : RoomDatabase() {
    abstract fun events(): BoothDao
    abstract fun downloadFiles(): DownloadFileDao

    companion object {
        @Volatile private var instance: BoothDatabase? = null
        fun get(context: Context): BoothDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, BoothDatabase::class.java, "booth-signal.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().also { instance = it }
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
                db.execSQL("CREATE INDEX IF NOT EXISTS index_download_files_eventId ON download_files(eventId)")
            }
        }
    }
}
