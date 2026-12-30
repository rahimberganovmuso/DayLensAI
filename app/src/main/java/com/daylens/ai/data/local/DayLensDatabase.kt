package com.daylens.ai.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DailySummaryEntity::class,
        ActivityLogEntity::class,
        PlanItemEntity::class,
        AppUsageSnapshotEntity::class,
        AppCategoryRuleEntity::class,
        HealthSnapshotEntity::class,
        ChatMessageEntity::class,
        ReportRecordEntity::class,
        SyncQueueItemEntity::class,
        DriveFolderCacheEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class DayLensDatabase : RoomDatabase() {
    abstract fun dailySummaryDao(): DailySummaryDao
    abstract fun activityLogDao(): ActivityLogDao
    abstract fun planItemDao(): PlanItemDao
    abstract fun appUsageDao(): AppUsageDao
    abstract fun healthSnapshotDao(): HealthSnapshotDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun reportRecordDao(): ReportRecordDao
    abstract fun syncQueueDao(): SyncQueueDao

    companion object {
        @Volatile
        private var INSTANCE: DayLensDatabase? = null

        fun getInstance(context: Context): DayLensDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DayLensDatabase::class.java,
                    "daylens_ai.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
