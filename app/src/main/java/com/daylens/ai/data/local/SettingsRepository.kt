package com.daylens.ai.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AiProviderType
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.AppSettings
import com.daylens.ai.domain.model.RubricWeights
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "daylens_settings")

class SettingsRepository(private val context: Context) {

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val rawCats = prefs[KEY_CUSTOM_CATEGORIES]
        val categories = rawCats?.split("|")?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() } ?: ActivityCategories.DEFAULTS

        AppSettings(
            language = AppLanguage.fromCode(prefs[KEY_LANGUAGE] ?: AppLanguage.UZ.code),
            aiProviderType = AiProviderType.fromString(prefs[KEY_AI_PROVIDER] ?: AiProviderType.GEMINI.name),
            geminiModel = prefs[KEY_GEMINI_MODEL] ?: "gemini-2.5-flash",
            openAiBaseUrl = prefs[KEY_OPENAI_BASE_URL] ?: "https://api.openai.com/v1",
            openAiModel = prefs[KEY_OPENAI_MODEL] ?: "gpt-4o-mini",
            rubricWeights = RubricWeights(
                planCompletionPts = prefs[KEY_W_PLAN] ?: 30,
                deepWorkPts = prefs[KEY_W_DEEP] ?: 25,
                digitalDisciplinePts = prefs[KEY_W_DIGITAL] ?: 15,
                healthPts = prefs[KEY_W_HEALTH] ?: 15,
                consistencyPts = prefs[KEY_W_CONSISTENCY] ?: 15
            ),
            dailyStepGoal = prefs[KEY_STEP_GOAL] ?: 8000,
            dailyDeepWorkGoalMinutes = prefs[KEY_DEEP_WORK_GOAL] ?: 240,
            dailySleepGoalMinutes = prefs[KEY_SLEEP_GOAL] ?: 450,
            distractingLimitMinutes = prefs[KEY_DISTRACTING_LIMIT] ?: 90,
            totalScreenLimitMinutes = prefs[KEY_TOTAL_SCREEN_LIMIT] ?: 300,
            lateNightStartHour = prefs[KEY_LATE_START] ?: 23,
            lateNightEndHour = prefs[KEY_LATE_END] ?: 6,
            dailyReportHour = prefs[KEY_REPORT_HOUR] ?: 22,
            dailyReportMinute = prefs[KEY_REPORT_MINUTE] ?: 30,
            customCategories = categories,
            driveConnectedEmail = prefs[KEY_DRIVE_EMAIL] ?: "",
            driveAutoSyncEnabled = prefs[KEY_DRIVE_AUTOSYNC] ?: true,
            pinLockEnabled = prefs[KEY_PIN_LOCK] ?: false,
            biometricEnabled = prefs[KEY_BIOMETRIC_LOCK] ?: false,
            onboardingDismissed = prefs[KEY_ONBOARDING_DISMISSED] ?: false
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun updateLanguage(language: AppLanguage) {
        context.dataStore.edit { it[KEY_LANGUAGE] = language.code }
    }

    suspend fun updateAiConfig(
        provider: AiProviderType,
        geminiModel: String,
        openAiBaseUrl: String,
        openAiModel: String
    ) {
        context.dataStore.edit {
            it[KEY_AI_PROVIDER] = provider.name
            it[KEY_GEMINI_MODEL] = geminiModel.trim().ifBlank { "gemini-2.5-flash" }
            it[KEY_OPENAI_BASE_URL] = openAiBaseUrl.trim().trimEnd('/').ifBlank { "https://api.openai.com/v1" }
            it[KEY_OPENAI_MODEL] = openAiModel.trim().ifBlank { "gpt-4o-mini" }
        }
    }

    suspend fun updateRubricWeights(weights: RubricWeights) {
        val norm = weights.normalized()
        context.dataStore.edit {
            it[KEY_W_PLAN] = norm.planCompletionPts
            it[KEY_W_DEEP] = norm.deepWorkPts
            it[KEY_W_DIGITAL] = norm.digitalDisciplinePts
            it[KEY_W_HEALTH] = norm.healthPts
            it[KEY_W_CONSISTENCY] = norm.consistencyPts
        }
    }

    suspend fun updateGoalsAndLimits(
        stepGoal: Int,
        deepWorkMinutes: Int,
        sleepMinutes: Int,
        distractingLimitMinutes: Int,
        totalScreenLimitMinutes: Int,
        lateStartHour: Int,
        lateEndHour: Int
    ) {
        context.dataStore.edit {
            it[KEY_STEP_GOAL] = stepGoal.coerceIn(1000, 50000)
            it[KEY_DEEP_WORK_GOAL] = deepWorkMinutes.coerceIn(30, 720)
            it[KEY_SLEEP_GOAL] = sleepMinutes.coerceIn(240, 720)
            it[KEY_DISTRACTING_LIMIT] = distractingLimitMinutes.coerceIn(10, 600)
            it[KEY_TOTAL_SCREEN_LIMIT] = totalScreenLimitMinutes.coerceIn(30, 960)
            it[KEY_LATE_START] = lateStartHour.coerceIn(0, 23)
            it[KEY_LATE_END] = lateEndHour.coerceIn(0, 23)
        }
    }

    suspend fun updateReportSchedule(hour: Int, minute: Int) {
        context.dataStore.edit {
            it[KEY_REPORT_HOUR] = hour.coerceIn(0, 23)
            it[KEY_REPORT_MINUTE] = minute.coerceIn(0, 59)
        }
    }

    suspend fun updateCustomCategories(categories: List<String>) {
        val cleaned = categories.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isNotEmpty()) {
            context.dataStore.edit { it[KEY_CUSTOM_CATEGORIES] = cleaned.joinToString("|") }
        }
    }

    suspend fun updateDriveAccount(email: String, autoSync: Boolean) {
        context.dataStore.edit {
            it[KEY_DRIVE_EMAIL] = email
            it[KEY_DRIVE_AUTOSYNC] = autoSync
        }
    }

    suspend fun updateAppLock(pinEnabled: Boolean, biometricEnabled: Boolean) {
        context.dataStore.edit {
            it[KEY_PIN_LOCK] = pinEnabled
            it[KEY_BIOMETRIC_LOCK] = biometricEnabled
        }
    }

    suspend fun setOnboardingDismissed(dismissed: Boolean) {
        context.dataStore.edit { it[KEY_ONBOARDING_DISMISSED] = dismissed }
    }

    suspend fun restoreFromBackup(settings: AppSettings) {
        context.dataStore.edit {
            it[KEY_LANGUAGE] = settings.language.code
            it[KEY_AI_PROVIDER] = settings.aiProviderType.name
            it[KEY_GEMINI_MODEL] = settings.geminiModel
            it[KEY_OPENAI_BASE_URL] = settings.openAiBaseUrl
            it[KEY_OPENAI_MODEL] = settings.openAiModel
            it[KEY_W_PLAN] = settings.rubricWeights.planCompletionPts
            it[KEY_W_DEEP] = settings.rubricWeights.deepWorkPts
            it[KEY_W_DIGITAL] = settings.rubricWeights.digitalDisciplinePts
            it[KEY_W_HEALTH] = settings.rubricWeights.healthPts
            it[KEY_W_CONSISTENCY] = settings.rubricWeights.consistencyPts
            it[KEY_STEP_GOAL] = settings.dailyStepGoal
            it[KEY_DEEP_WORK_GOAL] = settings.dailyDeepWorkGoalMinutes
            it[KEY_SLEEP_GOAL] = settings.dailySleepGoalMinutes
            it[KEY_DISTRACTING_LIMIT] = settings.distractingLimitMinutes
            it[KEY_TOTAL_SCREEN_LIMIT] = settings.totalScreenLimitMinutes
            it[KEY_LATE_START] = settings.lateNightStartHour
            it[KEY_LATE_END] = settings.lateNightEndHour
            it[KEY_REPORT_HOUR] = settings.dailyReportHour
            it[KEY_REPORT_MINUTE] = settings.dailyReportMinute
            it[KEY_CUSTOM_CATEGORIES] = settings.customCategories.joinToString("|")
        }
    }

    companion object {
        private val KEY_LANGUAGE = stringPreferencesKey("language")
        private val KEY_AI_PROVIDER = stringPreferencesKey("ai_provider")
        private val KEY_GEMINI_MODEL = stringPreferencesKey("gemini_model")
        private val KEY_OPENAI_BASE_URL = stringPreferencesKey("openai_base_url")
        private val KEY_OPENAI_MODEL = stringPreferencesKey("openai_model")

        private val KEY_W_PLAN = intPreferencesKey("weight_plan")
        private val KEY_W_DEEP = intPreferencesKey("weight_deep_work")
        private val KEY_W_DIGITAL = intPreferencesKey("weight_digital")
        private val KEY_W_HEALTH = intPreferencesKey("weight_health")
        private val KEY_W_CONSISTENCY = intPreferencesKey("weight_consistency")

        private val KEY_STEP_GOAL = intPreferencesKey("daily_step_goal")
        private val KEY_DEEP_WORK_GOAL = intPreferencesKey("daily_deep_work_goal_min")
        private val KEY_SLEEP_GOAL = intPreferencesKey("daily_sleep_goal_min")
        private val KEY_DISTRACTING_LIMIT = intPreferencesKey("distracting_limit_min")
        private val KEY_TOTAL_SCREEN_LIMIT = intPreferencesKey("total_screen_limit_min")
        private val KEY_LATE_START = intPreferencesKey("late_night_start_hour")
        private val KEY_LATE_END = intPreferencesKey("late_night_end_hour")
        private val KEY_REPORT_HOUR = intPreferencesKey("daily_report_hour")
        private val KEY_REPORT_MINUTE = intPreferencesKey("daily_report_minute")
        private val KEY_CUSTOM_CATEGORIES = stringPreferencesKey("custom_categories")
        private val KEY_DRIVE_EMAIL = stringPreferencesKey("drive_connected_email")
        private val KEY_DRIVE_AUTOSYNC = booleanPreferencesKey("drive_auto_sync")
        private val KEY_PIN_LOCK = booleanPreferencesKey("pin_lock_enabled")
        private val KEY_BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock_enabled")
        private val KEY_ONBOARDING_DISMISSED = booleanPreferencesKey("onboarding_dismissed")
    }
}
