package com.daylens.ai.data.ai

import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.logging.ParsedActivityDraft
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.PlanPriority
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.max

@Serializable
data class AiParsedTaskJson(
    val title: String,
    val startTime: String, // HH:mm
    val endTime: String,   // HH:mm
    val durationMinutes: Int = 60,
    val priority: String = "MEDIUM",
    val category: String = ActivityCategories.STUDY
) {
    fun normalized(): AiParsedTaskJson {
        val start = ParsedActivityDraft.parseHHmm(startTime) ?: LocalTime.of(9, 0)
        val end = ParsedActivityDraft.parseHHmm(endTime) ?: start.plusMinutes(durationMinutes.coerceAtLeast(15).toLong())
        val computedMin = if (end.isAfter(start)) {
            ((end.toSecondOfDay() - start.toSecondOfDay()) / 60).coerceAtLeast(10)
        } else {
            durationMinutes.coerceIn(15, 360)
        }
        return copy(
            title = title.trim().ifBlank { "Planned Task" },
            startTime = "%02d:%02d".format(start.hour, start.minute),
            endTime = "%02d:%02d".format(end.hour, end.minute),
            durationMinutes = computedMin,
            priority = PlanPriority.fromString(priority).name,
            category = category.trim().ifBlank { ActivityCategories.STUDY }
        )
    }

    fun toPlanEntity(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): PlanItemEntity {
        val clean = normalized()
        val startLocal = ParsedActivityDraft.parseHHmm(clean.startTime) ?: LocalTime.of(9, 0)
        val endLocal = ParsedActivityDraft.parseHHmm(clean.endTime) ?: startLocal.plusHours(1)
        val startMs = date.atTime(startLocal).atZone(zone).toInstant().toEpochMilli()
        val endDate = if (endLocal.isBefore(startLocal)) date.plusDays(1) else date
        val endMs = endDate.atTime(endLocal).atZone(zone).toInstant().toEpochMilli()
        val dur = max(10, ((endMs - startMs) / 60_000L).toInt())

        return PlanItemEntity(
            date = date.toString(),
            title = clean.title,
            startTimeMs = startMs,
            endTimeMs = endMs,
            durationMinutes = dur,
            priority = clean.priority,
            category = clean.category,
            reminderEnabled = true
        )
    }
}

@Serializable
data class PlanCritiqueFlags(
    val overbookedWarning: String? = null,
    val missingBreaksWarning: String? = null,
    val sleepProtectionWarning: String? = null,
    val lowHealthWarning: String? = null,
    val distractionRiskWarning: String? = null
) {
    fun allWarnings(): List<String> = listOfNotNull(
        overbookedWarning?.takeIf { it.isNotBlank() },
        missingBreaksWarning?.takeIf { it.isNotBlank() },
        sleepProtectionWarning?.takeIf { it.isNotBlank() },
        lowHealthWarning?.takeIf { it.isNotBlank() },
        distractionRiskWarning?.takeIf { it.isNotBlank() }
    )
}

@Serializable
data class PlanCritiquePayload(
    val targetDate: String,
    val isPlanRealistic: Boolean,
    val critiqueSummary: String,
    val flags: PlanCritiqueFlags = PlanCritiqueFlags(),
    val parsedOriginalPlan: List<AiParsedTaskJson> = emptyList(),
    val suggestedRevisedPlan: List<AiParsedTaskJson> = emptyList(),
    val appliedVariant: String = "", // "", "SUGGESTED", "ORIGINAL", "EDITED"
    val usedCloudAi: Boolean = false,
    val cloudAiWarning: String? = null
) {
    fun validated(): PlanCritiquePayload {
        val cleanOrig = parsedOriginalPlan.map { it.normalized() }
        val cleanRev = suggestedRevisedPlan.map { it.normalized() }.ifEmpty { cleanOrig }
        return copy(
            critiqueSummary = critiqueSummary.trim().ifBlank { "Plan analyzed." },
            parsedOriginalPlan = cleanOrig,
            suggestedRevisedPlan = cleanRev
        )
    }
}

@Serializable
data class AiActivityParseResponse(
    val activities: List<ParsedActivityDraft> = emptyList()
)

@Serializable
data class AiReportNarrativeResponse(
    val executiveSummary: String = "",
    val topWins: List<String> = emptyList(),
    val timeLeaks: List<String> = emptyList(),
    val skippedRootCauses: List<String> = emptyList(),
    val crossMetricInsights: List<String> = emptyList(),
    val nextPeriodActionPlan: List<String> = emptyList()
)

@Serializable
data class EveningCheckInResult(
    val productivityScore: Int = 0,
    val healthScore: Int = 0,
    val exerciseMinutes: Int = 0,
    val productivityFeedback: String = "",
    val healthFeedback: String = "",
    val advice: String = "",
    val usedCloudAi: Boolean = true
) {
    fun clamped(): EveningCheckInResult = copy(
        productivityScore = productivityScore.coerceIn(0, 100),
        healthScore = healthScore.coerceIn(0, 100),
        exerciseMinutes = exerciseMinutes.coerceIn(0, 600)
    )

    fun toChatReply(): String = buildString {
        appendLine("Productivity: $productivityScore/100 — $productivityFeedback")
        appendLine("Health: $healthScore/100 — $healthFeedback")
        if (advice.isNotBlank()) appendLine("Advice: $advice")
    }.trim()
}

/**
 * Extracts and validates JSON objects returned by LLMs, handling markdown fences,
 * surrounding prose, trailing commas, and malformed fields safely without crashing.
 */
object AiJsonParser {

    val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = true
    }

    fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        // Strip ```json ... ``` fences if present
        val fenceRegex = Regex("""```(?:json)?\s*([\s\S]*?)```""", RegexOption.IGNORE_CASE)
        val candidate = fenceRegex.find(trimmed)?.groupValues?.get(1)?.trim() ?: trimmed

        val firstBrace = candidate.indexOf('{')
        if (firstBrace < 0) return null

        var depth = 0
        var inString = false
        var escape = false
        for (i in firstBrace until candidate.length) {
            val ch = candidate[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        val slice = candidate.substring(firstBrace, i + 1)
                        return removeTrailingCommas(slice)
                    }
                }
            }
        }
        return null
    }

    private fun removeTrailingCommas(jsonText: String): String {
        return jsonText.replace(Regex(""",\s*([}\]])"""), "$1")
    }

    fun <T> decodeStrictOrError(raw: String, serializer: KSerializer<T>): Result<T> {
        val extracted = extractJsonObject(raw)
            ?: return Result.failure(IllegalArgumentException("No JSON object found in AI output"))
        return runCatching {
            lenientJson.decodeFromString(serializer, extracted)
        }
    }

    fun parsePlanCritiqueOrFallback(
        raw: String,
        fallbackGenerator: () -> PlanCritiquePayload
    ): PlanCritiquePayload {
        return decodeStrictOrError(raw, PlanCritiquePayload.serializer())
            .mapCatching { payload ->
                require(payload.parsedOriginalPlan.isNotEmpty() || payload.suggestedRevisedPlan.isNotEmpty()) {
                    "Parsed plan lists cannot both be empty"
                }
                payload.validated()
            }
            .getOrElse { fallbackGenerator() }
    }
}
