package com.daylens.ai

import android.app.Application
import android.content.Context
import com.daylens.ai.data.ai.AiCoachService
import com.daylens.ai.data.ai.AiProviderRouter
import com.daylens.ai.data.backup.BackupRestoreManager
import com.daylens.ai.data.collector.HealthConnectCollector
import com.daylens.ai.data.collector.UsageStatsCollector
import com.daylens.ai.data.drive.DriveSyncManager
import com.daylens.ai.data.drive.GoogleDriveAuthManager
import com.daylens.ai.data.drive.GoogleDriveRestClient
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.data.repository.DayTrackingRepository
import com.daylens.ai.domain.report.HierarchicalReportEngine
import com.daylens.ai.notifications.NotificationHelper
import com.daylens.ai.notifications.ProactiveNudgeEvaluator
import com.daylens.ai.notifications.ReminderScheduler
import com.daylens.ai.security.KeystoreSecretStore
import com.daylens.ai.workers.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: DayLensDatabase by lazy { DayLensDatabase.getInstance(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val secretStore: KeystoreSecretStore by lazy { KeystoreSecretStore(appContext) }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(65, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    val usageStatsCollector: UsageStatsCollector by lazy {
        UsageStatsCollector(appContext, database.appUsageDao())
    }

    val healthConnectCollector: HealthConnectCollector by lazy {
        HealthConnectCollector(appContext, database.healthSnapshotDao())
    }

    val dayTrackingRepository: DayTrackingRepository by lazy {
        DayTrackingRepository(
            db = database,
            settingsRepository = settingsRepository,
            usageStatsCollector = usageStatsCollector,
            healthConnectCollector = healthConnectCollector
        )
    }

    val aiProviderRouter: AiProviderRouter by lazy {
        AiProviderRouter(
            settingsRepository = settingsRepository,
            secretStore = secretStore,
            httpClient = okHttpClient
        )
    }

    val aiCoachService: AiCoachService by lazy {
        AiCoachService(
            db = database,
            settingsRepository = settingsRepository,
            router = aiProviderRouter
        )
    }

    val reminderScheduler: ReminderScheduler by lazy {
        ReminderScheduler(
            context = appContext,
            planItemDao = database.planItemDao()
        )
    }

    val proactiveNudgeEvaluator: ProactiveNudgeEvaluator by lazy {
        ProactiveNudgeEvaluator(
            context = appContext,
            db = database,
            settingsRepository = settingsRepository
        )
    }

    val driveAuthManager: GoogleDriveAuthManager by lazy {
        GoogleDriveAuthManager(
            context = appContext,
            secretStore = secretStore,
            settingsRepository = settingsRepository
        )
    }

    val driveRestClient: GoogleDriveRestClient by lazy {
        GoogleDriveRestClient(
            httpClient = okHttpClient,
            syncQueueDao = database.syncQueueDao()
        )
    }

    val driveSyncManager: DriveSyncManager by lazy {
        DriveSyncManager(
            context = appContext,
            db = database,
            settingsRepository = settingsRepository,
            authManager = driveAuthManager,
            driveClient = driveRestClient
        ).apply {
            onQueueEnqueued = { WorkScheduler.enqueueDriveSyncNow(appContext) }
        }
    }

    val reportEngine: HierarchicalReportEngine by lazy {
        HierarchicalReportEngine(
            context = appContext,
            db = database,
            settingsRepository = settingsRepository,
            aiRouter = aiProviderRouter,
            dayTrackingRepository = dayTrackingRepository
        ).apply {
            onReportSavedCallback = { record ->
                driveSyncManager.enqueueReportForSync(record)
            }
        }
    }

    val backupRestoreManager: BackupRestoreManager by lazy {
        BackupRestoreManager(
            context = appContext,
            db = database,
            settingsRepository = settingsRepository
        )
    }
}

class DayLensApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        container = AppContainer(this)
        container.appScope.launch {
            runCatching { container.usageStatsCollector.seedInstalledLauncherApps() }
            runCatching { container.reminderScheduler.syncAllUpcomingReminders() }
            runCatching {
                val settings = container.settingsRepository.current()
                WorkScheduler.initializeSchedules(
                    context = this@DayLensApp,
                    reportHour = settings.dailyReportHour,
                    reportMinute = settings.dailyReportMinute
                )
            }
        }
    }
}
