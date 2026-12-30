package com.daylens.ai

import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.data.local.AppUsageSnapshotEntity
import com.daylens.ai.data.local.HealthSnapshotEntity
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AppCategory
import com.daylens.ai.domain.model.PlanPriority
import com.daylens.ai.domain.model.PlanStatus
import com.daylens.ai.domain.model.RubricWeights
import com.daylens.ai.domain.scoring.DailyScoreCalculator
import com.daylens.ai.domain.scoring.DailyScoreInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DailyScoreCalculatorTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private val testDate: LocalDate = LocalDate.of(2026, 12, 30)

    private fun epochUtc(hour: Int, minute: Int): Long =
        testDate.atTime(hour, minute).atZone(utc).toInstant().toEpochMilli()

    @Test
    fun perfectDay_scores100AcrossAllFivePillars() {
        val plans = listOf(
            PlanItemEntity(
                id = 1L,
                date = testDate.toString(),
                title = "Algorithms Deep Work",
                startTimeMs = epochUtc(9, 0),
                endTimeMs = epochUtc(11, 0),
                durationMinutes = 120,
                priority = PlanPriority.HIGH.name,
                category = ActivityCategories.STUDY,
                status = PlanStatus.DONE.name
            ),
            PlanItemEntity(
                id = 2L,
                date = testDate.toString(),
                title = "Kotlin Architecture",
                startTimeMs = epochUtc(13, 0),
                endTimeMs = epochUtc(15, 0),
                durationMinutes = 120,
                priority = PlanPriority.MEDIUM.name,
                category = ActivityCategories.CODING,
                status = PlanStatus.DONE.name
            )
        )

        val logs = listOf(
            ActivityLogEntity(
                id = 1L,
                date = testDate.toString(),
                title = "Algorithms Deep Work",
                startTimeMs = epochUtc(9, 0),
                endTimeMs = epochUtc(11, 0),
                durationMinutes = 120,
                category = ActivityCategories.STUDY
            ),
            ActivityLogEntity(
                id = 2L,
                date = testDate.toString(),
                title = "Kotlin Architecture",
                startTimeMs = epochUtc(13, 0),
                endTimeMs = epochUtc(15, 0),
                durationMinutes = 120,
                category = ActivityCategories.CODING
            ),
            ActivityLogEntity(
                id = 3L,
                date = testDate.toString(),
                title = "Gym Session",
                startTimeMs = epochUtc(17, 30),
                endTimeMs = epochUtc(18, 15),
                durationMinutes = 45,
                category = ActivityCategories.GYM
            )
        )

        val appUsage = listOf(
            AppUsageSnapshotEntity(
                date = testDate.toString(),
                packageName = "com.jetbrains.idea",
                appLabel = "IntelliJ",
                category = AppCategory.PRODUCTIVE.name,
                totalForegroundMs = 100L * 60_000L,
                lateNightMs = 0L
            ),
            AppUsageSnapshotEntity(
                date = testDate.toString(),
                packageName = "com.social.app",
                appLabel = "Social",
                category = AppCategory.DISTRACTING.name,
                totalForegroundMs = 20L * 60_000L,
                lateNightMs = 0L
            )
        )

        val health = HealthSnapshotEntity(
            date = testDate.toString(),
            steps = 9500,
            sleepMinutes = 460,
            workoutMinutes = 45
        )

        val result = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = plans,
                activityLogs = logs,
                appUsage = appUsage,
                health = health
            )
        )

        assertEquals(100, result.totalScore)
        assertEquals(30.0f, result.planScore, 0.01f)
        assertEquals(25.0f, result.deepWorkScore, 0.01f)
        assertEquals(15.0f, result.digitalDisciplineScore, 0.01f)
        assertEquals(15.0f, result.healthScore, 0.01f)
        assertEquals(15.0f, result.consistencyScore, 0.01f)
        assertEquals(1.0f, result.planCompletionRate, 0.01f)
    }

    @Test
    fun emptyDay_andZeroGoalInputs_doNotDivideByZero_andZeroScoreDayReturns0() {
        // Empty day with default weights: 0 plan/deepWork/health/consistency, full digital discipline (0 screen/lateNight)
        val emptyResult = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = emptyList(),
                activityLogs = emptyList(),
                appUsage = emptyList(),
                health = null
            )
        )
        assertEquals(0.0f, emptyResult.planScore, 0.01f)
        assertEquals(0.0f, emptyResult.deepWorkScore, 0.01f)
        assertEquals(15.0f, emptyResult.digitalDisciplineScore, 0.01f)
        assertEquals(0.0f, emptyResult.healthScore, 0.01f)
        assertEquals(0.0f, emptyResult.consistencyScore, 0.01f)
        assertEquals(0.0f, emptyResult.planCompletionRate, 0.01f)
        assertEquals(15, emptyResult.totalScore)

        // Zeroed goal/limit inputs must coerce safely without ArithmeticException
        val zeroGoalResult = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = emptyList(),
                activityLogs = emptyList(),
                appUsage = emptyList(),
                health = HealthSnapshotEntity(date = testDate.toString(), steps = 0, sleepMinutes = 0, workoutMinutes = 0),
                stepGoal = 0,
                deepWorkGoalMinutes = 0,
                sleepGoalMinutes = 0,
                distractingLimitMinutes = 0,
                totalScreenLimitMinutes = 0
            )
        )
        assertEquals(15, zeroGoalResult.totalScore)

        // Zero-score day: no plans, no productive logs, no health, heavy distracting + late-night usage
        val zeroScoreDay = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = emptyList(),
                activityLogs = emptyList(),
                appUsage = listOf(
                    AppUsageSnapshotEntity(
                        date = testDate.toString(),
                        packageName = "com.video.short",
                        appLabel = "ShortVideo",
                        category = AppCategory.DISTRACTING.name,
                        totalForegroundMs = 300L * 60_000L,
                        lateNightMs = 90L * 60_000L
                    )
                ),
                health = null
            )
        )
        assertEquals(0.0f, zeroScoreDay.digitalDisciplineScore, 0.01f)
        assertEquals(0, zeroScoreDay.totalScore)
    }

    @Test
    fun customRubricWeights_thatDoNotSumTo100_normalizeProperlyTo100() {
        // Double weights (sum = 200) normalize cleanly to (30, 25, 15, 15, 15)
        val doubled = RubricWeights(60, 50, 30, 30, 30).normalized()
        assertEquals(100, doubled.total)
        assertEquals(RubricWeights(30, 25, 15, 15, 15), doubled)

        // Arbitrary weights (sum = 70) normalize to total == 100
        val customWeights = RubricWeights(
            planCompletionPts = 20,
            deepWorkPts = 20,
            digitalDisciplinePts = 10,
            healthPts = 10,
            consistencyPts = 10
        )
        val normalized = customWeights.normalized()
        assertEquals(100, normalized.total)

        // Invalid <= 0 total falls back to default 100-point rubric
        assertEquals(RubricWeights(), RubricWeights(0, 0, 0, 0, 0).normalized())

        // Perfect day scored with non-100 custom weights still achieves 100 total
        val result = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = listOf(
                    PlanItemEntity(
                        id = 1L,
                        date = testDate.toString(),
                        title = "Study",
                        startTimeMs = epochUtc(9, 0),
                        endTimeMs = epochUtc(11, 0),
                        durationMinutes = 120,
                        priority = PlanPriority.HIGH.name,
                        category = ActivityCategories.STUDY,
                        status = PlanStatus.DONE.name
                    )
                ),
                activityLogs = listOf(
                    ActivityLogEntity(1L, testDate.toString(), "S1", epochUtc(9, 0), epochUtc(11, 0), 120, ActivityCategories.STUDY),
                    ActivityLogEntity(2L, testDate.toString(), "S2", epochUtc(11, 30), epochUtc(13, 30), 120, ActivityCategories.CODING),
                    ActivityLogEntity(3L, testDate.toString(), "Gym", epochUtc(17, 0), epochUtc(17, 40), 40, ActivityCategories.GYM)
                ),
                appUsage = emptyList(),
                health = HealthSnapshotEntity(date = testDate.toString(), steps = 10_000, sleepMinutes = 480, workoutMinutes = 40),
                weights = customWeights
            )
        )
        assertEquals(100, result.weights.total)
        assertEquals(100, result.totalScore)
    }

    @Test
    fun digitalDiscipline_appliesDistractingAndLateNightPenalties() {
        fun scoreUsage(distractingMin: Int, totalScreenMin: Int, lateNightMin: Int): Float {
            val neutralMin = (totalScreenMin - distractingMin).coerceAtLeast(0)
            val usage = listOf(
                AppUsageSnapshotEntity(
                    date = testDate.toString(),
                    packageName = "com.distract",
                    appLabel = "Distract",
                    category = AppCategory.DISTRACTING.name,
                    totalForegroundMs = distractingMin * 60_000L,
                    lateNightMs = lateNightMin * 60_000L
                ),
                AppUsageSnapshotEntity(
                    date = testDate.toString(),
                    packageName = "com.neutral",
                    appLabel = "Neutral",
                    category = AppCategory.NEUTRAL.name,
                    totalForegroundMs = neutralMin * 60_000L,
                    lateNightMs = 0L
                )
            )
            return DailyScoreCalculator.calculate(
                DailyScoreInput(
                    planItems = emptyList(),
                    activityLogs = emptyList(),
                    appUsage = usage,
                    health = null,
                    distractingLimitMinutes = 90,
                    totalScreenLimitMinutes = 300
                )
            ).digitalDisciplineScore
        }

        // Within limits and <= 10m late-night grace window -> full 15.0 pts
        assertEquals(15.0f, scoreUsage(distractingMin = 90, totalScreenMin = 300, lateNightMin = 10), 0.01f)

        // Late-night usage > 10m (42m) deducts part of the 35% late-night component
        val moderateLate = scoreUsage(distractingMin = 30, totalScreenMin = 120, lateNightMin = 42)
        assertTrue("Expected moderate late-night penalty < 15.0, was $moderateLate", moderateLate < 15.0f)
        assertTrue("Expected moderate late-night score > 9.8, was $moderateLate", moderateLate > 9.8f)

        // Late-night >= 75m zeroes the 35% late-night component, leaving 65% * 15 = 9.75 -> 9.8
        val severeLate = scoreUsage(distractingMin = 30, totalScreenMin = 120, lateNightMin = 75)
        assertEquals(9.8f, severeLate, 0.01f)

        // Distracting screen time exceeds 90m limit (180m -> overRatio = 90 / 135 = 2/3)
        // budget = (1/3) * 0.65 = 0.2167, late = 0.35 -> total = 0.5667 * 15 = 8.5
        val overDistracting = scoreUsage(distractingMin = 180, totalScreenMin = 180, lateNightMin = 0)
        assertEquals(8.5f, overDistracting, 0.01f)

        // Extreme distracting + excessive total screen + >= 75m late-night -> 0.0 pts
        val maxedPenalty = scoreUsage(distractingMin = 300, totalScreenMin = 900, lateNightMin = 80)
        assertEquals(0.0f, maxedPenalty, 0.01f)
    }

    @Test
    fun priorityWeightedPlanCompletion_andUnplannedProductiveFallbackCap() {
        val highDoneLowSkipped = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = listOf(
                    PlanItemEntity(
                        id = 1L,
                        date = testDate.toString(),
                        title = "High Priority Task",
                        startTimeMs = epochUtc(9, 0),
                        endTimeMs = epochUtc(10, 0),
                        durationMinutes = 60,
                        priority = PlanPriority.HIGH.name,
                        status = PlanStatus.DONE.name
                    ),
                    PlanItemEntity(
                        id = 2L,
                        date = testDate.toString(),
                        title = "Low Priority Task",
                        startTimeMs = epochUtc(11, 0),
                        endTimeMs = epochUtc(12, 0),
                        durationMinutes = 60,
                        priority = PlanPriority.LOW.name,
                        status = PlanStatus.SKIPPED.name
                    )
                ),
                activityLogs = emptyList(),
                appUsage = emptyList(),
                health = null
            )
        )

        val lowDoneHighSkipped = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = listOf(
                    PlanItemEntity(
                        id = 1L,
                        date = testDate.toString(),
                        title = "High Priority Task",
                        startTimeMs = epochUtc(9, 0),
                        endTimeMs = epochUtc(10, 0),
                        durationMinutes = 60,
                        priority = PlanPriority.HIGH.name,
                        status = PlanStatus.SKIPPED.name
                    ),
                    PlanItemEntity(
                        id = 2L,
                        date = testDate.toString(),
                        title = "Low Priority Task",
                        startTimeMs = epochUtc(11, 0),
                        endTimeMs = epochUtc(12, 0),
                        durationMinutes = 60,
                        priority = PlanPriority.LOW.name,
                        status = PlanStatus.DONE.name
                    )
                ),
                activityLogs = emptyList(),
                appUsage = emptyList(),
                health = null
            )
        )

        // HIGH (1.5 * 60 = 90) vs LOW (0.7 * 60 = 42), total weight = 132
        assertEquals(0.68f, highDoneLowSkipped.planCompletionRate, 0.01f)
        assertEquals(20.5f, highDoneLowSkipped.planScore, 0.01f)
        assertEquals(0.32f, lowDoneHighSkipped.planCompletionRate, 0.01f)
        assertEquals(9.5f, lowDoneHighSkipped.planScore, 0.01f)
        assertTrue(highDoneLowSkipped.planScore > lowDoneHighSkipped.planScore)

        // Unplanned productive fallback: no plan items, massive productive deep work (600m vs 240m goal)
        // Must be capped at 35% of planCompletionPts (0.35 * 30 = 10.5 pts)
        val unplannedFallback = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = emptyList(),
                activityLogs = listOf(
                    ActivityLogEntity(
                        id = 10L,
                        date = testDate.toString(),
                        title = "Marathon Coding",
                        startTimeMs = epochUtc(8, 0),
                        endTimeMs = epochUtc(18, 0),
                        durationMinutes = 600,
                        category = ActivityCategories.CODING
                    )
                ),
                appUsage = emptyList(),
                health = null,
                deepWorkGoalMinutes = 240
            )
        )
        assertEquals(0.0f, unplannedFallback.planCompletionRate, 0.01f)
        assertEquals(10.5f, unplannedFallback.planScore, 0.01f)
    }
}
