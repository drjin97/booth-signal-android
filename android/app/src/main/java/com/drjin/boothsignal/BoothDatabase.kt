package com.drjin.boothsignal

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [BoothEvent::class], version = 3, exportSchema = false)
abstract class BoothDatabase : RoomDatabase() {
    abstract fun events(): BoothDao

    companion object {
        @Volatile private var instance: BoothDatabase? = null
        fun get(context: Context): BoothDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, BoothDatabase::class.java, "booth-signal.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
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
    }
}
