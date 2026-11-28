package com.onsite.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SiteEntity::class, WorkerEntity::class, LocationEventEntity::class, AlertEventEntity::class],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class OnSiteDatabase : RoomDatabase() {
    abstract fun siteDao(): SiteDao
    abstract fun workerDao(): WorkerDao
    abstract fun outboxDao(): OutboxDao
    abstract fun alertDao(): AlertDao

    companion object {
        fun build(context: Context): OnSiteDatabase =
            Room.databaseBuilder(context, OnSiteDatabase::class.java, "onsite.db")
                // WAL lets the service write while the UI reads without blocking.
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(MIGRATION_1_2)
                .build()

        /** v2: optional L2 / L3 layer polygons per site ("" = empty list, see Converters). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sites ADD COLUMN layer2 TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sites ADD COLUMN layer3 TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
