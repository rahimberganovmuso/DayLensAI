package com.daylens.ai.data.drive

import android.content.Context
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.ReportRecordEntity
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.data.local.SyncQueueItemEntity
import com.daylens.ai.domain.model.ReportPeriodType
import com.daylens.ai.domain.model.SyncStatus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Offline-safe sync queue coordinator for Google Drive API v3 uploads.
 * Strictly enforces `isPrivateDay` privacy rules so private raw daily reports never leave the device.
 */
class DriveSyncManager(
    private val context: Context,
    private val db: DayLensDatabase,
    private val settingsRepository: SettingsRepository,
    private val authManager: GoogleDriveAuthManager,
    private val driveClient: GoogleDriveRestClient
) {

    /**
     * Hook invoked when new queue items are enqueued so WorkManager can schedule immediate upload.
     */
    var onQueueEnqueued: (() -> Unit)? = null

    private val queueMutex = Mutex()

    /**
     * Enqueues a report's PDF, Markdown, and JSON artifacts for Drive sync.
     * If the report is marked `SKIPPED_PRIVATE` or belongs to a day flagged `isPrivateDay = true`,
     * it is persisted as `SKIPPED_PRIVATE` and never queued for upload.
     */
    suspend fun enqueueReportForSync(record: ReportRecordEntity) {
        val reportDao = db.reportRecordDao()
        val syncQueueDao = db.syncQueueDao()

        val persisted = if (record.id > 0L) {
            record
        } else {
            reportDao.getByPeriod(record.periodType, record.periodKey) ?: record
        }

        val periodType = ReportPeriodType.fromString(persisted.periodType)
        val isPrivateDay = periodType == ReportPeriodType.DAILY &&
            db.dailySummaryDao().getByDate(persisted.startDate)?.isPrivateDay == true

        val now = System.currentTimeMillis()
        if (persisted.syncStatus == SyncStatus.SKIPPED_PRIVATE.name || isPrivateDay) {
            reportDao.upsert(
                persisted.copy(
                    syncStatus = SyncStatus.SKIPPED_PRIVATE.name,
                    lastSyncError = null,
                    updatedAtMs = now
                )
            )
            return
        }

        val folderPath = DrivePathBuilder.reportDriveFolderPath(periodType, persisted.periodKey)
        val specs = listOf(
            ArtifactSpec(
                entityType = ENTITY_REPORT_PDF,
                entityKey = "${persisted.periodType}:${persisted.periodKey}:PDF",
                extension = "pdf",
                mimeType = "application/pdf",
                localFilePath = persisted.pdfPath,
                existingDriveFileId = persisted.drivePdfId
            ),
            ArtifactSpec(
                entityType = ENTITY_REPORT_MD,
                entityKey = "${persisted.periodType}:${persisted.periodKey}:MD",
                extension = "md",
                mimeType = "text/markdown",
                localFilePath = persisted.markdownPath,
                existingDriveFileId = persisted.driveMdId
            ),
            ArtifactSpec(
                entityType = ENTITY_REPORT_JSON,
                entityKey = "${persisted.periodType}:${persisted.periodKey}:JSON",
                extension = "json",
                mimeType = "application/json",
                localFilePath = persisted.jsonPath,
                existingDriveFileId = persisted.driveJsonId
            )
        )

        var enqueuedCount = 0
        for (spec in specs) {
            if (spec.localFilePath.isBlank()) continue
            val existing = syncQueueDao.getByEntity(spec.entityType, spec.entityKey)
            syncQueueDao.upsert(
                SyncQueueItemEntity(
                    id = existing?.id ?: 0L,
                    entityType = spec.entityType,
                    entityKey = spec.entityKey,
                    reportId = persisted.id.takeIf { it > 0L },
                    localFilePath = spec.localFilePath,
                    mimeType = spec.mimeType,
                    driveFolderPath = folderPath,
                    remoteFileName = DrivePathBuilder.reportRemoteFileName(persisted.periodKey, spec.extension),
                    existingDriveFileId = spec.existingDriveFileId ?: existing?.existingDriveFileId,
                    status = SyncStatus.PENDING.name,
                    retryCount = 0,
                    lastError = null,
                    createdAtMs = existing?.createdAtMs ?: now,
                    updatedAtMs = now
                )
            )
            enqueuedCount++
        }

        if (enqueuedCount > 0) {
            reportDao.upsert(
                persisted.copy(
                    syncStatus = SyncStatus.PENDING.name,
                    lastSyncError = null,
                    updatedAtMs = now
                )
            )
            onQueueEnqueued?.invoke()
        }
    }

    /**
     * Enqueues a local JSON backup archive to be uploaded to `DayLensAI/Backups/`.
     */
    suspend fun enqueueBackupFileForSync(localBackupFile: File) {
        if (!localBackupFile.exists() || !localBackupFile.isFile) return

        val syncQueueDao = db.syncQueueDao()
        val now = System.currentTimeMillis()
        val entityKey = "BACKUP:${localBackupFile.name}"
        val existing = syncQueueDao.getByEntity(ENTITY_BACKUP_JSON, entityKey)

        syncQueueDao.upsert(
            SyncQueueItemEntity(
                id = existing?.id ?: 0L,
                entityType = ENTITY_BACKUP_JSON,
                entityKey = entityKey,
                reportId = null,
                localFilePath = localBackupFile.absolutePath,
                mimeType = "application/json",
                driveFolderPath = DrivePathBuilder.BACKUPS_FOLDER_PATH,
                remoteFileName = localBackupFile.name,
                existingDriveFileId = existing?.existingDriveFileId,
                status = SyncStatus.PENDING.name,
                retryCount = 0,
                lastError = null,
                createdAtMs = existing?.createdAtMs ?: now,
                updatedAtMs = now
            )
        )
        onQueueEnqueued?.invoke()
    }

    /**
     * Processes all pending and previously failed queue items against Google Drive API v3.
     * Updates linked [ReportRecordEntity] Drive IDs and sync status, prunes synced items,
     * and returns the number of files uploaded/updated in this run.
     */
    suspend fun processPendingQueue(): Int = queueMutex.withLock {
        val syncQueueDao = db.syncQueueDao()
        val reportDao = db.reportRecordDao()
        val pendingItems = syncQueueDao.getPendingItems()
        if (pendingItems.isEmpty()) {
            syncQueueDao.pruneSynced()
            return@withLock 0
        }

        val settings = settingsRepository.current()
        if (settings.driveConnectedEmail.isBlank()) {
            return@withLock 0
        }

        val tokenResult = authManager.getFreshAccessToken()
        val accessToken = tokenResult.getOrElse { err ->
            val now = System.currentTimeMillis()
            val message = err.message ?: "Google Drive authorization unavailable."
            pendingItems.forEach { item ->
                syncQueueDao.upsert(item.copy(lastError = message, updatedAtMs = now))
            }
            return@withLock 0
        }

        var syncedCount = 0
        val touchedReportIds = mutableSetOf<Long>()
        val batchFolderIds = mutableMapOf<String, String>()

        for (item in pendingItems) {
            val now = System.currentTimeMillis()
            val linkedReport = item.reportId?.let { reportDao.getById(it) }

            // Secondary privacy guard in case a day was flagged private after enqueueing
            if (linkedReport != null && isReportPrivate(linkedReport)) {
                reportDao.upsert(
                    linkedReport.copy(
                        syncStatus = SyncStatus.SKIPPED_PRIVATE.name,
                        lastSyncError = null,
                        updatedAtMs = now
                    )
                )
                syncQueueDao.upsert(
                    item.copy(
                        status = SyncStatus.SYNCED.name,
                        lastError = null,
                        updatedAtMs = now
                    )
                )
                continue
            }

            val localFile = File(item.localFilePath)
            if (!localFile.exists() || !localFile.isFile) {
                syncQueueDao.upsert(
                    item.copy(
                        status = SyncStatus.FAILED.name,
                        retryCount = item.retryCount + 1,
                        lastError = "Local file missing: ${localFile.name}",
                        updatedAtMs = now
                    )
                )
                item.reportId?.let { touchedReportIds.add(it) }
                continue
            }

            val folderId = batchFolderIds[item.driveFolderPath] ?: run {
                val folderRes = driveClient.ensureFolderHierarchy(accessToken, item.driveFolderPath)
                folderRes.getOrElse { err ->
                    syncQueueDao.upsert(
                        item.copy(
                            status = SyncStatus.FAILED.name,
                            retryCount = item.retryCount + 1,
                            lastError = err.message ?: "Failed to resolve Drive folder.",
                            updatedAtMs = now
                        )
                    )
                    item.reportId?.let { touchedReportIds.add(it) }
                    null
                }?.also { resolved ->
                    batchFolderIds[item.driveFolderPath] = resolved
                }
            } ?: continue

            val uploadResult = driveClient.upsertFile(
                accessToken = accessToken,
                localFile = localFile,
                mimeType = item.mimeType,
                folderId = folderId,
                remoteFileName = item.remoteFileName,
                existingFileId = item.existingDriveFileId
            )

            uploadResult.onSuccess { driveFileId ->
                syncedCount++
                syncQueueDao.upsert(
                    item.copy(
                        existingDriveFileId = driveFileId,
                        status = SyncStatus.SYNCED.name,
                        lastError = null,
                        updatedAtMs = now
                    )
                )
                if (linkedReport != null) {
                    val updatedReport = when (item.entityType) {
                        ENTITY_REPORT_PDF -> linkedReport.copy(drivePdfId = driveFileId, updatedAtMs = now)
                        ENTITY_REPORT_MD -> linkedReport.copy(driveMdId = driveFileId, updatedAtMs = now)
                        ENTITY_REPORT_JSON -> linkedReport.copy(driveJsonId = driveFileId, updatedAtMs = now)
                        else -> linkedReport
                    }
                    reportDao.upsert(updatedReport)
                    touchedReportIds.add(linkedReport.id)
                }
            }.onFailure { err ->
                syncQueueDao.upsert(
                    item.copy(
                        status = SyncStatus.FAILED.name,
                        retryCount = item.retryCount + 1,
                        lastError = err.message ?: "Google Drive upload failed.",
                        updatedAtMs = now
                    )
                )
                item.reportId?.let { touchedReportIds.add(it) }
            }
        }

        // Recompute overall sync status on every report touched during this pass
        val remainingItemsByReport = syncQueueDao.getPendingItems()
            .filter { it.reportId != null }
            .groupBy { it.reportId!! }

        for (reportId in touchedReportIds) {
            val report = reportDao.getById(reportId) ?: continue
            if (isReportPrivate(report)) {
                reportDao.upsert(
                    report.copy(
                        syncStatus = SyncStatus.SKIPPED_PRIVATE.name,
                        lastSyncError = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                continue
            }

            val remaining = remainingItemsByReport[reportId].orEmpty()
            val failedItem = remaining.firstOrNull { it.status == SyncStatus.FAILED.name }
            val hasPending = remaining.any { it.status == SyncStatus.PENDING.name }

            val pdfReady = report.pdfPath.isBlank() || !report.drivePdfId.isNullOrBlank()
            val mdReady = report.markdownPath.isBlank() || !report.driveMdId.isNullOrBlank()
            val jsonReady = report.jsonPath.isBlank() || !report.driveJsonId.isNullOrBlank()

            val (newStatus, newError) = when {
                failedItem != null -> SyncStatus.FAILED.name to failedItem.lastError
                hasPending -> SyncStatus.PENDING.name to null
                pdfReady && mdReady && jsonReady -> SyncStatus.SYNCED.name to null
                else -> SyncStatus.PENDING.name to null
            }

            reportDao.upsert(
                report.copy(
                    syncStatus = newStatus,
                    lastSyncError = newError,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }

        syncQueueDao.pruneSynced()
        return@withLock syncedCount
    }

    private suspend fun isReportPrivate(record: ReportRecordEntity): Boolean {
        if (record.syncStatus == SyncStatus.SKIPPED_PRIVATE.name) return true
        if (ReportPeriodType.fromString(record.periodType) == ReportPeriodType.DAILY) {
            return db.dailySummaryDao().getByDate(record.startDate)?.isPrivateDay == true
        }
        return false
    }

    private data class ArtifactSpec(
        val entityType: String,
        val entityKey: String,
        val extension: String,
        val mimeType: String,
        val localFilePath: String,
        val existingDriveFileId: String?
    )

    companion object {
        const val ENTITY_REPORT_PDF = "REPORT_PDF"
        const val ENTITY_REPORT_MD = "REPORT_MD"
        const val ENTITY_REPORT_JSON = "REPORT_JSON"
        const val ENTITY_BACKUP_JSON = "BACKUP_JSON"
    }
}
