package com.daylens.ai.domain.scoring

import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.data.local.AppUsageSnapshotEntity
import com.daylens.ai.data.local.HealthSnapshotEntity
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AppCategory
import com.daylens.ai.domain.model.PlanPriority
import com.daylens.ai.domain.model.PlanStatus
import com.daylens.ai.domain.model.RubricWeights
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Serializable
data class ScoreBreakdown(
    val totalScore: Int,
    val planScore: Float,
    val deepWorkScore: Float,
    val digitalDisciplineScore: Float,
    val healthScore: Float,
    val consistencyScore: Float,
    val weights: RubricWeights,
    val effectiveProductiveMinutes: Int,
    val effectiveDistractingMinutes: Int,
    val lateNightMinutes: Int,
    val effectiveWorkoutMinutes: Int,
    val planCompletionRate: Float
)

data class DailyScoreInput(
    val planItems: List<PlanItemEntity>,
    val activityLogs: List<ActivityLogEntity>,
    val appUsage: List<AppUsageSnapshotEntity>,
    val health: HealthSnapshotEntity?,
    val weights: RubricWeights = RubricWeights(),
    val stepGoal: Int = 8000,
    val deepWorkGoalMinutes: Int = 240,
    val sleepGoalMinutes: Int = 450,
    val distractingLimitMinutes: Int = 90,
    val totalScreenLimitMinutes: Int = 300
)

/**
 * Deterministic 100-point rubric computed strictly in Kotlin (never hallucinated by an LLM).
 */
object DailyScoreCalculator {

    fun calculate(input: DailyScoreInput): ScoreBreakdown {
        val w = input.weights.normalized()

        // 1. Productive & Wasted minutes from manual/voice logs + UsageStats
        val productiveLogMin = input.activityLogs
            .filter { ActivityCategories.isProductiveDeepWork(it.category) }
            .sumOf { it.durationMinutes.coerceAtLeast(0) }

        val gymLogMin = input.activityLogs
            .filter { it.category.equals(ActivityCategories.GYM, ignoreCase = true) || it.category.lowercase().contains("gym") }
            .sumOf { it.durationMinutes.coerceAtLeast(0) }

        val wastedLogMin = input.activityLogs
            .filter { ActivityCategories.isWastedOrDistracting(it.category) }
            .sumOf { it.durationMinutes.coerceAtLeast(0) }

        val totalLoggedMin = input.activityLogs.sumOf { it.durationMinutes.coerceAtLeast(0) }

        val productiveScreenMin = (input.appUsage
            .filter { AppCategory.fromString(it.category) == AppCategory.PRODUCTIVE }
            .sumOf { it.totalForegroundMs } / 60_000L).toInt()

        val distractingScreenMin = (input.appUsage
            .filter { AppCategory.fromString(it.category) == AppCategory.DISTRACTING }
            .sumOf { it.totalForegroundMs } / 60_000L).toInt()

        val totalScreenMin = (input.appUsage.sumOf { it.totalForegroundMs } / 60_000L).toInt()
        val lateNightMin = (input.appUsage.sumOf { it.lateNightMs } / 60_000L).toInt()

        val effectiveProductiveMin = max(productiveLogMin, productiveScreenMin)
        val effectiveDistractingMin = max(distractingScreenMin, wastedLogMin)

        // 1) Plan Completion (default 30 pts)
        val (planRatio, planScore) = computePlanScore(
            planItems = input.planItems,
            activityLogs = input.activityLogs,
            effectiveProductiveMin = effectiveProductiveMin,
            deepWorkGoalMinutes = input.deepWorkGoalMinutes,
            maxPts = w.planCompletionPts
        )

        // 2) Productive / Deep Work Hours (default 25 pts)
        val deepGoal = input.deepWorkGoalMinutes.coerceAtLeast(30)
        val deepRatio = (effectiveProductiveMin.toDouble() / deepGoal).coerceIn(0.0, 1.0)
        val deepWorkScore = (deepRatio * w.deepWorkPts).toFloat()

        // 3) Digital Discipline (default 15 pts)
        val digitalDisciplineScore = computeDigitalDisciplineScore(
            distractingMin = effectiveDistractingMin,
            distractingLimitMin = input.distractingLimitMinutes.coerceAtLeast(15),
            totalScreenMin = totalScreenMin,
            totalScreenLimitMin = input.totalScreenLimitMinutes.coerceAtLeast(30),
            lateNightMin = lateNightMin,
            maxPts = w.digitalDisciplinePts
        )

        // 4) Health (default 15 pts)
        val hcWorkoutMin = input.health?.workoutMinutes ?: 0
        val effectiveWorkoutMin = max(hcWorkoutMin, gymLogMin)
        val healthScore = computeHealthScore(
            steps = input.health?.steps ?: 0,
            stepGoal = input.stepGoal.coerceAtLeast(1000),
            sleepMinutes = input.health?.sleepMinutes ?: 0,
            sleepGoalMinutes = input.sleepGoalMinutes.coerceAtLeast(240),
            workoutMinutes = effectiveWorkoutMin,
            maxPts = w.healthPts
        )

        // 5) Consistency & Check-in Logging (default 15 pts)
        val consistencyScore = computeConsistencyScore(
            checkInCount = input.activityLogs.size,
            totalLoggedMinutes = totalLoggedMin,
            hasPlan = input.planItems.isNotEmpty(),
            maxPts = w.consistencyPts
        )

        val rawSum = planScore + deepWorkScore + digitalDisciplineScore + healthScore + consistencyScore
        val total = rawSum.roundToInt().coerceIn(0, 100)

        return ScoreBreakdown(
            totalScore = total,
            planScore = round1(planScore),
            deepWorkScore = round1(deepWorkScore),
            digitalDisciplineScore = round1(digitalDisciplineScore),
            healthScore = round1(healthScore),
            consistencyScore = round1(consistencyScore),
            weights = w,
            effectiveProductiveMinutes = effectiveProductiveMin,
            effectiveDistractingMinutes = effectiveDistractingMin,
            lateNightMinutes = lateNightMin,
            effectiveWorkoutMinutes = effectiveWorkoutMin,
            planCompletionRate = round2(planRatio)
        )
    }

