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

enum class ApiKeyVerifyStatus {
    NOT_SET,
    CHECKING,
    VERIFIED,
    INVALID
}

data class ApiKeyVerifyUi(
    val status: ApiKeyVerifyStatus = ApiKeyVerifyStatus.NOT_SET,
    val detail: String = "No API key configured yet."
)

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val permissions: SystemPermissionsState? = null,
    val appRules: List<AppCategoryRuleEntity> = emptyList(),
    val hasGeminiKey: Boolean = false,
    val hasOpenAiKey: Boolean = false,
    val hasPinConfigured: Boolean = false,
    val apiVerify: ApiKeyVerifyUi = ApiKeyVerifyUi(),
    val feedbackMessage: String? = null
)

class SettingsViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val permissionsFlow = MutableStateFlow<SystemPermissionsState?>(null)
    private val keyFlagsFlow = MutableStateFlow(readKeyFlags())
    private val apiVerifyFlow = MutableStateFlow(initialVerifyState())
    private val feedbackFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        container.settingsRepository.settingsFlow,
        permissionsFlow,
        container.database.appUsageDao().observeRules(),
        keyFlagsFlow,
        combine(apiVerifyFlow, feedbackFlow) { v, f -> v to f }
    ) { settings, perms, rules, (hasGemini, hasOpenAi, hasPin), (verifyUi, msg) ->
        SettingsUiState(
            settings = settings,
            permissions = perms,
            appRules = rules,
            hasGeminiKey = hasGemini,
            hasOpenAiKey = hasOpenAi,
            hasPinConfigured = hasPin,
            apiVerify = verifyUi,
            feedbackMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    init {
        refreshPermissions()
        // Automatically verify saved key on Settings open so status is never falsely green
        viewModelScope.launch {
            autoCorrectMisplacedSavedKeys()
            val s = container.settingsRepository.current()
            val hasActiveKey = when (s.aiProviderType) {
                AiProviderType.GEMINI -> container.secretStore.getGeminiApiKey().isNotBlank()
                AiProviderType.OPENAI_COMPATIBLE -> container.secretStore.getOpenAiApiKey().isNotBlank()
            }
            if (hasActiveKey) {
                verifyCurrentAiKeyInternal(announceInBanner = false)
            }
        }
    }

    private fun initialVerifyState(): ApiKeyVerifyUi {
        val hasAny = container.secretStore.getGeminiApiKey().isNotBlank() ||
            container.secretStore.getOpenAiApiKey().isNotBlank()
        return if (hasAny) {
            ApiKeyVerifyUi(ApiKeyVerifyStatus.CHECKING, "Checking saved API key...")
        } else {
            ApiKeyVerifyUi(ApiKeyVerifyStatus.NOT_SET, "No API key configured yet.")
        }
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

    /**
     * Moves a key saved under the wrong provider slot (e.g. OpenAI 'sk-...' key saved while
     * Gemini was selected) into the correct slot and switches the active provider.
     */
    private suspend fun autoCorrectMisplacedSavedKeys() {
        val s = container.settingsRepository.current()
        val geminiSlot = container.secretStore.getGeminiApiKey()
        val openAiSlot = container.secretStore.getOpenAiApiKey()
        var switchTo: AiProviderType? = null

        if (geminiSlot.startsWith("sk-")) {
            if (openAiSlot.isBlank()) container.secretStore.setOpenAiApiKey(geminiSlot)
            container.secretStore.setGeminiApiKey("")
            if (s.aiProviderType == AiProviderType.GEMINI) switchTo = AiProviderType.OPENAI_COMPATIBLE
        }
        val isGeminiCompatEndpoint = s.openAiBaseUrl.contains("generativelanguage.googleapis.com")
        if (openAiSlot.startsWith("AIza") && !isGeminiCompatEndpoint) {
            if (container.secretStore.getGeminiApiKey().isBlank()) container.secretStore.setGeminiApiKey(openAiSlot)
            container.secretStore.setOpenAiApiKey("")
            if (s.aiProviderType == AiProviderType.OPENAI_COMPATIBLE) switchTo = AiProviderType.GEMINI
        }
        if (switchTo != null) {
            container.settingsRepository.updateAiConfig(
                provider = switchTo,
                geminiModel = s.geminiModel,
                openAiBaseUrl = s.openAiBaseUrl,
                openAiModel = s.openAiModel
            )
            feedbackFlow.value = "Detected key type and switched provider to ${switchTo.displayName}."
        }
        keyFlagsFlow.value = readKeyFlags()
    }

    fun saveAndVerifyAiSettings(
        selectedProvider: AiProviderType,
        geminiModel: String,
        openAiBaseUrl: String,
        openAiModel: String,
        newApiKeyInput: String
    ) {
        viewModelScope.launch {
            val trimmedKey = newApiKeyInput.trim()
            // Auto-detect provider from key prefix so an OpenAI key never gets sent to Gemini (and vice versa)
            val isGeminiOpenAiCompatUrl =
                openAiBaseUrl.contains("generativelanguage.googleapis.com")
            val provider = when {
                trimmedKey.startsWith("sk-", ignoreCase = true) -> AiProviderType.OPENAI_COMPATIBLE
                trimmedKey.startsWith("AIza", ignoreCase = true) ->
                    if (selectedProvider == AiProviderType.OPENAI_COMPATIBLE && isGeminiOpenAiCompatUrl) {
                        AiProviderType.OPENAI_COMPATIBLE
                    } else {
                        AiProviderType.GEMINI
                    }
                else -> selectedProvider
            }
            if (provider != selectedProvider) {
                feedbackFlow.value = "Detected ${provider.displayName} key — switched provider automatically."
            }

            container.settingsRepository.updateAiConfig(
                provider = provider,
                geminiModel = geminiModel,
                openAiBaseUrl = openAiBaseUrl.ifBlank { "https://api.openai.com/v1" },
                openAiModel = openAiModel.ifBlank { "gpt-5.4-mini" }
            )
            if (trimmedKey.isNotBlank()) {
                when (provider) {
                    AiProviderType.GEMINI -> container.secretStore.setGeminiApiKey(trimmedKey)
                    AiProviderType.OPENAI_COMPATIBLE -> container.secretStore.setOpenAiApiKey(trimmedKey)
                }
            }
            autoCorrectMisplacedSavedKeys()
            keyFlagsFlow.value = readKeyFlags()

            val activeKeyExists = when (provider) {
                AiProviderType.GEMINI -> container.secretStore.getGeminiApiKey().isNotBlank()
                AiProviderType.OPENAI_COMPATIBLE -> container.secretStore.getOpenAiApiKey().isNotBlank() ||
                    openAiBaseUrl.contains("localhost") || openAiBaseUrl.contains("192.168.")
            }

            if (!activeKeyExists) {
                apiVerifyFlow.value = ApiKeyVerifyUi(
                    status = ApiKeyVerifyStatus.NOT_SET,
                    detail = "No API key entered for ${provider.displayName}."
                )
                feedbackFlow.value = "Saved provider settings, but no API key is set yet."
                return@launch
            }

            verifyCurrentAiKeyInternal(announceInBanner = true)
        }
    }

    fun testAiConnectionNow() {
        viewModelScope.launch {
            verifyCurrentAiKeyInternal(announceInBanner = true)
        }
    }

    private suspend fun verifyCurrentAiKeyInternal(announceInBanner: Boolean) {
        apiVerifyFlow.value = ApiKeyVerifyUi(
            status = ApiKeyVerifyStatus.CHECKING,
            detail = "Testing live connection with AI server..."
        )
        val result = container.aiProviderRouter.verifyActiveProviderConnection()
        if (result.isValid) {
            apiVerifyFlow.value = ApiKeyVerifyUi(
                status = ApiKeyVerifyStatus.VERIFIED,
                detail = result.message
            )
            if (announceInBanner) {
                feedbackFlow.value = "API Key verified! ${result.message}"
            }
        } else {
            apiVerifyFlow.value = ApiKeyVerifyUi(
                status = ApiKeyVerifyStatus.INVALID,
                detail = result.message
            )
            if (announceInBanner) {
                feedbackFlow.value = "API Key check failed: ${result.message}"
            }
        }
    }

    fun clearApiKey(provider: AiProviderType) {
        when (provider) {
            AiProviderType.GEMINI -> container.secretStore.setGeminiApiKey("")
            AiProviderType.OPENAI_COMPATIBLE -> container.secretStore.setOpenAiApiKey("")
        }
        keyFlagsFlow.value = readKeyFlags()
        apiVerifyFlow.value = ApiKeyVerifyUi(
            status = ApiKeyVerifyStatus.NOT_SET,
            detail = "Cleared ${provider.displayName} API key."
        )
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
