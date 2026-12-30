package com.daylens.ai.data.repository

import com.daylens.ai.data.collector.HealthConnectCollector
import com.daylens.ai.data.collector.UsageStatsCollector
import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.data.local.DailySummaryEntity
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AppCategory
import com.daylens.ai.domain.model.PlanStatus
import com.daylens.ai.domain.scoring.DailyScoreCalculator
import com.daylens.ai.domain.scoring.DailyScoreInput
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import kotlin.math.max

@Serializable
data class CondensedDailyRollupJson(
    val date: String,
    val totalScore: Int,
    val planScore: Float,
    val deepWorkScore: Float,
    val digitalDisciplineScore: Float,
    val healthScore: Float,
    val consistencyScore: Float,
    val plannedCount: Int,
    val completedCount: Int,
    val skippedCount: Int,
    val skippedReasons: List<String>,
    val productiveMinutes: Int,
    val totalScreenMinutes: Int,
    val distractingScreenMinutes: Int,
    val lateNightMinutes: Int,
    val topApps: List<String>,
    val steps: Int,
    val sleepMinutes: Int,
    val workoutMinutes: Int,
    val avgEnergy: Float,
    val avgMood: Float,
    val isPrivateDay: Boolean,
    val aiProductivityScore: Float = -1f,
    val aiHealthScore: Float = -1f,
    val eveningCheckInDone: Boolean = false
)

