package com.daylens.ai.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.daylens.ai.AppContainer
import com.daylens.ai.data.collector.HealthConnectStatus
import com.daylens.ai.data.collector.PermissionsHelper
import com.daylens.ai.data.collector.SystemPermissionsState
import com.daylens.ai.data.local.AppCategoryRuleEntity
import com.daylens.ai.domain.model.AiProviderType
import com.daylens.ai.domain.model.AppCategory
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.AppSettings
import com.daylens.ai.domain.model.RubricWeights
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val permissions: SystemPermissionsState? = null,
    val appRules: List<AppCategoryRuleEntity> = emptyList(),
    val hasGeminiKey: Boolean = false,
    val hasOpenAiKey: Boolean = false,
    val hasPinConfigured: Boolean = false,
    val feedbackMessage: String? = null
)

class SettingsViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val permissionsFlow = MutableStateFlow<SystemPermissionsState?>(null)
    private val keyFlagsFlow = MutableStateFlow(readKeyFlags())
    private val feedbackFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        container.settingsRepository.settingsFlow,
        permissionsFlow,
        container.database.appUsageDao().observeRules(),
        keyFlagsFlow,
        feedbackFlow
    ) { settings, perms, rules, (hasGemini, hasOpenAi, hasPin), msg ->
        SettingsUiState(
            settings = settings,
            permissions = perms,
            appRules = rules,
            hasGeminiKey = hasGemini,
            hasOpenAiKey = hasOpenAi,
            hasPinConfigured = hasPin,
            feedbackMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    init {
        refreshPermissions()
    }

    private fun readKeyFlags(): Triple<Boolean, Boolean, Boolean> {
        return Triple(
            container.secretStore.getGeminiApiKey().isNotBlank(),
            container.secretStore.getOpenAiApiKey().isNotBlank(),
            container.secretStore.hasPinConfigured()
        )
    }

    fun refreshPermissions(context: Context = container.appContext) {
        viewModelScope.launch {
            val hcStatus: HealthConnectStatus = container.healthConnectCollector.checkStatus()
            permissionsFlow.value = SystemPermissionsState(
                usageAccessGranted = PermissionsHelper.hasUsageStatsPermission(context),
                notificationsGranted = PermissionsHelper.hasNotificationPermission(context),
                audioGranted = PermissionsHelper.hasAudioPermission(context),
                exactAlarmGranted = PermissionsHelper.canScheduleExactAlarms(context),
                batteryOptimizationIgnored = PermissionsHelper.isIgnoringBatteryOptimizations(context),
                healthConnectStatus = hcStatus
            )
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            container.settingsRepository.updateLanguage(language)
            feedbackFlow.value = "Language set to ${language.displayName}"
        }
    }

    fun saveAiSettings(
        provider: AiProviderType,
        geminiModel: String,
        openAiBaseUrl: String,
        openAiModel: String,
        newApiKeyInput: String
    ) {
        viewModelScope.launch {
            container.settingsRepository.updateAiConfig(
                provider = provider,
                geminiModel = geminiModel,
                openAiBaseUrl = openAiBaseUrl,
                openAiModel = openAiModel
            )
            if (newApiKeyInput.isNotBlank()) {
                when (provider) {
                    AiProviderType.GEMINI -> container.secretStore.setGeminiApiKey(newApiKeyInput)
                    AiProviderType.OPENAI_COMPATIBLE -> container.secretStore.setOpenAiApiKey(newApiKeyInput)
                }
            }
            keyFlagsFlow.value = readKeyFlags()
            feedbackFlow.value = "AI configuration saved securely in Android Keystore."
        }
    }

    fun clearApiKey(provider: AiProviderType) {
        when (provider) {
            AiProviderType.GEMINI -> container.secretStore.setGeminiApiKey("")
            AiProviderType.OPENAI_COMPATIBLE -> container.secretStore.setOpenAiApiKey("")
        }
        keyFlagsFlow.value = readKeyFlags()
        feedbackFlow.value = "Cleared ${provider.displayName} key."
    }

    fun saveRubricWeights(weights: RubricWeights) {
        viewModelScope.launch {
            container.settingsRepository.updateRubricWeights(weights)
            container.dayTrackingRepository.syncAndRecomputeDay(refreshCollectors = false)
            feedbackFlow.value = "100-pt rubric weights updated."
        }
    }

    fun saveGoalsAndLimits(
        stepGoal: Int,
        deepWorkMin: Int,
        sleepMin: Int,
        distractingLimitMin: Int,
        totalScreenLimitMin: Int,
        lateStartHour: Int,
        lateEndHour: Int,
        reportHour: Int,
        reportMinute: Int
    ) {
        viewModelScope.launch {
            container.settingsRepository.updateGoalsAndLimits(
                stepGoal = stepGoal,
                deepWorkMinutes = deepWorkMin,
                sleepMinutes = sleepMin,
                distractingLimitMinutes = distractingLimitMin,
                totalScreenLimitMinutes = totalScreenLimitMin,
                lateStartHour = lateStartHour,
                lateEndHour = lateEndHour
            )
            container.settingsRepository.updateReportSchedule(reportHour, reportMinute)
            com.daylens.ai.workers.WorkScheduler.scheduleNextDailyReport(
                context = container.appContext,
                hour = reportHour,
                minute = reportMinute
            )
            container.dayTrackingRepository.syncAndRecomputeDay(refreshCollectors = false)
            feedbackFlow.value = "Goals, limits & report schedule saved."
        }
    }

    fun updateAppRule(rule: AppCategoryRuleEntity, newCategory: AppCategory, limitMinutes: Int) {
        viewModelScope.launch {
            container.database.appUsageDao().upsertRule(
                rule.copy(
                    category = newCategory.name,
                    dailyLimitMinutes = limitMinutes.coerceIn(0, 600),
                    isUserOverride = true,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            container.dayTrackingRepository.syncAndRecomputeDay(refreshCollectors = true)
        }
    }

    fun addCustomCategory(newCategory: String) {
        val trimmed = newCategory.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            val current = container.settingsRepository.current().customCategories
            container.settingsRepository.updateCustomCategories(current + trimmed)
            feedbackFlow.value = "Added category '$trimmed'."
        }
    }

    fun removeCustomCategory(category: String) {
        viewModelScope.launch {
            val current = container.settingsRepository.current().customCategories
            if (current.size > 1) {
                container.settingsRepository.updateCustomCategories(current - category)
            }
        }
    }

    fun configurePinLock(newPin: String, enableBiometric: Boolean) {
        viewModelScope.launch {
            if (newPin.length in 4..8) {
                container.secretStore.setPin(newPin)
                container.settingsRepository.updateAppLock(pinEnabled = true, biometricEnabled = enableBiometric)
                keyFlagsFlow.value = readKeyFlags()
                feedbackFlow.value = "App PIN lock enabled."
            }
        }
    }

    fun disableAppLock() {
        viewModelScope.launch {
            container.secretStore.clearPin()
            container.settingsRepository.updateAppLock(pinEnabled = false, biometricEnabled = false)
            keyFlagsFlow.value = readKeyFlags()
            feedbackFlow.value = "App lock disabled."
        }
    }

    fun setBiometricLock(enabled: Boolean) {
        viewModelScope.launch {
            val pinOn = container.secretStore.hasPinConfigured()
            container.settingsRepository.updateAppLock(pinEnabled = pinOn, biometricEnabled = enabled && pinOn)
        }
    }

    fun setFeedback(message: String?) {
        feedbackFlow.value = message
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SettingsViewModel(container) as T
                }
            }
    }
}
