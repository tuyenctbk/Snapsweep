package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CleanupRecordEntity::class,
        KeptMediaEntity::class,
        UserStatsEntity::class,
        TaggedMediaEntity::class,
        PendingTrashEntity::class,
        MediaAnalysisCacheEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cleanupDao(): CleanupDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS tagged_media (
                        mediaId INTEGER NOT NULL PRIMARY KEY,
                        uriString TEXT NOT NULL,
                        tagType TEXT NOT NULL,
                        fileHash TEXT NOT NULL,
                        tagReason TEXT NOT NULL,
                        taggedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pending_trash (
                        uniqueKey TEXT NOT NULL PRIMARY KEY,
                        mediaId INTEGER NOT NULL,
                        uriString TEXT NOT NULL,
                        title TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        dateTakenMillis INTEGER NOT NULL,
                        categoryName TEXT NOT NULL,
                        width INTEGER NOT NULL,
                        height INTEGER NOT NULL,
                        blurScore REAL NOT NULL,
                        hash TEXT NOT NULL,
                        isVideo INTEGER NOT NULL,
                        burstGroupId TEXT,
                        isBestInBurst INTEGER NOT NULL,
                        trashedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS media_analysis_cache (
                        mediaId INTEGER NOT NULL PRIMARY KEY,
                        dateModifiedMillis INTEGER NOT NULL,
                        blurScore REAL NOT NULL,
                        perceptualHash TEXT NOT NULL,
                        mlCategoryName TEXT,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "snapsweep_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
