package com.daylens.ai.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.daylens.ai.BuildConfig
import com.daylens.ai.data.drive.DrivePathBuilder
import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.data.local.AppCategoryRuleEntity
import com.daylens.ai.data.local.AppUsageSnapshotEntity
import com.daylens.ai.data.local.ChatMessageEntity
import com.daylens.ai.data.local.DailySummaryEntity
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.HealthSnapshotEntity
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.data.local.ReportRecordEntity
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AiProviderType
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.AppSettings
import com.daylens.ai.domain.model.RubricWeights
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Schema for importing external lifelog entries (e.g., ActivityWatch, Toggl, CSV converters)
 * alongside or inside a DayLens backup JSON archive.
 */
@Serializable
data class ExternalLifelogImportItem(
    val sourceSystem: String,
    val timestampIso: String,
    val title: String,
    val durationMinutes: Int,
    val category: String = "Coding/Projects",
    val notes: String = ""
)

/**
 * Non-secret preferences snapshot persisted inside [DayLensBackupArchive].
 * Explicitly excludes API keys, OAuth tokens, Drive credentials, and PIN hashes.
 */
@Serializable
data class BackupSettingsSnapshot(
    val languageCode: String = AppLanguage.UZ.code,
    val aiProviderType: String = AiProviderType.GEMINI.name,
    val geminiModel: String = "gemini-2.5-flash",
    val openAiBaseUrl: String = "https://api.openai.com/v1",
    val openAiModel: String = "gpt-4o-mini",
    val rubricWeights: RubricWeights = RubricWeights(),
    val dailyStepGoal: Int = 8000,
    val dailyDeepWorkGoalMinutes: Int = 240,
    val dailySleepGoalMinutes: Int = 450,
    val distractingLimitMinutes: Int = 90,
    val totalScreenLimitMinutes: Int = 300,
    val lateNightStartHour: Int = 23,
    val lateNightEndHour: Int = 6,
    val dailyReportHour: Int = 22,
    val dailyReportMinute: Int = 30,
    val customCategories: List<String> = ActivityCategories.DEFAULTS
)

/**
 * Schema-versioned full portable JSON archive for DayLens AI.
 * Security guarantee: NEVER includes API keys, OAuth tokens, or PIN hashes.
 */
@Serializable
data class DayLensBackupArchive(
    val schemaVersion: Int = 1,
    val exportedAtEpochMs: Long,
    val appVersion: String = "1.0.0",
    val settings: BackupSettingsSnapshot = BackupSettingsSnapshot(),
    val dailySummaries: List<DailySummaryEntity> = emptyList(),
    val activityLogs: List<ActivityLogEntity> = emptyList(),
    val planItems: List<PlanItemEntity> = emptyList(),
    val appUsageSnapshots: List<AppUsageSnapshotEntity> = emptyList(),
    val appCategoryRules: List<AppCategoryRuleEntity> = emptyList(),
    val healthSnapshots: List<HealthSnapshotEntity> = emptyList(),
    val chatMessages: List<ChatMessageEntity> = emptyList(),
    val reportRecords: List<ReportRecordEntity> = emptyList(),
    val externalLifelogImports: List<ExternalLifelogImportItem> = emptyList()
)

/**
 * Exports and restores schema-versioned DayLens AI JSON backups and external lifelog imports.
 */
