package com.daylens.ai.domain.model

import kotlinx.serialization.Serializable

enum class AppCategory(val label: String) {
    PRODUCTIVE("Productive"),
    NEUTRAL("Neutral"),
    DISTRACTING("Distracting");

    companion object {
        fun fromString(value: String): AppCategory =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: NEUTRAL
    }
}

object ActivityCategories {
    const val STUDY = "Study/University"
    const val CODING = "Coding/Projects"
    const val GYM = "Gym/Health"
    const val HABITS = "Habits/Routine"
    const val REST = "Rest/Social"
    const val ENTERTAINMENT = "Entertainment"
    const val WASTED = "Wasted Screen Time"

    val DEFAULTS = listOf(
        STUDY,
        CODING,
        GYM,
        HABITS,
        REST,
        ENTERTAINMENT,
        WASTED
    )

    fun isProductiveDeepWork(category: String): Boolean {
        val lower = category.lowercase()
        return lower.contains("study") ||
            lower.contains("universit") ||
            lower.contains("coding") ||
            lower.contains("project") ||
            lower.contains("work") ||
            lower.contains("o'qish") ||
            lower.contains("dasturlash")
    }

    fun isHealthOrRoutine(category: String): Boolean {
        val lower = category.lowercase()
        return lower.contains("gym") ||
            lower.contains("health") ||
            lower.contains("habit") ||
            lower.contains("sport")
    }

    fun isWastedOrDistracting(category: String): Boolean {
        val lower = category.lowercase()
        return lower.contains("wasted") || lower.contains("distract")
    }
}

enum class PlanPriority(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low");

    companion object {
        fun fromString(value: String): PlanPriority =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: MEDIUM
    }
}

enum class PlanStatus(val label: String) {
    PENDING("Pending"),
    DONE("Done"),
    SNOOZED("Snoozed"),
    SKIPPED("Skipped");

    companion object {
        fun fromString(value: String): PlanStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: PENDING
    }
}

enum class ReportPeriodType(val folderName: String, val displayLabel: String) {
    DAILY("Daily", "Daily"),
    WEEKLY("Weekly", "Weekly"),
    MONTHLY("Monthly", "Monthly"),
    YEARLY("Yearly", "Yearly");

    companion object {
        fun fromString(value: String): ReportPeriodType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: DAILY
    }
}

enum class SyncStatus {
    PENDING,
    SYNCED,
    FAILED,
    SKIPPED_PRIVATE;

    companion object {
        fun fromString(value: String): SyncStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: PENDING
    }
}

enum class AppLanguage(val code: String, val displayName: String, val speechLocale: String) {
    UZ("uz", "O'zbekcha", "uz-UZ"),
    EN("en", "English", "en-US"),
    RU("ru", "Русский", "ru-RU");

    companion object {
        fun fromCode(code: String): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) || it.name.equals(code, ignoreCase = true) } ?: UZ
    }
}

enum class AiProviderType(val displayName: String) {
    GEMINI("Google Gemini API"),
    OPENAI_COMPATIBLE("OpenAI-Compatible REST");

    companion object {
        fun fromString(value: String): AiProviderType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: GEMINI
    }
}

@Serializable
data class RubricWeights(
    val planCompletionPts: Int = 30,
    val deepWorkPts: Int = 25,
    val digitalDisciplinePts: Int = 15,
    val healthPts: Int = 15,
    val consistencyPts: Int = 15
) {
    val total: Int
        get() = planCompletionPts + deepWorkPts + digitalDisciplinePts + healthPts + consistencyPts

    fun normalized(): RubricWeights {
        val sum = total
        if (sum == 100 || sum <= 0) {
            return if (sum <= 0) RubricWeights() else this
        }
        val scale = 100.0 / sum
        val p = (planCompletionPts * scale).toInt()
        val d = (deepWorkPts * scale).toInt()
        val dig = (digitalDisciplinePts * scale).toInt()
        val h = (healthPts * scale).toInt()
        val c = (100 - (p + d + dig + h)).coerceAtLeast(0)
        return RubricWeights(p, d, dig, h, c)
    }
}

data class AppSettings(
    val language: AppLanguage = AppLanguage.UZ,
    val aiProviderType: AiProviderType = AiProviderType.GEMINI,
    val geminiModel: String = "gemini-2.5-flash",
    val openAiBaseUrl: String = "https://api.openai.com/v1",
    val openAiModel: String = "gpt-5.4-mini",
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
    val customCategories: List<String> = ActivityCategories.DEFAULTS,
    val driveConnectedEmail: String = "",
    val driveAutoSyncEnabled: Boolean = true,
    val pinLockEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val onboardingDismissed: Boolean = false
)