    private fun computePlanScore(
        planItems: List<PlanItemEntity>,
        activityLogs: List<ActivityLogEntity>,
        effectiveProductiveMin: Int,
        deepWorkGoalMinutes: Int,
        maxPts: Int
    ): Pair<Float, Float> {
        if (maxPts <= 0) return 0f to 0f
        if (planItems.isEmpty()) {
            // Partial credit (up to 35% of plan rubric) if user worked productively without setting a plan
            val fallbackRatio = (effectiveProductiveMin.toDouble() / deepWorkGoalMinutes.coerceAtLeast(30))
                .coerceIn(0.0, 1.0) * 0.35
            return 0f to (fallbackRatio * maxPts).toFloat()
        }

        var totalWeight = 0.0
        var earnedWeight = 0.0

        for (item in planItems) {
            val priorityMult = when (PlanPriority.fromString(item.priority)) {
                PlanPriority.HIGH -> 1.5
                PlanPriority.MEDIUM -> 1.0
                PlanPriority.LOW -> 0.7
            }
            val durationWeight = item.durationMinutes.coerceIn(15, 240).toDouble()
            val w = priorityMult * durationWeight
            totalWeight += w

            when (PlanStatus.fromString(item.status)) {
                PlanStatus.DONE -> earnedWeight += w
                PlanStatus.SKIPPED -> earnedWeight += 0.0
                PlanStatus.PENDING, PlanStatus.SNOOZED -> {
                    val overlappedLog = activityLogs.any { log ->
                        overlapsMinutes(item.startTimeMs, item.endTimeMs, log.startTimeMs, log.endTimeMs) >= 15 &&
                            log.category.equals(item.category, ignoreCase = true)
                    }
                    if (overlappedLog) {
                        earnedWeight += w * 0.5
                    }
                }
            }
        }

        val ratio = if (totalWeight > 0.0) (earnedWeight / totalWeight).coerceIn(0.0, 1.0) else 0.0
        return ratio.toFloat() to (ratio * maxPts).toFloat()
    }