class BackupRestoreManager(
    private val context: Context,
    private val db: DayLensDatabase,
    private val settingsRepository: SettingsRepository
) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Serializes all Room data tables and non-secret app settings into a pretty-printed JSON archive.
     */
    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val archive = buildArchive()
        json.encodeToString(archive)
    }

    /**
     * Writes the full backup JSON archive into `filesDir/backups/daylens_backup_v1_YYYY-MM-DD.json`.
     */
    suspend fun writeBackupToFile(date: LocalDate = LocalDate.now()): File = withContext(Dispatchers.IO) {
        val backupsDir = File(context.filesDir, "backups").apply { mkdirs() }
        val targetFile = File(backupsDir, DrivePathBuilder.backupRemoteFileName(date))
        val payload = exportBackupJson()

        val tempFile = File(backupsDir, "${targetFile.name}.tmp")
        tempFile.writeText(payload, Charsets.UTF_8)
        if (!tempFile.renameTo(targetFile)) {
            targetFile.writeText(payload, Charsets.UTF_8)
            tempFile.delete()
        }
        targetFile
    }

    /**
     * Writes a backup JSON archive to a user-selected document [uri] (SAF CreateDocument).
     */
    suspend fun exportToUri(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val archive = buildArchive()
            val payload = json.encodeToString(archive)
            val stream = context.contentResolver.openOutputStream(uri)
                ?: throw IOException("Unable to open output stream for selected destination.")
            stream.use { output ->
                output.write(payload.toByteArray(Charsets.UTF_8))
                output.flush()
            }
            archive.totalRecordCount()
        }
    }

    /**
     * Reads and restores a DayLens JSON archive from a user-selected document [uri] (SAF OpenDocument).
     */
    suspend fun importFromUri(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Unable to open selected backup file.")
            val rawJson = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            importFromJson(rawJson).getOrThrow()
        }
    }

    /**
     * Restores all Room tables, non-secret preferences, and converts any [ExternalLifelogImportItem]
     * entries into [ActivityLogEntity] rows with `source = "EXTERNAL_IMPORT"`.
     */
    suspend fun importFromJson(rawJson: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (rawJson.isBlank()) {
                throw IllegalArgumentException("Backup JSON file is empty.")
            }
            val archive = json.decodeFromString<DayLensBackupArchive>(rawJson)
            if (archive.schemaVersion !in 1..CURRENT_SCHEMA_VERSION) {
                throw IllegalArgumentException(
                    "Unsupported backup schema version: ${archive.schemaVersion} (supported: 1..$CURRENT_SCHEMA_VERSION)."
                )
            }

            val zone = ZoneId.systemDefault()
            val externalLogs = archive.externalLifelogImports.map { item ->
                convertExternalItem(item, zone)
            }

            db.withTransaction {
                if (archive.dailySummaries.isNotEmpty()) {
                    db.dailySummaryDao().upsertAll(archive.dailySummaries)
                }
                if (archive.activityLogs.isNotEmpty()) {
                    db.activityLogDao().insertAll(archive.activityLogs)
                }
                if (externalLogs.isNotEmpty()) {
                    db.activityLogDao().insertAll(externalLogs)
                }
                if (archive.planItems.isNotEmpty()) {
                    db.planItemDao().insertAll(archive.planItems)
                }
                if (archive.appUsageSnapshots.isNotEmpty()) {
                    db.appUsageDao().upsertAll(archive.appUsageSnapshots)
                }
                if (archive.appCategoryRules.isNotEmpty()) {
                    db.appUsageDao().upsertRules(archive.appCategoryRules)
                }
                if (archive.healthSnapshots.isNotEmpty()) {
                    db.healthSnapshotDao().upsertAll(archive.healthSnapshots)
                }
                if (archive.chatMessages.isNotEmpty()) {
                    db.chatMessageDao().insertAll(archive.chatMessages)
                }
                if (archive.reportRecords.isNotEmpty()) {
                    db.reportRecordDao().upsertAll(archive.reportRecords)
                }
            }

            val currentSettings = settingsRepository.current()
            val restoredSnapshot = archive.settings
            settingsRepository.restoreFromBackup(
                currentSettings.copy(
                    language = AppLanguage.fromCode(restoredSnapshot.languageCode),
                    aiProviderType = AiProviderType.fromString(restoredSnapshot.aiProviderType),
                    geminiModel = restoredSnapshot.geminiModel,
                    openAiBaseUrl = restoredSnapshot.openAiBaseUrl,
                    openAiModel = restoredSnapshot.openAiModel,
                    rubricWeights = restoredSnapshot.rubricWeights.normalized(),
                    dailyStepGoal = restoredSnapshot.dailyStepGoal,
                    dailyDeepWorkGoalMinutes = restoredSnapshot.dailyDeepWorkGoalMinutes,
                    dailySleepGoalMinutes = restoredSnapshot.dailySleepGoalMinutes,
                    distractingLimitMinutes = restoredSnapshot.distractingLimitMinutes,
                    totalScreenLimitMinutes = restoredSnapshot.totalScreenLimitMinutes,
                    lateNightStartHour = restoredSnapshot.lateNightStartHour,
                    lateNightEndHour = restoredSnapshot.lateNightEndHour,
                    dailyReportHour = restoredSnapshot.dailyReportHour,
                    dailyReportMinute = restoredSnapshot.dailyReportMinute,
                    customCategories = restoredSnapshot.customCategories.ifEmpty { ActivityCategories.DEFAULTS }
                )
            )

            archive.totalRecordCount()
        }
    }

    private suspend fun buildArchive(): DayLensBackupArchive {
        val currentSettings = settingsRepository.current()
        return DayLensBackupArchive(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            exportedAtEpochMs = System.currentTimeMillis(),
            appVersion = BuildConfig.VERSION_NAME,
            settings = currentSettings.toBackupSnapshot(),
            dailySummaries = db.dailySummaryDao().getAll(),
            activityLogs = db.activityLogDao().getAll(),
            planItems = db.planItemDao().getAll(),
            appUsageSnapshots = db.appUsageDao().getAll(),
            appCategoryRules = db.appUsageDao().getAllRules(),
            healthSnapshots = db.healthSnapshotDao().getAll(),
            chatMessages = db.chatMessageDao().getAll(),
            reportRecords = db.reportRecordDao().getAll(),
            externalLifelogImports = emptyList()
        )
    }

    private fun AppSettings.toBackupSnapshot(): BackupSettingsSnapshot = BackupSettingsSnapshot(
        languageCode = language.code,
        aiProviderType = aiProviderType.name,
        geminiModel = geminiModel,
        openAiBaseUrl = openAiBaseUrl,
        openAiModel = openAiModel,
        rubricWeights = rubricWeights,
        dailyStepGoal = dailyStepGoal,
        dailyDeepWorkGoalMinutes = dailyDeepWorkGoalMinutes,
        dailySleepGoalMinutes = dailySleepGoalMinutes,
        distractingLimitMinutes = distractingLimitMinutes,
        totalScreenLimitMinutes = totalScreenLimitMinutes,
        lateNightStartHour = lateNightStartHour,
        lateNightEndHour = lateNightEndHour,
        dailyReportHour = dailyReportHour,
        dailyReportMinute = dailyReportMinute,
        customCategories = customCategories
    )

    private fun convertExternalItem(item: ExternalLifelogImportItem, zone: ZoneId): ActivityLogEntity {
        val startInstant = parseIsoTimestamp(item.timestampIso, zone)
        val duration = item.durationMinutes.coerceAtLeast(1)
        val startMs = startInstant.toEpochMilli()
        val endMs = startMs + duration * 60_000L
        val dateStr = startInstant.atZone(zone).toLocalDate().toString()
        val formattedNotes = buildString {
            if (item.sourceSystem.isNotBlank()) {
                append("[${item.sourceSystem.trim()}]")
                if (item.notes.isNotBlank()) append(" ")
            }
            if (item.notes.isNotBlank()) {
                append(item.notes.trim())
            }
        }
        return ActivityLogEntity(
            id = 0L,
            date = dateStr,
            title = item.title.trim().ifBlank { "Imported Activity" },
            startTimeMs = startMs,
            endTimeMs = endMs,
            durationMinutes = duration,
            category = item.category.trim().ifBlank { ActivityCategories.CODING },
            energy = 3,
            mood = 3,
            notes = formattedNotes,
            source = SOURCE_EXTERNAL_IMPORT,
            createdAtMs = System.currentTimeMillis()
        )
    }

    private fun parseIsoTimestamp(raw: String, zone: ZoneId): Instant {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Instant.now()
        return runCatching { Instant.parse(trimmed) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(trimmed).atZone(zone).toInstant() }.getOrNull()
            ?: runCatching { LocalDate.parse(trimmed).atStartOfDay(zone).toInstant() }.getOrNull()
            ?: Instant.now()
    }

    private fun DayLensBackupArchive.totalRecordCount(): Int =
        dailySummaries.size +
            activityLogs.size +
            planItems.size +
            appUsageSnapshots.size +
            appCategoryRules.size +
            healthSnapshots.size +
            chatMessages.size +
            reportRecords.size +
            externalLifelogImports.size

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val SOURCE_EXTERNAL_IMPORT = "EXTERNAL_IMPORT"
    }
}
