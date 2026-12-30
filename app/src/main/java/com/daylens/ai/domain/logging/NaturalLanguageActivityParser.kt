package com.daylens.ai.domain.logging

import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.domain.model.ActivityCategories
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.max

@Serializable
data class ParsedActivityDraft(
    val title: String,
    val startTime: String, // HH:mm
    val endTime: String,   // HH:mm
    val category: String,
    val energy: Int = 3,
    val mood: Int = 3,
    val notes: String = ""
) {
    fun toEntity(
        date: LocalDate,
        source: String,
        zone: ZoneId = ZoneId.systemDefault()
    ): ActivityLogEntity {
        val startLocal = parseHHmm(startTime) ?: LocalTime.of(9, 0)
        val endLocal = parseHHmm(endTime) ?: startLocal.plusHours(1)
        val startEpoch = date.atTime(startLocal).atZone(zone).toInstant().toEpochMilli()
        val endDate = if (endLocal.isBefore(startLocal)) date.plusDays(1) else date
        val endEpoch = endDate.atTime(endLocal).atZone(zone).toInstant().toEpochMilli()
        val durationMin = max(5, ((endEpoch - startEpoch) / 60_000L).toInt())

        return ActivityLogEntity(
            date = date.toString(),
            title = title.trim().ifBlank { "Activity" },
            startTimeMs = startEpoch,
            endTimeMs = endEpoch,
            durationMinutes = durationMin,
            category = category.ifBlank { ActivityCategories.HABITS },
            energy = energy.coerceIn(1, 5),
            mood = mood.coerceIn(1, 5),
            notes = notes.trim(),
            source = source
        )
    }

    companion object {
        fun parseHHmm(raw: String): LocalTime? {
            val cleaned = raw.trim()
            val match = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(cleaned) ?: return null
            val h = match.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: return null
            val m = match.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: return null
            return LocalTime.of(h, m)
        }
    }
}

/**
 * Offline deterministic natural-language parser for English, Uzbek, and Russian check-ins.
 * Example: "From 14:00 to 16:00 I studied Operating Systems, then worked out 1 hour at the gym"
 * Used directly when offline or Private Day is enabled, and as a zero-failure fallback behind AI parsing.
 */
object NaturalLanguageActivityParser {

    private val RANGE_REGEX = Regex(
        pattern = """(?i)(?:from|с|dan)?\s*(\d{1,2})(?::(\d{2}))?\s*(?:to|-|–|until|gacha|dan\s+|\s+do\s+|до)\s*(\d{1,2})(?::(\d{2}))?(?:\s*gacha)?""",
    )

    private val DURATION_HOURS_REGEX = Regex(
        pattern = """(?i)(\d+(?:[.,]\d+)?)\s*(?:hours?|hrs?|hr|h|soat|час(?:а|ов)?)"""
    )

    private val DURATION_MINS_REGEX = Regex(
        pattern = """(?i)(\d+)\s*(?:minutes?|mins?|min|m|daqiqa|минут(?:ы)?)"""
    )

    private val SPLIT_CLAUSE_REGEX = Regex(
        pattern = """(?i)(?:,\s*(?:then|and then|keyin|so'ng|потом|затем)\s+|\.\s+|\s+(?:then|keyin|so'ng|потом|затем)\s+|;\s*)"""
    )

