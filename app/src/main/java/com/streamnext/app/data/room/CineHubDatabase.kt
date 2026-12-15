package com.streamnext.app.data.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [WatchHistoryEntity::class, BookmarkEntity::class, OfflineDownloadEntity::class],
    version = 3,
    exportSchema = false
)
abstract class CineHubDatabase : RoomDatabase() {
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun offlineDownloadDao(): OfflineDownloadDao

    companion object {
        @Volatile
        private var INSTANCE: CineHubDatabase? = null

        fun getDatabase(context: Context): CineHubDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    CineHubDatabase::class.java,
                    "cinehub_local_database"
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}
