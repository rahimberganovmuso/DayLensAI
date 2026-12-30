package com.daylens.ai.workers

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.daylens.ai.DayLensApp
import com.daylens.ai.notifications.NotificationHelper
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/**
 * Periodic offline-first collector sync (UsageStatsManager + Health Connect),
 * deterministic 100-pt score recomputation, and proactive coaching nudges.
 */
class UsageAndHealthSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? DayLensApp ?: return Result.failure()
        val container = app.container
        return runCatching {
            val today = LocalDate.now()
            container.dayTrackingRepository.syncAndRecomputeDay(today, refreshCollectors = true)
            container.proactiveNudgeEvaluator.evaluateTodayNudges(today)
            container.reminderScheduler.syncAllUpcomingReminders()
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}

/**
 * Nightly end-of-day automated report generator + hierarchical roll-up triggers:
 * - Every night: Daily Report (.md, .json, .pdf)
 * - Sunday night: Weekly Report roll-up
 * - Last day of month: Monthly Report roll-up
 * - December 31: Yearly Report roll-up
 * Also retries pending AI narratives and schedules Drive upload worker.
 */
class AutomatedReportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? DayLensApp ?: return Result.failure()
        val container = app.container

        return try {
            val today = LocalDate.now()
            container.dayTrackingRepository.syncAndRecomputeDay(today, refreshCollectors = true)

            val daily = container.reportEngine.generateDailyReport(today)
            var latestTitle = "Daily Report Ready (${daily.totalScore}/100)"

            if (today.dayOfWeek == DayOfWeek.SUNDAY) {
                val weekly = container.reportEngine.generateWeeklyReport(today)
                latestTitle = "Daily & Weekly Reports Ready (${weekly.totalScore}/100)"
            }

            val ym = YearMonth.from(today)
            if (today == ym.atEndOfMonth()) {
                val monthly = container.reportEngine.generateMonthlyReport(ym)
                latestTitle = "Monthly Roll-Up Report Ready (${monthly.totalScore}/100)"
            }

            if (today.monthValue == 12 && today.dayOfMonth == 31) {
                val yearly = container.reportEngine.generateYearlyReport(today.year)
                latestTitle = "Annual ${today.year} Report Ready (${yearly.totalScore}/100)"
            }

            container.reportEngine.regeneratePendingNarratives()

            NotificationHelper.showReportGeneratedNotification(
                context = applicationContext,
                title = latestTitle,
                subtitle = "Saved PDF, Markdown & JSON offline in DayLens AI."
            )

            // Re-enqueue next night's scheduled run & trigger Drive sync if connected
            val settings = container.settingsRepository.current()
            WorkScheduler.scheduleNextDailyReport(
                context = applicationContext,
                hour = settings.dailyReportHour,
                minute = settings.dailyReportMinute
            )
            if (settings.driveAutoSyncEnabled) {
                WorkScheduler.enqueueDriveSyncNow(applicationContext)
            }

            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

/**
 * Network-constrained exponential-backoff worker for Google Drive API v3 uploads & pending AI retries.
 */
class DriveSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? DayLensApp ?: return Result.failure()
        val container = app.container

        return try {
            container.reportEngine.regeneratePendingNarratives()
            container.driveSyncManager.processPendingQueue()
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }
}

object WorkScheduler {
    private const val WORK_PERIODIC_SYNC = "daylens_periodic_usage_health_sync"
    private const val WORK_PERIODIC_DRIVE = "daylens_periodic_drive_retry"
    private const val WORK_NIGHTLY_REPORT = "daylens_nightly_report"
    private const val WORK_IMMEDIATE_DRIVE = "daylens_immediate_drive_sync"

    fun initializeSchedules(context: Context, reportHour: Int, reportMinute: Int) {
        val wm = WorkManager.getInstance(context)

        // 1. Periodic Usage + Health sync every 1 hour
        val syncReq = PeriodicWorkRequestBuilder<UsageAndHealthSyncWorker>(1, TimeUnit.HOURS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()

        wm.enqueueUniquePeriodicWork(
            WORK_PERIODIC_SYNC,
            ExistingPeriodicWorkPolicy.KEEP,
            syncReq
        )

        // 2. Periodic offline-safe Drive retry queue every 4 hours when network is connected
        val netConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val drivePeriodic = PeriodicWorkRequestBuilder<DriveSyncWorker>(4, TimeUnit.HOURS)
            .setConstraints(netConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()

        wm.enqueueUniquePeriodicWork(
            WORK_PERIODIC_DRIVE,
            ExistingPeriodicWorkPolicy.KEEP,
            drivePeriodic
        )

        // 3. Exact end-of-day scheduled report trigger
        scheduleNextDailyReport(context, reportHour, reportMinute)
    }

    fun scheduleNextDailyReport(context: Context, hour: Int, minute: Int) {
        val now = LocalDateTime.now()
        val targetTime = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
        var nextRun = now.toLocalDate().atTime(targetTime)
        if (!nextRun.isAfter(now.plusMinutes(1))) {
            nextRun = nextRun.plusDays(1)
        }
        val delayMinutes = Duration.between(now, nextRun).toMinutes().coerceAtLeast(1L)

        val reportReq = OneTimeWorkRequestBuilder<AutomatedReportWorker>()
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NIGHTLY_REPORT,
            ExistingWorkPolicy.REPLACE,
            reportReq
        )
    }

    fun enqueueDriveSyncNow(context: Context) {
        val netConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val oneTime = OneTimeWorkRequestBuilder<DriveSyncWorker>()
            .setConstraints(netConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_IMMEDIATE_DRIVE,
            ExistingWorkPolicy.REPLACE,
            oneTime
        )
    }
}
