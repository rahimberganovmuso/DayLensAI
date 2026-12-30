package com.daylens.ai

import com.daylens.ai.data.ai.AiJsonParser
import com.daylens.ai.data.ai.AiParsedTaskJson
import com.daylens.ai.data.ai.PlanCritiquePayload
import com.daylens.ai.domain.logging.NaturalLanguageActivityParser
import com.daylens.ai.domain.model.ActivityCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AiJsonParserAndFallbackTest {

    @Test
    fun extractJsonObject_stripsMarkdownFencesSurroundingProseAndTrailingCommas() {
        val rawLlmResponse = """
            Sure! Here is your structured critique for tomorrow's schedule:

            ```json
            {
              "targetDate": "2026-12-30",
              "isPlanRealistic": false,
              "critiqueSummary": "Heavy study block lacks a midday recovery break.",
              "flags": {
                "missingBreaksWarning": "Add 20m rest after Operating Systems.",
              },
              "parsedOriginalPlan": [
                {
                  "title": "Study Operating Systems",
                  "startTime": "09:00",
                  "endTime": "12:00",
                  "durationMinutes": 180,
                  "priority": "HIGH",
                  "category": "Study/University",
                },
              ],
              "suggestedRevisedPlan": [
                {
                  "title": "Study Operating Systems",
                  "startTime": "09:00",
                  "endTime": "11:30",
                  "durationMinutes": 150,
                  "priority": "HIGH",
                  "category": "Study/University"
                },
              ],
            }
            ```

            Let me know if you want to apply this schedule!
        """.trimIndent()

        val extracted = AiJsonParser.extractJsonObject(rawLlmResponse)
        assertNotNull(extracted)
        assertFalse(extracted!!.contains("```"))
        assertFalse(extracted.contains("Sure!"))

        val decoded = AiJsonParser.decodeStrictOrError(rawLlmResponse, PlanCritiquePayload.serializer())
        assertTrue("Expected successful decode, got: ${decoded.exceptionOrNull()}", decoded.isSuccess)

        val payload = decoded.getOrThrow().validated()
        assertEquals("2026-12-30", payload.targetDate)
        assertFalse(payload.isPlanRealistic)
        assertEquals(1, payload.flags.allWarnings().size)
        assertEquals(1, payload.parsedOriginalPlan.size)
        assertEquals(150, payload.suggestedRevisedPlan.first().durationMinutes)
    }

    @Test
    fun extractJsonObject_handlesBracesInsideStringsWithoutCodeFences() {
        val raw = """
            Analysis complete:
            {
              "targetDate": "2026-12-30",
              "isPlanRealistic": true,
              "critiqueSummary": "Use {pomodoro} intervals for focus.",
              "parsedOriginalPlan": [
                {
                  "title": "Deep {Work} Session",
                  "startTime": "14:00",
                  "endTime": "16:00",
                  "priority": "HIGH",
                  "category": "Coding/Projects"
                }
              ],
              "suggestedRevisedPlan": []
            }
            End of response.
        """.trimIndent()

        val payload = AiJsonParser.parsePlanCritiqueOrFallback(raw) {
            error("Fallback should not be called for valid JSON with string braces")
        }

        assertEquals("Deep {Work} Session", payload.parsedOriginalPlan.first().title)
        // validated() populates suggestedRevisedPlan from parsedOriginalPlan when suggested is empty
        assertEquals(1, payload.suggestedRevisedPlan.size)
    }

    @Test
    fun parsePlanCritiqueOrFallback_safelyFallsBackOnMalformedTruncatedOrNonJsonOutputs() {
        val fallback = PlanCritiquePayload(
            targetDate = "2026-12-30",
            isPlanRealistic = true,
            critiqueSummary = "Offline fallback critique",
            parsedOriginalPlan = listOf(
                AiParsedTaskJson(
                    title = "Fallback Task",
                    startTime = "09:00",
                    endTime = "10:00"
                )
            ),
            suggestedRevisedPlan = listOf(
                AiParsedTaskJson(
                    title = "Fallback Task",
                    startTime = "09:00",
                    endTime = "10:00"
                )
            )
        )

        val badOutputs = listOf(
            "",
            "   \n  ",
            "Sorry, I am unable to generate a schedule right now.",
            """{"targetDate": "2026-12-30", "isPlanRealistic": true, "parsedOriginalPlan": [""",
            """{"targetDate": "2026-12-30", "isPlanRealistic": "not_a_boolean", "parsedOriginalPlan": "invalid"}""",
            """{"targetDate": "2026-12-30", "isPlanRealistic": true, "critiqueSummary": "Empty", "parsedOriginalPlan": [], "suggestedRevisedPlan": []}"""
        )

        for (bad in badOutputs) {
            val result = AiJsonParser.parsePlanCritiqueOrFallback(bad) { fallback }
            assertEquals("Failed fallback for input: $bad", fallback, result)
        }
    }

    @Test
    fun naturalLanguageParser_parsesMultiClausePromptIntoTwoSequentialTimedItems() {
        val prompt = "From 14:00 to 16:00 I studied Operating Systems, then worked out 1 hour at the gym"
        val drafts = NaturalLanguageActivityParser.parseOffline(
            rawInput = prompt,
            defaultNow = LocalTime.of(18, 0)
        )

        assertEquals(2, drafts.size)

        val first = drafts[0]
        assertEquals("14:00", first.startTime)
        assertEquals("16:00", first.endTime)
        assertEquals(ActivityCategories.STUDY, first.category)
        assertTrue(first.title.contains("Operating Systems", ignoreCase = true))

        val second = drafts[1]
        assertEquals("16:00", second.startTime)
        assertEquals("17:00", second.endTime)
        assertEquals(ActivityCategories.GYM, second.category)
        assertTrue(second.title.contains("gym", ignoreCase = true))

        // Verify UTC entity conversion preserves exact durations
        val utc = ZoneId.of("UTC")
        val date = LocalDate.of(2026, 12, 30)
        val entities = drafts.map { it.toEntity(date = date, source = "VOICE", zone = utc) }
        assertEquals(120, entities[0].durationMinutes)
        assertEquals(60, entities[1].durationMinutes)
        assertEquals(entities[0].endTimeMs, entities[1].startTimeMs)
    }

    @Test
    fun naturalLanguageParser_singleDurationClauseAnchorsToDefaultNow() {
        val drafts = NaturalLanguageActivityParser.parseOffline(
            rawInput = "Coded Android Kotlin parser for 90 minutes",
            defaultNow = LocalTime.of(18, 0)
        )

        assertEquals(1, drafts.size)
        assertEquals("16:30", drafts[0].startTime)
        assertEquals("18:00", drafts[0].endTime)
        assertEquals(ActivityCategories.CODING, drafts[0].category)
    }
}
