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
    // Legacy field names kept for DB/report compatibility:
    // planScore = Productivity pillar points, healthScore = Health pillar points.
    val planScore: Float,
    val deepWorkScore: Float = 0f,
    val digitalDisciplineScore: Float = 0f,
    val healthScore: Float,
    val consistencyScore: Float = 0f,
    val weights: RubricWeights,
    val effectiveProductiveMinutes: Int,
    val effectiveDistractingMinutes: Int,
    val lateNightMinutes: Int,
    val effectiveWorkoutMinutes: Int,
    val planCompletionRate: Float,
    val usedAiEveningJudgment: Boolean = false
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
    val totalScreenLimitMinutes: Int = 300,
    // AI evening check-in judgment (0..100). -1 / null means not judged yet.
    val aiProductivityScore: Float? = null,
    val aiHealthScore: Float? = null,
    val aiExerciseMinutes: Int = 0
)

/**
 * Two-pillar 100-point rubric:
 *  1) HEALTH       — steps/walking, exercise/workout, sleep, screen-time discipline
 *                    (AI-judged from the user's evening check-in, deterministic fallback otherwise)
 *  2) PRODUCTIVITY — how the day was spent, judged by AI from the evening check-in text
 *                    (plan completion + productive minutes fallback before check-in)
 */
object DailyScoreCalculator {

    fun calculate(input: DailyScoreInput): ScoreBreakdown {
        val w = input.weights.normalized()

        val productiveLogMin = input.activityLogs
            .filter { ActivityCategories.isProductiveDeepWork(it.category) }
            .sumOf { it.durationMinutes.coerceAtLeast(0) }

        val gymLogMin = input.activityLogs
            .filter { it.category.equals(ActivityCategories.GYM, ignoreCase = true) || it.category.lowercase().contains("gym") }
            .sumOf { it.durationMinutes.coerceAtLeast(0) }

        val wastedLogMin = input.activityLogs
            .filter { ActivityCategories.isWastedOrDistracting(it.category) }
            .sumOf { it.durationMinutes.coerceAtLeast(0) }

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

        val hcWorkoutMin = input.health?.workoutMinutes ?: 0
        val effectiveWorkoutMin = max(hcWorkoutMin, gymLogMin) + input.aiExerciseMinutes.coerceAtLeast(0)

        // 1) PRODUCTIVITY pillar (AI-judged from evening text, fallback = plan + productive time)
        val (planRatio, _) = computePlanScore(
            planItems = input.planItems,
            activityLogs = input.activityLogs,
            effectiveProductiveMin = effectiveProductiveMin,
            deepWorkGoalMinutes = input.deepWorkGoalMinutes,
            maxPts = 100
        )
        val deepRatio = (effectiveProductiveMin.toDouble() / input.deepWorkGoalMinutes.coerceAtLeast(30))
            .coerceIn(0.0, 1.0)
        val productivityRatio = input.aiProductivityScore
            ?.takeIf { it >= 0f }
            ?.let { (it / 100f).coerceIn(0f, 1f) }
            ?: ((planRatio * 0.4) + (deepRatio * 0.6)).toFloat().coerceIn(0f, 1f)
        val productivityScore = productivityRatio * w.productivityPts

        // 2) HEALTH pillar (walking/steps, exercise, sleep, screen time)
        val trackedHealthRatio = computeTrackedHealthRatio(
            steps = input.health?.steps ?: 0,
            stepGoal = input.stepGoal.coerceAtLeast(1000),
            sleepMinutes = input.health?.sleepMinutes ?: 0,
            sleepGoalMinutes = input.sleepGoalMinutes.coerceAtLeast(240),
            workoutMinutes = effectiveWorkoutMin,
            distractingMin = effectiveDistractingMin,
            distractingLimitMin = input.distractingLimitMinutes.coerceAtLeast(15),
            totalScreenMin = totalScreenMin,
            totalScreenLimitMin = input.totalScreenLimitMinutes.coerceAtLeast(30),
            lateNightMin = lateNightMin
        )
        val healthRatio = input.aiHealthScore
            ?.takeIf { it >= 0f }
            ?.let { (it / 100f).coerceIn(0f, 1f) }
            ?: trackedHealthRatio
        val healthScore = healthRatio * w.healthPts

        val total = (productivityScore + healthScore).roundToInt().coerceIn(0, 100)
        val usedAi = (input.aiProductivityScore ?: -1f) >= 0f || (input.aiHealthScore ?: -1f) >= 0f

        return ScoreBreakdown(
            totalScore = total,
            planScore = round1(productivityScore),
            deepWorkScore = 0f,
            digitalDisciplineScore = 0f,
            healthScore = round1(healthScore),
            consistencyScore = 0f,
            weights = w,
            effectiveProductiveMinutes = effectiveProductiveMin,
            effectiveDistractingMinutes = effectiveDistractingMin,
            lateNightMinutes = lateNightMin,
            effectiveWorkoutMinutes = effectiveWorkoutMin,
            planCompletionRate = round2(planRatio),
            usedAiEveningJudgment = usedAi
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

    private fun computeTrackedHealthRatio(
        steps: Int,
        stepGoal: Int,
        sleepMinutes: Int,
        sleepGoalMinutes: Int,
        workoutMinutes: Int,
        distractingMin: Int,
        distractingLimitMin: Int,
        totalScreenMin: Int,
        totalScreenLimitMin: Int,
        lateNightMin: Int
    ): Float {
        val stepsRatio = (steps.toDouble() / stepGoal).coerceIn(0.0, 1.0)
        val sleepRatio = when {
            sleepMinutes <= 0 -> 0.0
            sleepMinutes > 660 -> 0.85
            else -> (sleepMinutes.toDouble() / sleepGoalMinutes).coerceIn(0.0, 1.0)
        }
        val workoutRatio = (workoutMinutes.toDouble() / 30.0).coerceIn(0.0, 1.0)

        // Screen time discipline: distracting limit (45%), total screen limit (35%), late-night (20%)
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
        val budgetComponent = (distractingFactor - totalScreenPenalty).coerceIn(0.0, 1.0)
        val lateNightFactor = when {
            lateNightMin <= 10 -> 1.0
            lateNightMin >= 75 -> 0.0
            else -> 1.0 - ((lateNightMin - 10).toDouble() / 65.0)
        }
        val screenRatio = (budgetComponent * 0.8 + lateNightFactor * 0.2).coerceIn(0.0, 1.0)

        val combined = (stepsRatio * 0.30) + (sleepRatio * 0.25) + (workoutRatio * 0.20) + (screenRatio * 0.25)
        return combined.coerceIn(0.0, 1.0).toFloat()
    }

    private fun overlapsMinutes(s1: Long, e1: Long, s2: Long, e2: Long): Int {
        val overlapStart = max(s1, s2)
        val overlapEnd = min(e1, e2)
        return if (overlapEnd > overlapStart) ((overlapEnd - overlapStart) / 60_000L).toInt() else 0
    }

    private fun round1(v: Float): Float = (v * 10f).roundToInt() / 10f
    private fun round2(v: Float): Float = (v * 100f).roundToInt() / 100f
}