    fun parseOffline(
        rawInput: String,
        defaultNow: LocalTime = LocalTime.now()
    ): List<ParsedActivityDraft> {
        val text = rawInput.trim()
        if (text.isBlank()) return emptyList()

        val clauses = text.split(SPLIT_CLAUSE_REGEX)
            .map { it.trim().trim(',', '.') }
            .filter { it.isNotBlank() }

        val results = mutableListOf<ParsedActivityDraft>()
        var rollingCursorTime: LocalTime? = null

        for (clause in clauses) {
            val rangeMatch = RANGE_REGEX.find(clause)
            var start: LocalTime
            var end: LocalTime
            var cleanedTitle = clause

            if (rangeMatch != null) {
                val sh = rangeMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 9
                val sm = rangeMatch.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
                val eh = rangeMatch.groupValues[3].toIntOrNull()?.coerceIn(0, 23) ?: ((sh + 1) % 24)
                val em = rangeMatch.groupValues[4].toIntOrNull()?.coerceIn(0, 59) ?: 0
                start = LocalTime.of(sh, sm)
                end = LocalTime.of(eh, em)
                cleanedTitle = clause.removeRange(rangeMatch.range).trim()
            } else {
                val durMinutes = extractDurationMinutes(clause) ?: 60
                if (rollingCursorTime != null) {
                    start = rollingCursorTime
                    end = start.plusMinutes(durMinutes.toLong())
                } else {
                    end = defaultNow.withSecond(0).withNano(0)
                    start = end.minusMinutes(durMinutes.toLong())
                }
                cleanedTitle = DURATION_HOURS_REGEX.replace(cleanedTitle, "")
                cleanedTitle = DURATION_MINS_REGEX.replace(cleanedTitle, "")
            }

            rollingCursorTime = end
            val title = cleanActivityTitle(cleanedTitle).ifBlank { clause.take(60) }
            val category = inferCategory(clause)

            results += ParsedActivityDraft(
                title = title,
                startTime = "%02d:%02d".format(start.hour, start.minute),
                endTime = "%02d:%02d".format(end.hour, end.minute),
                category = category,
                energy = 3,
                mood = 3,
                notes = rawInput.takeIf { clauses.size == 1 }.orEmpty()
            )
        }
        return results
    }

    private fun extractDurationMinutes(clause: String): Int? {
        var total = 0
        var matched = false
        DURATION_HOURS_REGEX.find(clause)?.let { m ->
            val hours = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: 0.0
            if (hours > 0) {
                total += (hours * 60.0).toInt()
                matched = true
            }
        }
        DURATION_MINS_REGEX.find(clause)?.let { m ->
            val mins = m.groupValues[1].toIntOrNull() ?: 0
            if (mins > 0) {
                total += mins
                matched = true
            }
        }
        return total.takeIf { matched && it > 0 }
    }

    private fun cleanActivityTitle(raw: String): String {
        val cleaned = raw
            .replace(Regex("""(?i)^(from|dan|gacha|i\s+|men\s+|я\s+|for\s+|at\s+)+"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim(' ', ',', '-', '–', ':')
        return cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    fun inferCategory(text: String): String {
        val l = text.lowercase()
        return when {
            listOf("study", "studied", "universit", "lecture", "exam", "homework", "operating system", "math", "o'qi", "dars", "imtihon", "учеб", "лекци").any { l.contains(it) } ->
                ActivityCategories.STUDY
            listOf("code", "coded", "coding", "project", "kotlin", "python", "android", "algorithm", "leetcode", "debug", "dastur", "kod", "кодил", "проект").any { l.contains(it) } ->
                ActivityCategories.CODING
            listOf("gym", "workout", "work out", "worked out", "run", "running", "walk", "fitness", "exercise", "swim", "zal", "mashq", "sport", "yugur", "зал", "трениров").any { l.contains(it) } ->
                ActivityCategories.GYM
            listOf("scroll", "tiktok", "reels", "shorts", "wasted", "procrastinat", "instagram", "bekor", "chalg'i", "залипал").any { l.contains(it) } ->
                ActivityCategories.WASTED
            listOf("movie", "youtube", "game", "gaming", "netflix", "kino", "o'yin", "фильм", "игр").any { l.contains(it) } ->
                ActivityCategories.ENTERTAINMENT
            listOf("rest", "nap", "lunch", "dinner", "friends", "family", "coffee", "dam", "ovqat", "do'st", "отдых", "обед").any { l.contains(it) } ->
                ActivityCategories.REST
            else -> ActivityCategories.HABITS
        }
    }
}
