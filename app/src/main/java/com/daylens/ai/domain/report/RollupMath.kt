package com.daylens.ai.domain.report

import com.daylens.ai.data.repository.CondensedDailyRollupJson
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Serializable
data class PeriodRollupNode(
    val periodKey: String,
    val startDate: String,
    val endDate: String,
    val daysCount: Int,
    val avgTotalScore: Int,
    val avgPlanScore: Float,
    val avgDeepWorkScore: Float,
    val avgDigitalDisciplineScore: Float,
    val avgHealthScore: Float,
    val avgConsistencyScore: Float,
    val totalPlannedTasks: Int,
    val totalCompletedTasks: Int,
    val totalSkippedTasks: Int,
    val totalProductiveMinutes: Int,
    val totalScreenMinutes: Int,
    val totalDistractingMinutes: Int,
    val totalLateNightMinutes: Int,
    val avgDailySteps: Int,
    val avgSleepMinutes: Int,
    val totalWorkoutMinutes: Int,
    val bestPeriodLabel: String,
    val bestPeriodScore: Int,
    val worstPeriodLabel: String,
    val worstPeriodScore: Int,
    val topSkippedReasons: List<String> = emptyList(),
    val sleepVsScoreCorrelation: Float = 0f,
    val distractionVsScoreCorrelation: Float = 0f,
    val stepsVsScoreCorrelation: Float = 0f
)

/**
 * Strict hierarchical roll-up math:
 * - Weekly aggregates ONLY Daily CondensedDailyRollupJson summaries (max 7)
 * - Monthly aggregates ONLY Weekly PeriodRollupNode summaries (4-5)
 * - Yearly aggregates ONLY Monthly PeriodRollupNode summaries (12)
 */
object RollupMath {

    fun aggregateDailyIntoWeekly(
        weekKey: String,
        startDate: String,
        endDate: String,
        days: List<CondensedDailyRollupJson>
    ): PeriodRollupNode {
        if (days.isEmpty()) {
            return emptyNode(weekKey, startDate, endDate)
        }
        val n = days.size
        val best = days.maxBy { it.totalScore }
        val worst = days.minBy { it.totalScore }

        val scores = days.map { it.totalScore.toDouble() }
        val sleeps = days.map { it.sleepMinutes.toDouble() }
        val distractions = days.map { it.distractingScreenMinutes.toDouble() }
        val steps = days.map { it.steps.toDouble() }

        val topReasons = days
            .filter { !it.isPrivateDay }
            .flatMap { it.skippedReasons }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(5)
            .map { it.key }

        return PeriodRollupNode(
            periodKey = weekKey,
            startDate = startDate,
            endDate = endDate,
            daysCount = n,
            avgTotalScore = days.map { it.totalScore }.average().roundToInt().coerceIn(0, 100),
            avgPlanScore = round1(days.map { it.planScore }.average().toFloat()),
            avgDeepWorkScore = round1(days.map { it.deepWorkScore }.average().toFloat()),
            avgDigitalDisciplineScore = round1(days.map { it.digitalDisciplineScore }.average().toFloat()),
            avgHealthScore = round1(days.map { it.healthScore }.average().toFloat()),
            avgConsistencyScore = round1(days.map { it.consistencyScore }.average().toFloat()),
            totalPlannedTasks = days.sumOf { it.plannedCount },
            totalCompletedTasks = days.sumOf { it.completedCount },
            totalSkippedTasks = days.sumOf { it.skippedCount },
            totalProductiveMinutes = days.sumOf { it.productiveMinutes },
            totalScreenMinutes = days.sumOf { it.totalScreenMinutes },
            totalDistractingMinutes = days.sumOf { it.distractingScreenMinutes },
            totalLateNightMinutes = days.sumOf { it.lateNightMinutes },
            avgDailySteps = days.map { it.steps }.average().roundToInt(),
            avgSleepMinutes = days.filter { it.sleepMinutes > 0 }.let { nonZero ->
                if (nonZero.isNotEmpty()) nonZero.map { it.sleepMinutes }.average().roundToInt() else 0
            },
            totalWorkoutMinutes = days.sumOf { it.workoutMinutes },
            bestPeriodLabel = best.date,
            bestPeriodScore = best.totalScore,
            worstPeriodLabel = worst.date,
            worstPeriodScore = worst.totalScore,
            topSkippedReasons = topReasons,
            sleepVsScoreCorrelation = pearsonCorrelation(sleeps, scores),
            distractionVsScoreCorrelation = pearsonCorrelation(distractions, scores),
            stepsVsScoreCorrelation = pearsonCorrelation(steps, scores)
        )
    }