    private fun computeDigitalDisciplineScore(
        distractingMin: Int,
        distractingLimitMin: Int,
        totalScreenMin: Int,
        totalScreenLimitMin: Int,
        lateNightMin: Int,
        maxPts: Int
    ): Float {
        if (maxPts <= 0) return 0f

        // 65% Distracting & total screen budget
        val distractingFactor = if (distractingMin <= distractingLimitMin) {
            1.0
        } else {
            val overRatio = (distractingMin - distractingLimitMin).toDouble() / (distractingLimitMin * 1.5)
            (1.0 - overRatio).coerceIn(0.0, 1.0)
        }

        val totalScreenPenalty = if (totalScreenMin <= totalScreenLimitMin) {
            0.0
        } else {
            val excessRatio = (totalScreenMin - totalScreenLimitMin).toDouble() / (totalScreenLimitMin * 2.0)
            (excessRatio * 0.35).coerceIn(0.0, 0.35)
        }

        val budgetComponent = (distractingFactor - totalScreenPenalty).coerceIn(0.0, 1.0) * 0.65

        // 35% Late-night sleep window discipline (10m grace, 0 pts at 75m+)
        val lateNightFactor = when {
            lateNightMin <= 10 -> 1.0
            lateNightMin >= 75 -> 0.0
            else -> 1.0 - ((lateNightMin - 10).toDouble() / 65.0)
        }
        val lateComponent = lateNightFactor * 0.35

        return ((budgetComponent + lateComponent).coerceIn(0.0, 1.0) * maxPts).toFloat()
    }

    private fun computeHealthScore(
        steps: Int,
        stepGoal: Int,
        sleepMinutes: Int,
        sleepGoalMinutes: Int,
        workoutMinutes: Int,
        maxPts: Int
    ): Float {
        if (maxPts <= 0) return 0f
        val stepsRatio = (steps.toDouble() / stepGoal).coerceIn(0.0, 1.0)
        val sleepRatio = when {
            sleepMinutes <= 0 -> 0.0
            sleepMinutes > 660 -> 0.85 // >11h oversleep mild cap
            else -> (sleepMinutes.toDouble() / sleepGoalMinutes).coerceIn(0.0, 1.0)
        }
        val workoutRatio = (workoutMinutes.toDouble() / 30.0).coerceIn(0.0, 1.0)

        val combined = (stepsRatio * 0.45) + (sleepRatio * 0.35) + (workoutRatio * 0.20)
        return (combined.coerceIn(0.0, 1.0) * maxPts).toFloat()
    }

    private fun computeConsistencyScore(
        checkInCount: Int,
        totalLoggedMinutes: Int,
        hasPlan: Boolean,
        maxPts: Int
    ): Float {
        if (maxPts <= 0) return 0f
        val checkInRatio = when {
            checkInCount >= 3 -> 1.0
            checkInCount == 2 -> 0.75
            checkInCount == 1 -> 0.45
            else -> 0.0
        }
        val durationCoverage = (totalLoggedMinutes.toDouble() / 180.0).coerceIn(0.0, 1.0)
        val planPresence = if (hasPlan) 1.0 else 0.0

        val combined = (checkInRatio * 0.45) + (durationCoverage * 0.30) + (planPresence * 0.25)
        return (combined.coerceIn(0.0, 1.0) * maxPts).toFloat()
    }

    private fun overlapsMinutes(s1: Long, e1: Long, s2: Long, e2: Long): Int {
        val overlapStart = max(s1, s2)
        val overlapEnd = min(e1, e2)
        return if (overlapEnd > overlapStart) ((overlapEnd - overlapStart) / 60_000L).toInt() else 0
    }

    private fun round1(v: Float): Float = (v * 10f).roundToInt() / 10f
    private fun round2(v: Float): Float = (v * 100f).roundToInt() / 100f
}
