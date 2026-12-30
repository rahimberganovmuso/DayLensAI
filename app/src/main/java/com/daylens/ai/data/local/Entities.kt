package com.daylens.ai.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "daily_summaries")
data class DailySummaryEntity(
    @PrimaryKey val date: String, // ISO YYYY-MM-DD
    val totalScore: Int = 0,
    val planScore: Float = 0f,
    val deepWorkScore: Float = 0f,
    val digitalDisciplineScore: Float = 0f,
    val healthScore: Float = 0f,
    val consistencyScore: Float = 0f,
    val plannedMinutes: Int = 0,
    val completedPlanCount: Int = 0,
    val totalPlanCount: Int = 0,
    val skippedPlanCount: Int = 0,
    val productiveLogMinutes: Int = 0,
    val totalLoggedMinutes: Int = 0,
    val totalScreenTimeMs: Long = 0L,
    val productiveScreenMs: Long = 0L,
    val neutralScreenMs: Long = 0L,
    val distractingScreenMs: Long = 0L,
    val lateNightScreenMs: Long = 0L,
    val unlockCount: Int = 0,
    val peakDistractingHour: Int = -1,
    val steps: Int = 0,
    val sleepMinutes: Int = 0,
    val workoutMinutes: Int = 0,
    val activeCalories: Int = 0,
    val checkInCount: Int = 0,
    val avgEnergy: Float = 0f,
    val avgMood: Float = 0f,
    val isPrivateDay: Boolean = false,
    // AI evening check-in judgment (-1f = not judged yet)
    val aiProductivityScore: Float = -1f,
    val aiHealthScore: Float = -1f,
    val aiExerciseMinutes: Int = 0,
    val eveningCheckInDone: Boolean = false,
    val summaryJson: String = "{}",
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "activity_logs",
    indices = [Index(value = ["date"]), Index(value = ["startTimeMs"])]
)
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val date: String,
    val title: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationMinutes: Int,
    val category: String,
    val energy: Int = 3, // 1..5
    val mood: Int = 3,   // 1..5
    val notes: String = "",
    val source: String = "MANUAL", // MANUAL, VOICE, AI
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "plan_items",
    indices = [Index(value = ["date"]), Index(value = ["startTimeMs"])]
)
data class PlanItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val date: String,
    val title: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationMinutes: Int,
    val priority: String = "MEDIUM",
    val category: String = "Study/University",
    val status: String = "PENDING", // PENDING, DONE, SNOOZED, SKIPPED
    val skipReason: String = "",
    val snoozedUntilMs: Long? = null,
    val completedAtMs: Long? = null,
    val reminderEnabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "app_usage_snapshots",
    primaryKeys = ["date", "packageName"],
    indices = [Index(value = ["date"])]
)
data class AppUsageSnapshotEntity(
    val date: String,
    val packageName: String,
    val appLabel: String,
    val category: String, // PRODUCTIVE, NEUTRAL, DISTRACTING
    val totalForegroundMs: Long,
    val lateNightMs: Long = 0L,
    val sessionCount: Int = 0,
    val peakHour: Int = -1,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "app_category_rules")
data class AppCategoryRuleEntity(
    @PrimaryKey val packageName: String,
    val appLabel: String,
    val category: String, // PRODUCTIVE, NEUTRAL, DISTRACTING
    val dailyLimitMinutes: Int = 0, // 0 = no individual app limit
    val isUserOverride: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "health_snapshots")
data class HealthSnapshotEntity(
    @PrimaryKey val date: String,
    val steps: Int = 0,
    val activeCalories: Int = 0,
    val activeMinutes: Int = 0,
    val sleepMinutes: Int = 0,
    val workoutCount: Int = 0,
    val workoutMinutes: Int = 0,
    val avgHeartRate: Int = 0,
    val minHeartRate: Int = 0,
    val maxHeartRate: Int = 0,
    val sourceSummary: String = "",
    val syncedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["date"]), Index(value = ["channel"]), Index(value = ["createdAtMs"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val date: String,
    val channel: String = "PLAN_TOMORROW", // PLAN_TOMORROW, PLAN_TODAY, REPLAN_TODAY, FREE_CHAT, SUNDAY_REFLECTION
    val targetPlanDate: String = "",
    val role: String, // USER, ASSISTANT, SYSTEM
    val content: String,
    val critiqueCardJson: String? = null,
    val planApplied: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "report_records",
    indices = [Index(value = ["periodType", "periodKey"], unique = true)]
)
data class ReportRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val periodType: String, // DAILY, WEEKLY, MONTHLY, YEARLY
    val periodKey: String,  // YYYY-MM-DD, YYYY-Www, YYYY-MM, YYYY
    val startDate: String,
    val endDate: String,
    val totalScore: Int,
    val scoreDelta: Int = 0,
    val aiNarrative: String = "",
    val aiNarrativePending: Boolean = false,
    val structuredReportJson: String = "{}",
    val markdownPath: String = "",
    val jsonPath: String = "",
    val pdfPath: String = "",
    val drivePdfId: String? = null,
    val driveMdId: String? = null,
    val driveJsonId: String? = null,
    val syncStatus: String = "PENDING", // SYNCED, PENDING, FAILED, SKIPPED_PRIVATE
    val lastSyncError: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "sync_queue",
    indices = [Index(value = ["status"]), Index(value = ["entityType", "entityKey"], unique = true)]
)
data class SyncQueueItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val entityType: String, // REPORT_PDF, REPORT_MD, REPORT_JSON, BACKUP_JSON
    val entityKey: String,  // Unique key e.g. DAILY:2026-12-30:PDF
    val reportId: Long? = null,
    val localFilePath: String,
    val mimeType: String,
    val driveFolderPath: String,
    val remoteFileName: String,
    val existingDriveFileId: String? = null,
    val status: String = "PENDING",
    val retryCount: Int = 0,
    val lastError: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "drive_folder_cache")
data class DriveFolderCacheEntity(
    @PrimaryKey val folderPath: String,
    val driveFolderId: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)
