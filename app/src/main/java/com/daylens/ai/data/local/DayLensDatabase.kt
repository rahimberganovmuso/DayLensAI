package com.daylens.ai.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
    version = 3,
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

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE chat_messages ADD COLUMN channel TEXT NOT NULL DEFAULT 'PLAN_TOMORROW'"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_chat_messages_channel ON chat_messages(channel)"
                )
                db.execSQL(
                    """
                    UPDATE chat_messages SET channel = CASE
                        WHEN content LIKE 'Sunday Reflection:%' THEN 'SUNDAY_REFLECTION'
                        WHEN content LIKE '%Re-plan%' OR content LIKE '%qayta rejalashtirish%' OR content LIKE '%Перепланировать%' THEN 'REPLAN_TODAY'
                        WHEN targetPlanDate = date AND targetPlanDate != '' THEN 'PLAN_TODAY'
                        WHEN targetPlanDate != '' THEN 'PLAN_TOMORROW'
                        ELSE 'FREE_CHAT'
                    END
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE daily_summaries ADD COLUMN aiProductivityScore REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE daily_summaries ADD COLUMN aiHealthScore REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE daily_summaries ADD COLUMN aiExerciseMinutes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE daily_summaries ADD COLUMN eveningCheckInDone INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): DayLensDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DayLensDatabase::class.java,
                    "daylens_ai.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