    fun aggregateChildNodes(
        parentKey: String,
        startDate: String,
        endDate: String,
        children: List<PeriodRollupNode>
    ): PeriodRollupNode {
        if (children.isEmpty()) {
            return emptyNode(parentKey, startDate, endDate)
        }
        val totalDays = children.sumOf { it.daysCount.coerceAtLeast(1) }
        fun weightedAvg(selector: (PeriodRollupNode) -> Float): Float {
            val sum = children.sumOf { (selector(it) * it.daysCount.coerceAtLeast(1)).toDouble() }
            return round1((sum / totalDays).toFloat())
        }

        val best = children.maxBy { it.avgTotalScore }
        val worst = children.minBy { it.avgTotalScore }

        val childScores = children.map { it.avgTotalScore.toDouble() }
        val childSleeps = children.map { it.avgSleepMinutes.toDouble() }
        val childDist = children.map { it.totalDistractingMinutes.toDouble() / it.daysCount.coerceAtLeast(1) }
        val childSteps = children.map { it.avgDailySteps.toDouble() }

        val mergedReasons = children.flatMap { it.topSkippedReasons }
            .distinct()
            .take(6)

        return PeriodRollupNode(
            periodKey = parentKey,
            startDate = startDate,
            endDate = endDate,
            daysCount = children.sumOf { it.daysCount },
            avgTotalScore = weightedAvg { it.avgTotalScore.toFloat() }.roundToInt().coerceIn(0, 100),
            avgPlanScore = weightedAvg { it.avgPlanScore },
            avgDeepWorkScore = weightedAvg { it.avgDeepWorkScore },
            avgDigitalDisciplineScore = weightedAvg { it.avgDigitalDisciplineScore },
            avgHealthScore = weightedAvg { it.avgHealthScore },
            avgConsistencyScore = weightedAvg { it.avgConsistencyScore },
            totalPlannedTasks = children.sumOf { it.totalPlannedTasks },
            totalCompletedTasks = children.sumOf { it.totalCompletedTasks },
            totalSkippedTasks = children.sumOf { it.totalSkippedTasks },
            totalProductiveMinutes = children.sumOf { it.totalProductiveMinutes },
            totalScreenMinutes = children.sumOf { it.totalScreenMinutes },
            totalDistractingMinutes = children.sumOf { it.totalDistractingMinutes },
            totalLateNightMinutes = children.sumOf { it.totalLateNightMinutes },
            avgDailySteps = weightedAvg { it.avgDailySteps.toFloat() }.roundToInt(),
            avgSleepMinutes = children.filter { it.avgSleepMinutes > 0 }.let { nz ->
                if (nz.isNotEmpty()) nz.map { it.avgSleepMinutes }.average().roundToInt() else 0
            },
            totalWorkoutMinutes = children.sumOf { it.totalWorkoutMinutes },
            bestPeriodLabel = best.periodKey,
            bestPeriodScore = best.avgTotalScore,
            worstPeriodLabel = worst.periodKey,
            worstPeriodScore = worst.avgTotalScore,
            topSkippedReasons = mergedReasons,
            sleepVsScoreCorrelation = if (children.size >= 3) pearsonCorrelation(childSleeps, childScores)
            else round2(children.map { it.sleepVsScoreCorrelation }.average().toFloat()),
            distractionVsScoreCorrelation = if (children.size >= 3) pearsonCorrelation(childDist, childScores)
            else round2(children.map { it.distractionVsScoreCorrelation }.average().toFloat()),
            stepsVsScoreCorrelation = if (children.size >= 3) pearsonCorrelation(childSteps, childScores)
            else round2(children.map { it.stepsVsScoreCorrelation }.average().toFloat())
        )
    }

    fun pearsonCorrelation(xs: List<Double>, ys: List<Double>): Float {
        if (xs.size != ys.size || xs.size < 2) return 0f
        val meanX = xs.average()
        val meanY = ys.average()
        var num = 0.0
        var denX = 0.0
        var denY = 0.0
        for (i in xs.indices) {
            val dx = xs[i] - meanX
            val dy = ys[i] - meanY
            num += dx * dy
            denX += dx * dx
            denY += dy * dy
        }
        val denom = sqrt(denX * denY)
        if (denom <= 1e-9) return 0f
        return round2((num / denom).coerceIn(-1.0, 1.0).toFloat())
    }

    private fun emptyNode(key: String, start: String, end: String) = PeriodRollupNode(
        periodKey = key,
        startDate = start,
        endDate = end,
        daysCount = 0,
        avgTotalScore = 0,
        avgPlanScore = 0f,
        avgDeepWorkScore = 0f,
        avgDigitalDisciplineScore = 0f,
        avgHealthScore = 0f,
        avgConsistencyScore = 0f,
        totalPlannedTasks = 0,
        totalCompletedTasks = 0,
        totalSkippedTasks = 0,
        totalProductiveMinutes = 0,
        totalScreenMinutes = 0,
        totalDistractingMinutes = 0,
        totalLateNightMinutes = 0,
        avgDailySteps = 0,
        avgSleepMinutes = 0,
        totalWorkoutMinutes = 0,
        bestPeriodLabel = "-",
        bestPeriodScore = 0,
        worstPeriodLabel = "-",
        worstPeriodScore = 0
    )

    private fun round1(v: Float): Float = (v * 10f).roundToInt() / 10f
    private fun round2(v: Float): Float = (v * 100f).roundToInt() / 100f
}
