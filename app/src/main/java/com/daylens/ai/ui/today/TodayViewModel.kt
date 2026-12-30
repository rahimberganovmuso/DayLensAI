package com.daylens.ai.ui.today

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.daylens.ai.AppContainer
import com.daylens.ai.data.collector.HealthConnectStatus
import com.daylens.ai.data.collector.PermissionsHelper
import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.data.local.AppUsageSnapshotEntity
import com.daylens.ai.data.local.DailySummaryEntity
import com.daylens.ai.data.local.HealthSnapshotEntity
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.logging.NaturalLanguageActivityParser
import com.daylens.ai.domain.logging.ParsedActivityDraft
import com.daylens.ai.domain.model.AppSettings
import com.daylens.ai.domain.model.PlanPriority
import com.daylens.ai.domain.model.PlanStatus
import com.daylens.ai.domain.scoring.PlanVsActualAnalyzer
import com.daylens.ai.domain.scoring.PlanVsActualSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.max

data class TodayUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val summary: DailySummaryEntity? = null,
    val planItems: List<PlanItemEntity> = emptyList(),
    val activityLogs: List<ActivityLogEntity> = emptyList(),
    val appUsage: List<AppUsageSnapshotEntity> = emptyList(),
    val health: HealthSnapshotEntity? = null,
    val planVsActual: PlanVsActualSummary? = null,
    val settings: AppSettings = AppSettings(),
    val usagePermissionGranted: Boolean = false,
    val healthConnectStatus: HealthConnectStatus? = null,
    val isSyncing: Boolean = false,
    val statusBanner: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val selectedDateFlow = MutableStateFlow(LocalDate.now())
    private val isSyncingFlow = MutableStateFlow(false)
    private val statusBannerFlow = MutableStateFlow<String?>(null)
    private val usagePermFlow = MutableStateFlow(
        PermissionsHelper.hasUsageStatsPermission(container.appContext)
    )
    private val hcStatusFlow = MutableStateFlow<HealthConnectStatus?>(null)

    private val dayDataFlow = selectedDateFlow.flatMapLatest { date ->
        val iso = date.toString()
        combine(
            container.database.dailySummaryDao().observeByDate(iso),
            container.database.planItemDao().observeByDate(iso),
            container.database.activityLogDao().observeByDate(iso),
            container.database.appUsageDao().observeByDate(iso),
            container.database.healthSnapshotDao().observeByDate(iso)
        ) { summary, plans, logs, usage, health ->
            DayBundle(date, summary, plans, logs, usage, health)
        }
    }

    val uiState: StateFlow<TodayUiState> = combine(
        dayDataFlow,
        container.settingsRepository.settingsFlow,
        usagePermFlow,
        hcStatusFlow,
        combine(isSyncingFlow, statusBannerFlow) { s, b -> s to b }
    ) { bundle, settings, usagePerm, hcStatus, (syncing, banner) ->
        TodayUiState(
            selectedDate = bundle.date,
            summary = bundle.summary,
            planItems = bundle.plans,
            activityLogs = bundle.logs,
            appUsage = bundle.usage,
            health = bundle.health,
            planVsActual = PlanVsActualAnalyzer.analyze(bundle.plans, bundle.logs),
            settings = settings,
            usagePermissionGranted = usagePerm,
            healthConnectStatus = hcStatus,
            isSyncing = syncing,
            statusBanner = banner
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TodayUiState()
    )

    init {
        refreshNow()
    }

    fun refreshPermissions(context: Context = container.appContext) {
        usagePermFlow.value = PermissionsHelper.hasUsageStatsPermission(context)
        viewModelScope.launch {
            hcStatusFlow.value = container.healthConnectCollector.checkStatus()
        }
    }

    fun selectDate(date: LocalDate) {
        selectedDateFlow.value = date
        refreshNow(date)
    }

    fun shiftDate(days: Long) {
        val next = selectedDateFlow.value.plusDays(days)
        if (!next.isAfter(LocalDate.now().plusDays(1))) {
            selectDate(next)
        }
    }

    fun refreshNow(date: LocalDate = selectedDateFlow.value) {
        viewModelScope.launch {
            isSyncingFlow.value = true
            refreshPermissions()
            runCatching {
                val isCurrentOrPast = !date.isAfter(LocalDate.now())
                container.dayTrackingRepository.syncAndRecomputeDay(
                    date = date,
                    refreshCollectors = isCurrentOrPast
                )
                if (date == LocalDate.now()) {
                    container.proactiveNudgeEvaluator.evaluateTodayNudges(date)
                }
            }.onFailure {
                statusBannerFlow.value = "Sync warning: ${it.message}"
            }
            isSyncingFlow.value = false
        }
    }

    fun togglePrivateDay(enabled: Boolean) {
        val date = selectedDateFlow.value
        viewModelScope.launch {
            container.dayTrackingRepository.togglePrivateDay(date, enabled)
            statusBannerFlow.value = if (enabled) {
                "Private Day enabled: raw logs excluded from cloud AI & Drive."
            } else {
                "Private Day disabled."
            }
        }
    }

    fun dismissOnboardingBanner() {
        viewModelScope.launch {
            container.settingsRepository.setOnboardingDismissed(true)
        }
    }

    fun clearBanner() {
        statusBannerFlow.value = null
    }

    fun parseNaturalLanguageLog(
        rawText: String,
        onParsed: (List<ParsedActivityDraft>) -> Unit
    ) {
        val date = selectedDateFlow.value
        viewModelScope.launch {
            val drafts = container.aiCoachService.parseNaturalActivityLog(date, rawText)
            onParsed(drafts)
        }
    }

    fun saveParsedDrafts(drafts: List<ParsedActivityDraft>, source: String) {
        val date = selectedDateFlow.value
        viewModelScope.launch {
            val entities = drafts.map { it.toEntity(date = date, source = source) }
            container.dayTrackingRepository.addActivityLogs(date, entities)
            statusBannerFlow.value = "Saved ${entities.size} activity log(s)."
        }
    }

    fun deleteActivityLog(log: ActivityLogEntity) {
        viewModelScope.launch {
            container.dayTrackingRepository.deleteActivityLog(log)
        }
    }

    fun addManualPlanItem(
        title: String,
        startHHmm: String,
        endHHmm: String,
        category: String,
        priority: PlanPriority
    ) {
        val date = selectedDateFlow.value
        val zone = ZoneId.systemDefault()
        val startLocal = ParsedActivityDraft.parseHHmm(startHHmm) ?: LocalTime.of(9, 0)
        val endLocal = ParsedActivityDraft.parseHHmm(endHHmm) ?: startLocal.plusHours(1)
        val startMs = date.atTime(startLocal).atZone(zone).toInstant().toEpochMilli()
        val endDate = if (endLocal.isBefore(startLocal)) date.plusDays(1) else date
        val endMs = endDate.atTime(endLocal).atZone(zone).toInstant().toEpochMilli()
        val duration = max(10, ((endMs - startMs) / 60_000L).toInt())

        viewModelScope.launch {
            val id = container.database.planItemDao().insert(
                PlanItemEntity(
                    date = date.toString(),
                    title = title.trim(),
                    startTimeMs = startMs,
                    endTimeMs = endMs,
                    durationMinutes = duration,
                    priority = priority.name,
                    category = category
                )
            )
            container.database.planItemDao().getById(id)?.let {
                container.reminderScheduler.scheduleForPlanItem(it)
            }
            container.dayTrackingRepository.syncAndRecomputeDay(date, refreshCollectors = false)
        }
    }

    fun markPlanDone(itemId: Long) {
        viewModelScope.launch {
            container.dayTrackingRepository.updatePlanStatus(itemId, PlanStatus.DONE)
            container.reminderScheduler.cancelForPlanItem(itemId)
        }
    }

    fun snoozePlan(itemId: Long, minutes: Int = 30) {
        viewModelScope.launch {
            container.dayTrackingRepository.updatePlanStatus(
                itemId = itemId,
                newStatus = PlanStatus.SNOOZED,
                snoozeMinutes = minutes
            )
            container.database.planItemDao().getById(itemId)?.let {
                container.reminderScheduler.scheduleForPlanItem(it)
            }
            statusBannerFlow.value = "Snoozed +${minutes}m."
        }
    }

    fun skipPlan(itemId: Long, reason: String) {
        viewModelScope.launch {
            container.dayTrackingRepository.updatePlanStatus(
                itemId = itemId,
                newStatus = PlanStatus.SKIPPED,
                skipReason = reason
            )
            container.reminderScheduler.cancelForPlanItem(itemId)
        }
    }

    private data class DayBundle(
        val date: LocalDate,
        val summary: DailySummaryEntity?,
        val plans: List<PlanItemEntity>,
        val logs: List<ActivityLogEntity>,
        val usage: List<AppUsageSnapshotEntity>,
        val health: HealthSnapshotEntity?
    )

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return TodayViewModel(container) as T
                }
            }
    }
}