class DayTrackingRepository(
    private val db: DayLensDatabase,
    private val settingsRepository: SettingsRepository,
    private val usageStatsCollector: UsageStatsCollector,
    private val healthConnectCollector: HealthConnectCollector
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun syncAndRecomputeDay(
        date: LocalDate = LocalDate.now(),
        refreshCollectors: Boolean = true
    ): DailySummaryEntity {
        val settings = settingsRepository.current()
        val isoDate = date.toString()

        val usageResult = if (refreshCollectors) {
            usageStatsCollector.collectDayUsage(
                date = date,
                lateNightStartHour = settings.lateNightStartHour,
                lateNightEndHour = settings.lateNightEndHour
            )
        } else {
            null
        }

        if (refreshCollectors) {
            healthConnectCollector.collectDayHealth(date)
        }

        val planItems = db.planItemDao().getByDate(isoDate)
        val activityLogs = db.activityLogDao().getByDate(isoDate)
        val appSnapshots = db.appUsageDao().getByDate(isoDate)
        val health = db.healthSnapshotDao().getByDate(isoDate)
        val existingSummary = db.dailySummaryDao().getByDate(isoDate)
        val isPrivate = existingSummary?.isPrivateDay ?: false
        val aiProdScore = existingSummary?.aiProductivityScore ?: -1f
        val aiHealthScore = existingSummary?.aiHealthScore ?: -1f
        val aiExerciseMin = existingSummary?.aiExerciseMinutes ?: 0
        val eveningDone = existingSummary?.eveningCheckInDone ?: false

        val score = DailyScoreCalculator.calculate(
            DailyScoreInput(
                planItems = planItems,
                activityLogs = activityLogs,
                appUsage = appSnapshots,
                health = health,
                weights = settings.rubricWeights,
                stepGoal = settings.dailyStepGoal,
                deepWorkGoalMinutes = settings.dailyDeepWorkGoalMinutes,
                sleepGoalMinutes = settings.dailySleepGoalMinutes,
                distractingLimitMinutes = settings.distractingLimitMinutes,
                totalScreenLimitMinutes = settings.totalScreenLimitMinutes,
                aiProductivityScore = aiProdScore.takeIf { it >= 0f },
                aiHealthScore = aiHealthScore.takeIf { it >= 0f },
                aiExerciseMinutes = aiExerciseMin
            )
        )

        val totalScreenMs = appSnapshots.sumOf { it.totalForegroundMs }
        val productiveScreenMs = appSnapshots
            .filter { AppCategory.fromString(it.category) == AppCategory.PRODUCTIVE }
            .sumOf { it.totalForegroundMs }
        val neutralScreenMs = appSnapshots
            .filter { AppCategory.fromString(it.category) == AppCategory.NEUTRAL }
            .sumOf { it.totalForegroundMs }
        val distractingScreenMs = appSnapshots
            .filter { AppCategory.fromString(it.category) == AppCategory.DISTRACTING }
            .sumOf { it.totalForegroundMs }
        val lateNightMs = appSnapshots.sumOf { it.lateNightMs }

        val unlockCount = usageResult?.unlockCount
            ?: existingSummary?.unlockCount
            ?: appSnapshots.sumOf { it.sessionCount }
        val peakDistractingHour = usageResult?.peakDistractingHour
            ?: existingSummary?.peakDistractingHour
            ?: -1

        val completedCount = planItems.count { PlanStatus.fromString(it.status) == PlanStatus.DONE }
        val skippedCount = planItems.count { PlanStatus.fromString(it.status) == PlanStatus.SKIPPED }
        val productiveLogMin = activityLogs
            .filter { ActivityCategories.isProductiveDeepWork(it.category) }
            .sumOf { it.durationMinutes }
        val totalLoggedMin = activityLogs.sumOf { it.durationMinutes }

        val avgEnergy = if (activityLogs.isNotEmpty()) {
            activityLogs.map { it.energy }.average().toFloat()
        } else 0f
        val avgMood = if (activityLogs.isNotEmpty()) {
            activityLogs.map { it.mood }.average().toFloat()
        } else 0f

        val rollupJson = json.encodeToString(
            CondensedDailyRollupJson(
                date = isoDate,
                totalScore = score.totalScore,
                planScore = score.planScore,
                deepWorkScore = score.deepWorkScore,
                digitalDisciplineScore = score.digitalDisciplineScore,
                healthScore = score.healthScore,
                consistencyScore = score.consistencyScore,
                plannedCount = planItems.size,
                completedCount = completedCount,
                skippedCount = skippedCount,
                skippedReasons = if (isPrivate) emptyList() else planItems
                    .filter { it.skipReason.isNotBlank() }
                    .map { "${it.title}: ${it.skipReason}" }
                    .take(5),
                productiveMinutes = score.effectiveProductiveMinutes,
                totalScreenMinutes = (totalScreenMs / 60_000L).toInt(),
                distractingScreenMinutes = score.effectiveDistractingMinutes,
                lateNightMinutes = score.lateNightMinutes,
                topApps = if (isPrivate) emptyList() else appSnapshots.take(4).map {
                    "${it.appLabel} (${it.totalForegroundMs / 60_000L}m)"
                },
                steps = health?.steps ?: 0,
                sleepMinutes = health?.sleepMinutes ?: 0,
                workoutMinutes = score.effectiveWorkoutMinutes,
                avgEnergy = avgEnergy,
                avgMood = avgMood,
                isPrivateDay = isPrivate,
                aiProductivityScore = aiProdScore,
                aiHealthScore = aiHealthScore,
                eveningCheckInDone = eveningDone
            )
        )

        val summary = DailySummaryEntity(
            date = isoDate,
            totalScore = score.totalScore,
            planScore = score.planScore,
            deepWorkScore = score.deepWorkScore,
            digitalDisciplineScore = score.digitalDisciplineScore,
            healthScore = score.healthScore,
            consistencyScore = score.consistencyScore,
            plannedMinutes = planItems.sumOf { it.durationMinutes },
            completedPlanCount = completedCount,
            totalPlanCount = planItems.size,
            skippedPlanCount = skippedCount,
            productiveLogMinutes = productiveLogMin,
            totalLoggedMinutes = totalLoggedMin,
            totalScreenTimeMs = totalScreenMs,
            productiveScreenMs = productiveScreenMs,
            neutralScreenMs = neutralScreenMs,
            distractingScreenMs = distractingScreenMs,
            lateNightScreenMs = lateNightMs,
            unlockCount = unlockCount,
            peakDistractingHour = peakDistractingHour,
            steps = health?.steps ?: 0,
            sleepMinutes = health?.sleepMinutes ?: 0,
            workoutMinutes = score.effectiveWorkoutMinutes,
            activeCalories = health?.activeCalories ?: 0,
            checkInCount = activityLogs.size,
            avgEnergy = avgEnergy,
            avgMood = avgMood,
            isPrivateDay = isPrivate,
            aiProductivityScore = aiProdScore,
            aiHealthScore = aiHealthScore,
            aiExerciseMinutes = aiExerciseMin,
            eveningCheckInDone = eveningDone,
            summaryJson = rollupJson,
            updatedAtMs = System.currentTimeMillis()
        )
        db.dailySummaryDao().upsert(summary)
        return summary
    }

    /**
     * Persists the AI evening check-in judgment (0..100 scores) for the given day and recomputes the score.
     */
    suspend fun saveAiEveningJudgment(
        date: LocalDate,
        productivityScore: Float,
        healthScore: Float,
        exerciseMinutes: Int
    ): DailySummaryEntity {
        val iso = date.toString()
        val current = db.dailySummaryDao().getByDate(iso) ?: DailySummaryEntity(date = iso)
        db.dailySummaryDao().upsert(
            current.copy(
                aiProductivityScore = productivityScore.coerceIn(0f, 100f),
                aiHealthScore = healthScore.coerceIn(0f, 100f),
                aiExerciseMinutes = exerciseMinutes.coerceAtLeast(0),
                eveningCheckInDone = true,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        return syncAndRecomputeDay(date = date, refreshCollectors = false)
    }

    suspend fun togglePrivateDay(date: LocalDate, isPrivate: Boolean) {
        val iso = date.toString()
        val current = db.dailySummaryDao().getByDate(iso) ?: DailySummaryEntity(date = iso)
        db.dailySummaryDao().upsert(current.copy(isPrivateDay = isPrivate, updatedAtMs = System.currentTimeMillis()))
        syncAndRecomputeDay(date = date, refreshCollectors = false)
    }

    suspend fun addActivityLogs(date: LocalDate, logs: List<ActivityLogEntity>) {
        if (logs.isEmpty()) return
        db.activityLogDao().insertAll(logs)
        syncAndRecomputeDay(date = date, refreshCollectors = false)
    }

    suspend fun deleteActivityLog(log: ActivityLogEntity) {
        db.activityLogDao().delete(log)
        runCatching { LocalDate.parse(log.date) }.getOrNull()?.let {
            syncAndRecomputeDay(date = it, refreshCollectors = false)
        }
    }

    suspend fun updatePlanStatus(
        itemId: Long,
        newStatus: PlanStatus,
        skipReason: String = "",
        snoozeMinutes: Int = 0
    ) {
        val item = db.planItemDao().getById(itemId) ?: return
        val now = System.currentTimeMillis()
        val updated = when (newStatus) {
            PlanStatus.DONE -> item.copy(
                status = PlanStatus.DONE.name,
                completedAtMs = now
            )
            PlanStatus.SKIPPED -> item.copy(
                status = PlanStatus.SKIPPED.name,
                skipReason = skipReason.ifBlank { item.skipReason }
            )
            PlanStatus.SNOOZED -> {
                val shiftMs = snoozeMinutes.coerceAtLeast(5) * 60_000L
                val targetStart = max(now + shiftMs, item.startTimeMs + shiftMs)
                item.copy(
                    status = PlanStatus.SNOOZED.name,
                    snoozedUntilMs = targetStart,
                    startTimeMs = targetStart,
                    endTimeMs = targetStart + (item.durationMinutes * 60_000L)
                )
            }
            PlanStatus.PENDING -> item.copy(status = PlanStatus.PENDING.name, completedAtMs = null)
        }
        db.planItemDao().update(updated)
        runCatching { LocalDate.parse(updated.date) }.getOrNull()?.let {
            syncAndRecomputeDay(date = it, refreshCollectors = false)
        }
    }
}
