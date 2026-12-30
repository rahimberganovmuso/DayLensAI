package com.daylens.ai.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DailySummaryDao {
    @Query("SELECT * FROM daily_summaries WHERE date = :date LIMIT 1")
    fun observeByDate(date: String): Flow<DailySummaryEntity?>

    @Query("SELECT * FROM daily_summaries WHERE date = :date LIMIT 1")
    suspend fun getByDate(date: String): DailySummaryEntity?

    @Query("SELECT * FROM daily_summaries WHERE date BETWEEN :startDate AND :endDate ORDER BY date ASC")
    fun observeRange(startDate: String, endDate: String): Flow<List<DailySummaryEntity>>

    @Query("SELECT * FROM daily_summaries WHERE date BETWEEN :startDate AND :endDate ORDER BY date ASC")
    suspend fun getRange(startDate: String, endDate: String): List<DailySummaryEntity>

    @Query("SELECT * FROM daily_summaries ORDER BY date DESC")
    suspend fun getAll(): List<DailySummaryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(summary: DailySummaryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(summaries: List<DailySummaryEntity>)
}

@Dao
interface ActivityLogDao {
    @Query("SELECT * FROM activity_logs WHERE date = :date ORDER BY startTimeMs ASC")
    fun observeByDate(date: String): Flow<List<ActivityLogEntity>>

    @Query("SELECT * FROM activity_logs WHERE date = :date ORDER BY startTimeMs ASC")
    suspend fun getByDate(date: String): List<ActivityLogEntity>

    @Query("SELECT * FROM activity_logs WHERE date BETWEEN :startDate AND :endDate ORDER BY startTimeMs ASC")
    suspend fun getRange(startDate: String, endDate: String): List<ActivityLogEntity>

    @Query("SELECT * FROM activity_logs ORDER BY startTimeMs ASC")
    suspend fun getAll(): List<ActivityLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: ActivityLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(logs: List<ActivityLogEntity>)

    @Delete
    suspend fun delete(log: ActivityLogEntity)
}

@Dao
interface PlanItemDao {
    @Query("SELECT * FROM plan_items WHERE date = :date ORDER BY startTimeMs ASC")
    fun observeByDate(date: String): Flow<List<PlanItemEntity>>

    @Query("SELECT * FROM plan_items WHERE date = :date ORDER BY startTimeMs ASC")
    suspend fun getByDate(date: String): List<PlanItemEntity>

    @Query("SELECT * FROM plan_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PlanItemEntity?

    @Query("SELECT * FROM plan_items WHERE status IN ('PENDING', 'SNOOZED') AND reminderEnabled = 1 AND startTimeMs >= :fromMs ORDER BY startTimeMs ASC")
    suspend fun getUpcomingReminders(fromMs: Long): List<PlanItemEntity>

    @Query("SELECT * FROM plan_items ORDER BY startTimeMs ASC")
    suspend fun getAll(): List<PlanItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PlanItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<PlanItemEntity>): List<Long>

    @Update
    suspend fun update(item: PlanItemEntity)

    @Delete
    suspend fun delete(item: PlanItemEntity)

    @Query("DELETE FROM plan_items WHERE date = :date AND status IN ('PENDING', 'SNOOZED')")
    suspend fun deletePendingForDate(date: String)

    @Query("DELETE FROM plan_items WHERE date = :date")
    suspend fun deleteAllForDate(date: String)
}

@Dao
interface AppUsageDao {
    @Query("SELECT * FROM app_usage_snapshots WHERE date = :date ORDER BY totalForegroundMs DESC")
    fun observeByDate(date: String): Flow<List<AppUsageSnapshotEntity>>

    @Query("SELECT * FROM app_usage_snapshots WHERE date = :date ORDER BY totalForegroundMs DESC")
    suspend fun getByDate(date: String): List<AppUsageSnapshotEntity>

    @Query("SELECT * FROM app_usage_snapshots WHERE date BETWEEN :startDate AND :endDate")
    suspend fun getRange(startDate: String, endDate: String): List<AppUsageSnapshotEntity>

    @Query("SELECT * FROM app_usage_snapshots")
    suspend fun getAll(): List<AppUsageSnapshotEntity>

    @Query("DELETE FROM app_usage_snapshots WHERE date = :date")
    suspend fun clearDate(date: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<AppUsageSnapshotEntity>)

    @Query("SELECT * FROM app_category_rules ORDER BY appLabel COLLATE NOCASE ASC")
    fun observeRules(): Flow<List<AppCategoryRuleEntity>>

    @Query("SELECT * FROM app_category_rules")
    suspend fun getAllRules(): List<AppCategoryRuleEntity>

    @Query("SELECT * FROM app_category_rules WHERE packageName = :packageName LIMIT 1")
    suspend fun getRule(packageName: String): AppCategoryRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(rule: AppCategoryRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRules(rules: List<AppCategoryRuleEntity>)
}

@Dao
interface HealthSnapshotDao {
    @Query("SELECT * FROM health_snapshots WHERE date = :date LIMIT 1")
    fun observeByDate(date: String): Flow<HealthSnapshotEntity?>

    @Query("SELECT * FROM health_snapshots WHERE date = :date LIMIT 1")
    suspend fun getByDate(date: String): HealthSnapshotEntity?

    @Query("SELECT * FROM health_snapshots WHERE date BETWEEN :startDate AND :endDate ORDER BY date ASC")
    suspend fun getRange(startDate: String, endDate: String): List<HealthSnapshotEntity>

    @Query("SELECT * FROM health_snapshots ORDER BY date ASC")
    suspend fun getAll(): List<HealthSnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: HealthSnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(snapshots: List<HealthSnapshotEntity>)
}

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages ORDER BY createdAtMs ASC")
    fun observeAll(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE channel = :channel ORDER BY createdAtMs ASC")
    fun observeByChannel(channel: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE channel = :channel ORDER BY createdAtMs DESC LIMIT :limit")
    suspend fun getRecentByChannel(channel: String, limit: Int): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ChatMessageEntity?

    @Query("SELECT * FROM chat_messages ORDER BY createdAtMs ASC")
    suspend fun getAll(): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ChatMessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<ChatMessageEntity>)

    @Update
    suspend fun update(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE channel = :channel")
    suspend fun clearChannel(channel: String)

    @Query("DELETE FROM chat_messages")
    suspend fun clearAll()
}

@Dao
interface ReportRecordDao {
    @Query("SELECT * FROM report_records WHERE periodType = :periodType ORDER BY periodKey DESC")
    fun observeByType(periodType: String): Flow<List<ReportRecordEntity>>

    @Query("SELECT * FROM report_records ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<ReportRecordEntity>>

    @Query("SELECT * FROM report_records WHERE periodType = :periodType AND periodKey = :periodKey LIMIT 1")
    suspend fun getByPeriod(periodType: String, periodKey: String): ReportRecordEntity?

    @Query("SELECT * FROM report_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ReportRecordEntity?

    @Query("SELECT * FROM report_records WHERE periodType = :periodType AND startDate >= :fromDate AND endDate <= :toDate ORDER BY periodKey ASC")
    suspend fun getRollupChildren(periodType: String, fromDate: String, toDate: String): List<ReportRecordEntity>

    @Query("SELECT * FROM report_records WHERE periodType = :periodType AND periodKey < :currentKey ORDER BY periodKey DESC LIMIT 1")
    suspend fun getPreviousReport(periodType: String, currentKey: String): ReportRecordEntity?

    @Query("SELECT * FROM report_records WHERE aiNarrativePending = 1 ORDER BY updatedAtMs DESC")
    suspend fun getPendingNarrativeReports(): List<ReportRecordEntity>

    @Query("SELECT * FROM report_records ORDER BY periodKey ASC")
    suspend fun getAll(): List<ReportRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: ReportRecordEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<ReportRecordEntity>)
}

@Dao
interface SyncQueueDao {
    @Query("SELECT * FROM sync_queue WHERE status IN ('PENDING', 'FAILED') ORDER BY updatedAtMs ASC")
    suspend fun getPendingItems(): List<SyncQueueItemEntity>

    @Query("SELECT * FROM sync_queue ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<SyncQueueItemEntity>>

    @Query("SELECT * FROM sync_queue WHERE entityType = :entityType AND entityKey = :entityKey LIMIT 1")
    suspend fun getByEntity(entityType: String, entityKey: String): SyncQueueItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SyncQueueItemEntity): Long

    @Query("DELETE FROM sync_queue WHERE status = 'SYNCED'")
    suspend fun pruneSynced()

    @Query("SELECT * FROM drive_folder_cache WHERE folderPath = :path LIMIT 1")
    suspend fun getCachedFolder(path: String): DriveFolderCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun cacheFolder(entry: DriveFolderCacheEntity)

    @Query("DELETE FROM drive_folder_cache")
    suspend fun clearFolderCache()
}
