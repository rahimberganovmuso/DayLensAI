package com.daylens.ai.domain.report

import android.content.Context
import com.daylens.ai.data.ai.AiJsonParser
import com.daylens.ai.data.ai.AiProviderRouter
import com.daylens.ai.data.ai.AiReportNarrativeResponse
import com.daylens.ai.data.drive.DrivePathBuilder
import com.daylens.ai.data.local.DailySummaryEntity
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.ReportRecordEntity
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.data.repository.CondensedDailyRollupJson
import com.daylens.ai.data.repository.DayTrackingRepository
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.AppSettings
import com.daylens.ai.domain.model.ReportPeriodType
import com.daylens.ai.domain.model.SyncStatus
import com.daylens.ai.domain.scoring.PlanVsActualAnalyzer
import com.daylens.ai.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Strict hierarchical roll-up report engine:
 * - DAILY   -> raw day logs, plans, app usage, health & DailySummaryEntity
 * - WEEKLY  -> ONLY the 7 DailySummaryEntity.summaryJson roll-ups + SQL summary stats
 * - MONTHLY -> ONLY the overlapping WEEKLY PeriodRollupNode summaries (computing missing weeks from DailySummaryEntity)
 * - YEARLY  -> ONLY the 12 MONTHLY PeriodRollupNode summaries (computing missing months from Weekly/DailySummaryEntity)
 */
class HierarchicalReportEngine(
    private val context: Context,
    private val db: DayLensDatabase,
    private val settingsRepository: SettingsRepository,
    private val aiRouter: AiProviderRouter,
    private val dayTrackingRepository: DayTrackingRepository
) {
    private val json = AiJsonParser.lenientJson
    private val pdfGenerator = NativeReportPdfGenerator()

    var onReportSavedCallback: (suspend (ReportRecordEntity) -> Unit)? = null

    suspend fun generateDailyReport(date: LocalDate = LocalDate.now()): ReportRecordEntity =
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.current()
            val lang = settings.language
            val strings = ReportStrings.forLanguage(lang)
            val periodKey = DrivePathBuilder.periodKeyForDaily(date)
            val isoDate = date.toString()

            val shouldRefresh = date >= LocalDate.now().minusDays(1)
            val summary = dayTrackingRepository.syncAndRecomputeDay(date = date, refreshCollectors = shouldRefresh)

            val planItems = db.planItemDao().getByDate(isoDate)
            val activityLogs = db.activityLogDao().getByDate(isoDate)
            val appSnapshots = db.appUsageDao().getByDate(isoDate)
            val health = db.healthSnapshotDao().getByDate(isoDate)
            val isPrivate = summary.isPrivateDay

            val pva = PlanVsActualAnalyzer.analyze(planItems, activityLogs)
            val dailyRollup = decodeDailyRollup(summary)

            val prev = db.reportRecordDao().getPreviousReport(ReportPeriodType.DAILY.name, periodKey)
            val scoreDelta = prev?.let { summary.totalScore - it.totalScore } ?: 0

            // Rolling 14-day window for cross-metric Pearson correlations & 7-day trend
            val windowSummaries = db.dailySummaryDao().getRange(date.minusDays(13).toString(), isoDate)
            val correlations = computeDailyCorrelations(windowSummaries)
            val trendSeries = windowSummaries.takeLast(7).map { d ->
                TrendPoint(
                    label = d.date.takeLast(5), // MM-DD
                    totalScore = d.totalScore,
                    productiveMinutes = max(d.productiveLogMinutes, (d.productiveScreenMs / 60_000L).toInt()),
                    distractingMinutes = (d.distractingScreenMs / 60_000L).toInt(),
                    screenMinutes = (d.totalScreenTimeMs / 60_000L).toInt(),
                    steps = d.steps,
                    sleepMinutes = d.sleepMinutes,
                    workoutMinutes = d.workoutMinutes
                )
            }

            val weights = settings.rubricWeights.normalized()
            val pillars = listOf(
                PillarScoreRow(strings.pillarPlan, summary.planScore, weights.planCompletionPts),
                PillarScoreRow(strings.pillarDeepWork, summary.deepWorkScore, weights.deepWorkPts),
                PillarScoreRow(strings.pillarDigital, summary.digitalDisciplineScore, weights.digitalDisciplinePts),
                PillarScoreRow(strings.pillarHealth, summary.healthScore, weights.healthPts),
                PillarScoreRow(strings.pillarConsistency, summary.consistencyScore, weights.consistencyPts)
            )

            val topApps = if (isPrivate) {
                emptyList()
            } else {
                appSnapshots.take(8).map { snap ->
                    AppUsageRow(
                        label = snap.appLabel,
                        packageName = snap.packageName,
                        category = snap.category,
                        minutes = (snap.totalForegroundMs / 60_000L).toInt(),
                        lateNightMinutes = (snap.lateNightMs / 60_000L).toInt()
                    )
                }
            }

            val safePlanRows = if (isPrivate) emptyList() else pva.rows
            val safeSkippedReasons = if (isPrivate) emptyList() else pva.skippedReasons

            val basePayload = StructuredReportPayload(
                periodType = ReportPeriodType.DAILY.name,
                periodKey = periodKey,
                startDate = isoDate,
                endDate = isoDate,
                languageCode = lang.code,
                generatedAtMs = System.currentTimeMillis(),
                isPrivateDay = isPrivate,
                aiNarrativePending = false,
                totalScore = summary.totalScore,
                previousPeriodKey = prev?.periodKey,
                previousScore = prev?.totalScore,
                scoreDelta = scoreDelta,
                pillars = pillars,
                plannedTasks = pva.totalPlannedItems,
                completedTasks = pva.completedItems,
                skippedTasks = pva.skippedItems,
                pendingTasks = pva.pendingItems,
                plannedMinutes = pva.plannedTotalMinutes,
                actualLoggedMinutes = pva.actualLoggedMinutes,
                planCompletionPercent = pva.completionPercent,
                planVsActualRows = safePlanRows,
                totalScreenMinutes = (summary.totalScreenTimeMs / 60_000L).toInt(),
                productiveScreenMinutes = (summary.productiveScreenMs / 60_000L).toInt(),
                neutralScreenMinutes = (summary.neutralScreenMs / 60_000L).toInt(),
                distractingScreenMinutes = (summary.distractingScreenMs / 60_000L).toInt(),
                lateNightMinutes = (summary.lateNightScreenMs / 60_000L).toInt(),
                unlockCount = summary.unlockCount,
                peakDistractingHour = summary.peakDistractingHour,
                topApps = topApps,
                steps = summary.steps,
                stepGoal = settings.dailyStepGoal,
                sleepMinutes = summary.sleepMinutes,
                sleepGoalMinutes = settings.dailySleepGoalMinutes,
                workoutMinutes = summary.workoutMinutes,
                activeCalories = summary.activeCalories,
                avgHeartRate = health?.avgHeartRate ?: 0,
                checkInCount = summary.checkInCount,
                avgEnergy = summary.avgEnergy,
                avgMood = summary.avgMood,
                correlations = correlations,
                trendSeries = trendSeries,
                dailyRollup = dailyRollup.copy(
                    skippedReasons = safeSkippedReasons,
                    topApps = if (isPrivate) emptyList() else dailyRollup.topApps
                )
            )

            val enriched = if (isPrivate) {
                basePayload.copy(
                    executiveSummary = strings.privateDayNotice,
                    aiNarrativePending = false,
                    topWins = emptyList(),
                    timeLeaks = emptyList(),
                    skippedRootCauses = emptyList(),
                    crossMetricInsights = buildCorrelationInsights(correlations, lang),
                    nextPeriodActionPlan = listOf(strings.privateDayTitle)
                )
            } else {
                enrichWithAiOrFallback(basePayload, settings, safeSkippedReasons)
            }

            persistReport(ReportPeriodType.DAILY, enriched)
        }

    suspend fun generateWeeklyReport(anyDateInWeek: LocalDate = LocalDate.now()): ReportRecordEntity =
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.current()
            val lang = settings.language
            val strings = ReportStrings.forLanguage(lang)
            val monday = anyDateInWeek.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val sunday = monday.plusDays(6)
            val weekKey = DrivePathBuilder.periodKeyForIsoWeek(monday)

            val summaries = db.dailySummaryDao().getRange(monday.toString(), sunday.toString())
            val condensed = summaries.map { sanitizeDailyRollup(decodeDailyRollup(it)) }
            val rollup = RollupMath.aggregateDailyIntoWeekly(
                weekKey = weekKey,
                startDate = monday.toString(),
                endDate = sunday.toString(),
                days = condensed
            )

            val allPrivate = condensed.isNotEmpty() && condensed.all { it.isPrivateDay }
            val prev = db.reportRecordDao().getPreviousReport(ReportPeriodType.WEEKLY.name, weekKey)
            val scoreDelta = prev?.let { rollup.avgTotalScore - it.totalScore } ?: 0

            val productiveScreenMin = (summaries.sumOf { it.productiveScreenMs } / 60_000L).toInt()
            val neutralScreenMin = (summaries.sumOf { it.neutralScreenMs } / 60_000L).toInt()
            val distractingScreenMin = (summaries.sumOf { it.distractingScreenMs } / 60_000L).toInt()
            val totalScreenMin = max(rollup.totalScreenMinutes, productiveScreenMin + neutralScreenMin + distractingScreenMin)
            val activeCalories = summaries.sumOf { it.activeCalories }
            val checkIns = summaries.sumOf { it.checkInCount }
            val nonZeroEnergy = summaries.filter { it.avgEnergy > 0f }
            val nonZeroMood = summaries.filter { it.avgMood > 0f }

            val topApps = aggregateTopAppsFromCondensed(condensed)
            val trendSeries = summaries.map { d ->
                TrendPoint(
                    label = d.date.takeLast(5),
                    totalScore = d.totalScore,
                    productiveMinutes = max(d.productiveLogMinutes, (d.productiveScreenMs / 60_000L).toInt()),
                    distractingMinutes = (d.distractingScreenMs / 60_000L).toInt(),
                    screenMinutes = (d.totalScreenTimeMs / 60_000L).toInt(),
                    steps = d.steps,
                    sleepMinutes = d.sleepMinutes,
                    workoutMinutes = d.workoutMinutes
                )
            }
            val subRows = condensed.map { d ->
                SubPeriodHighlight(
                    periodKey = d.date,
                    score = d.totalScore,
                    productiveMinutes = d.productiveMinutes,
                    distractingMinutes = d.distractingScreenMinutes,
                    steps = d.steps,
                    sleepMinutes = d.sleepMinutes,
                    completedTasks = d.completedCount,
                    plannedTasks = d.plannedCount
                )
            }

            val weights = settings.rubricWeights.normalized()
            val pillars = listOf(
                PillarScoreRow(strings.pillarPlan, rollup.avgPlanScore, weights.planCompletionPts),
                PillarScoreRow(strings.pillarDeepWork, rollup.avgDeepWorkScore, weights.deepWorkPts),
                PillarScoreRow(strings.pillarDigital, rollup.avgDigitalDisciplineScore, weights.digitalDisciplinePts),
                PillarScoreRow(strings.pillarHealth, rollup.avgHealthScore, weights.healthPts),
                PillarScoreRow(strings.pillarConsistency, rollup.avgConsistencyScore, weights.consistencyPts)
            )
            val correlations = CorrelationMetrics(
                sleepVsScore = rollup.sleepVsScoreCorrelation,
                distractionVsScore = rollup.distractionVsScoreCorrelation,
                stepsVsScore = rollup.stepsVsScoreCorrelation,
                sampleSize = condensed.size
            )
            val completionPct = if (rollup.totalPlannedTasks > 0) {
                ((rollup.totalCompletedTasks * 100.0) / rollup.totalPlannedTasks).toInt().coerceIn(0, 100)
            } else 0

            val basePayload = StructuredReportPayload(
                periodType = ReportPeriodType.WEEKLY.name,
                periodKey = weekKey,
                startDate = monday.toString(),
                endDate = sunday.toString(),
                languageCode = lang.code,
                generatedAtMs = System.currentTimeMillis(),
                isPrivateDay = allPrivate,
                totalScore = rollup.avgTotalScore,
                previousPeriodKey = prev?.periodKey,
                previousScore = prev?.totalScore,
                scoreDelta = scoreDelta,
                pillars = pillars,
                plannedTasks = rollup.totalPlannedTasks,
                completedTasks = rollup.totalCompletedTasks,
                skippedTasks = rollup.totalSkippedTasks,
                pendingTasks = (rollup.totalPlannedTasks - rollup.totalCompletedTasks - rollup.totalSkippedTasks).coerceAtLeast(0),
                actualLoggedMinutes = summaries.sumOf { it.totalLoggedMinutes },
                planCompletionPercent = completionPct,
                subPeriodRows = subRows,
                bestPeriodLabel = rollup.bestPeriodLabel,
                bestPeriodScore = rollup.bestPeriodScore,
                worstPeriodLabel = rollup.worstPeriodLabel,
                worstPeriodScore = rollup.worstPeriodScore,
                totalScreenMinutes = totalScreenMin,
                productiveScreenMinutes = productiveScreenMin,
                neutralScreenMinutes = neutralScreenMin,
                distractingScreenMinutes = distractingScreenMin,
                lateNightMinutes = rollup.totalLateNightMinutes,
                unlockCount = summaries.sumOf { it.unlockCount },
                topApps = if (allPrivate) emptyList() else topApps,
                steps = rollup.avgDailySteps,
                stepGoal = settings.dailyStepGoal,
                sleepMinutes = rollup.avgSleepMinutes,
                sleepGoalMinutes = settings.dailySleepGoalMinutes,
                workoutMinutes = rollup.totalWorkoutMinutes,
                activeCalories = activeCalories,
                checkInCount = checkIns,
                avgEnergy = if (nonZeroEnergy.isNotEmpty()) nonZeroEnergy.map { it.avgEnergy }.average().toFloat() else 0f,
                avgMood = if (nonZeroMood.isNotEmpty()) nonZeroMood.map { it.avgMood }.average().toFloat() else 0f,
                correlations = correlations,
                trendSeries = trendSeries,
                rollupNode = rollup
            )

            val enriched = if (allPrivate) {
                basePayload.copy(
                    executiveSummary = strings.privateDayNotice,
                    crossMetricInsights = buildCorrelationInsights(correlations, lang),
                    nextPeriodActionPlan = listOf(strings.privateDayTitle)
                )
            } else {
                enrichWithAiOrFallback(basePayload, settings, rollup.topSkippedReasons)
            }

            persistReport(ReportPeriodType.WEEKLY, enriched)
        }

    suspend fun generateMonthlyReport(yearMonth: YearMonth = YearMonth.now()): ReportRecordEntity =
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.current()
            val lang = settings.language
            val strings = ReportStrings.forLanguage(lang)
            val startDate = yearMonth.atDay(1)
            val endDate = yearMonth.atEndOfMonth()
            val monthKey = DrivePathBuilder.periodKeyForMonthly(yearMonth)

            // Collect ONLY the 4-6 ISO weeks overlapping this month via PeriodRollupNode
            val weeklyNodes = mutableListOf<PeriodRollupNode>()
            var weekMonday = startDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            while (!weekMonday.isAfter(endDate)) {
                val weekSunday = weekMonday.plusDays(6)
                val weekKey = DrivePathBuilder.periodKeyForIsoWeek(weekMonday)
                val existingWeekly = db.reportRecordDao().getByPeriod(ReportPeriodType.WEEKLY.name, weekKey)
                val decodedNode = existingWeekly?.let { decodeRollupNode(it.structuredReportJson) }

                val node = if (decodedNode != null && decodedNode.daysCount > 0) {
                    decodedNode
                } else {
                    val weekDays = db.dailySummaryDao().getRange(weekMonday.toString(), weekSunday.toString())
                        .map { sanitizeDailyRollup(decodeDailyRollup(it)) }
                    RollupMath.aggregateDailyIntoWeekly(
                        weekKey = weekKey,
                        startDate = weekMonday.toString(),
                        endDate = weekSunday.toString(),
                        days = weekDays
                    )
                }
                if (node.daysCount > 0) {
                    weeklyNodes += node
                }
                weekMonday = weekMonday.plusWeeks(1)
            }

            val rollup = RollupMath.aggregateChildNodes(
                parentKey = monthKey,
                startDate = startDate.toString(),
                endDate = endDate.toString(),
                children = weeklyNodes
            )

            val prev = db.reportRecordDao().getPreviousReport(ReportPeriodType.MONTHLY.name, monthKey)
            val scoreDelta = prev?.let { rollup.avgTotalScore - it.totalScore } ?: 0

            val monthSummaries = db.dailySummaryDao().getRange(startDate.toString(), endDate.toString())
            val productiveScreenMin = (monthSummaries.sumOf { it.productiveScreenMs } / 60_000L).toInt()
            val neutralScreenMin = (monthSummaries.sumOf { it.neutralScreenMs } / 60_000L).toInt()
            val distractingScreenMin = (monthSummaries.sumOf { it.distractingScreenMs } / 60_000L).toInt()
            val totalScreenMin = max(rollup.totalScreenMinutes, productiveScreenMin + neutralScreenMin + distractingScreenMin)

            val subRows = weeklyNodes.map { w ->
                SubPeriodHighlight(
                    periodKey = w.periodKey,
                    score = w.avgTotalScore,
                    productiveMinutes = w.totalProductiveMinutes,
                    distractingMinutes = w.totalDistractingMinutes,
                    steps = w.avgDailySteps,
                    sleepMinutes = w.avgSleepMinutes,
                    completedTasks = w.totalCompletedTasks,
                    plannedTasks = w.totalPlannedTasks
                )
            }
            val trendSeries = weeklyNodes.map { w ->
                TrendPoint(
                    label = w.periodKey.substringAfter("-"), // Wxx
                    totalScore = w.avgTotalScore,
                    productiveMinutes = w.totalProductiveMinutes,
                    distractingMinutes = w.totalDistractingMinutes,
                    screenMinutes = w.totalScreenMinutes,
                    steps = w.avgDailySteps,
                    sleepMinutes = w.avgSleepMinutes,
                    workoutMinutes = w.totalWorkoutMinutes
                )
            }

            val weights = settings.rubricWeights.normalized()
            val pillars = listOf(
                PillarScoreRow(strings.pillarPlan, rollup.avgPlanScore, weights.planCompletionPts),
                PillarScoreRow(strings.pillarDeepWork, rollup.avgDeepWorkScore, weights.deepWorkPts),
                PillarScoreRow(strings.pillarDigital, rollup.avgDigitalDisciplineScore, weights.digitalDisciplinePts),
                PillarScoreRow(strings.pillarHealth, rollup.avgHealthScore, weights.healthPts),
                PillarScoreRow(strings.pillarConsistency, rollup.avgConsistencyScore, weights.consistencyPts)
            )
            val correlations = CorrelationMetrics(
                sleepVsScore = rollup.sleepVsScoreCorrelation,
                distractionVsScore = rollup.distractionVsScoreCorrelation,
                stepsVsScore = rollup.stepsVsScoreCorrelation,
                sampleSize = weeklyNodes.size
            )
            val completionPct = if (rollup.totalPlannedTasks > 0) {
                ((rollup.totalCompletedTasks * 100.0) / rollup.totalPlannedTasks).toInt().coerceIn(0, 100)
            } else 0

            val nonZeroEnergy = monthSummaries.filter { it.avgEnergy > 0f }
            val nonZeroMood = monthSummaries.filter { it.avgMood > 0f }

            val basePayload = StructuredReportPayload(
                periodType = ReportPeriodType.MONTHLY.name,
                periodKey = monthKey,
                startDate = startDate.toString(),
                endDate = endDate.toString(),
                languageCode = lang.code,
                generatedAtMs = System.currentTimeMillis(),
                totalScore = rollup.avgTotalScore,
                previousPeriodKey = prev?.periodKey,
                previousScore = prev?.totalScore,
                scoreDelta = scoreDelta,
                pillars = pillars,
                plannedTasks = rollup.totalPlannedTasks,
                completedTasks = rollup.totalCompletedTasks,
                skippedTasks = rollup.totalSkippedTasks,
                pendingTasks = (rollup.totalPlannedTasks - rollup.totalCompletedTasks - rollup.totalSkippedTasks).coerceAtLeast(0),
                actualLoggedMinutes = monthSummaries.sumOf { it.totalLoggedMinutes },
                planCompletionPercent = completionPct,
                subPeriodRows = subRows,
                bestPeriodLabel = rollup.bestPeriodLabel,
                bestPeriodScore = rollup.bestPeriodScore,
                worstPeriodLabel = rollup.worstPeriodLabel,
                worstPeriodScore = rollup.worstPeriodScore,
                totalScreenMinutes = totalScreenMin,
                productiveScreenMinutes = productiveScreenMin,
                neutralScreenMinutes = neutralScreenMin,
                distractingScreenMinutes = distractingScreenMin,
                lateNightMinutes = rollup.totalLateNightMinutes,
                unlockCount = monthSummaries.sumOf { it.unlockCount },
                steps = rollup.avgDailySteps,
                stepGoal = settings.dailyStepGoal,
                sleepMinutes = rollup.avgSleepMinutes,
                sleepGoalMinutes = settings.dailySleepGoalMinutes,
                workoutMinutes = rollup.totalWorkoutMinutes,
                activeCalories = monthSummaries.sumOf { it.activeCalories },
                checkInCount = monthSummaries.sumOf { it.checkInCount },
                avgEnergy = if (nonZeroEnergy.isNotEmpty()) nonZeroEnergy.map { it.avgEnergy }.average().toFloat() else 0f,
                avgMood = if (nonZeroMood.isNotEmpty()) nonZeroMood.map { it.avgMood }.average().toFloat() else 0f,
                correlations = correlations,
                trendSeries = trendSeries,
                rollupNode = rollup
            )

            val enriched = enrichWithAiOrFallback(basePayload, settings, rollup.topSkippedReasons)
            persistReport(ReportPeriodType.MONTHLY, enriched)
        }

    suspend fun generateYearlyReport(year: Int = LocalDate.now().year): ReportRecordEntity =
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.current()
            val lang = settings.language
            val strings = ReportStrings.forLanguage(lang)
            val startDate = LocalDate.of(year, 1, 1)
            val endDate = LocalDate.of(year, 12, 31)
            val yearKey = DrivePathBuilder.periodKeyForYearly(year)

            // Collect ONLY the 12 MONTHLY PeriodRollupNode summaries (computing missing months without extra disk writes)
            val monthlyNodes = mutableListOf<PeriodRollupNode>()
            for (m in 1..12) {
                val ym = YearMonth.of(year, m)
                val mKey = DrivePathBuilder.periodKeyForMonthly(ym)
                val existingMonthly = db.reportRecordDao().getByPeriod(ReportPeriodType.MONTHLY.name, mKey)
                val decodedNode = existingMonthly?.let { decodeRollupNode(it.structuredReportJson) }

                val node = if (decodedNode != null && decodedNode.daysCount > 0) {
                    decodedNode
                } else {
                    computeMonthNodeOnly(ym)
                }
                if (node.daysCount > 0) {
                    monthlyNodes += node
                }
            }

            val rollup = RollupMath.aggregateChildNodes(
                parentKey = yearKey,
                startDate = startDate.toString(),
                endDate = endDate.toString(),
                children = monthlyNodes
            )

            val prev = db.reportRecordDao().getPreviousReport(ReportPeriodType.YEARLY.name, yearKey)
            val scoreDelta = prev?.let { rollup.avgTotalScore - it.totalScore } ?: 0

            val yearSummaries = db.dailySummaryDao().getRange(startDate.toString(), endDate.toString())
            val productiveScreenMin = (yearSummaries.sumOf { it.productiveScreenMs } / 60_000L).toInt()
            val neutralScreenMin = (yearSummaries.sumOf { it.neutralScreenMs } / 60_000L).toInt()
            val distractingScreenMin = (yearSummaries.sumOf { it.distractingScreenMs } / 60_000L).toInt()
            val totalScreenMin = max(rollup.totalScreenMinutes, productiveScreenMin + neutralScreenMin + distractingScreenMin)

            val subRows = monthlyNodes.map { m ->
                SubPeriodHighlight(
                    periodKey = m.periodKey,
                    score = m.avgTotalScore,
                    productiveMinutes = m.totalProductiveMinutes,
                    distractingMinutes = m.totalDistractingMinutes,
                    steps = m.avgDailySteps,
                    sleepMinutes = m.avgSleepMinutes,
                    completedTasks = m.totalCompletedTasks,
                    plannedTasks = m.totalPlannedTasks
                )
            }
            val trendSeries = monthlyNodes.map { m ->
                TrendPoint(
                    label = m.periodKey.takeLast(2), // MM
                    totalScore = m.avgTotalScore,
                    productiveMinutes = m.totalProductiveMinutes,
                    distractingMinutes = m.totalDistractingMinutes,
                    screenMinutes = m.totalScreenMinutes,
                    steps = m.avgDailySteps,
                    sleepMinutes = m.avgSleepMinutes,
                    workoutMinutes = m.totalWorkoutMinutes
                )
            }

            val weights = settings.rubricWeights.normalized()
            val pillars = listOf(
                PillarScoreRow(strings.pillarPlan, rollup.avgPlanScore, weights.planCompletionPts),
                PillarScoreRow(strings.pillarDeepWork, rollup.avgDeepWorkScore, weights.deepWorkPts),
                PillarScoreRow(strings.pillarDigital, rollup.avgDigitalDisciplineScore, weights.digitalDisciplinePts),
                PillarScoreRow(strings.pillarHealth, rollup.avgHealthScore, weights.healthPts),
                PillarScoreRow(strings.pillarConsistency, rollup.avgConsistencyScore, weights.consistencyPts)
            )
            val correlations = CorrelationMetrics(
                sleepVsScore = rollup.sleepVsScoreCorrelation,
                distractionVsScore = rollup.distractionVsScoreCorrelation,
                stepsVsScore = rollup.stepsVsScoreCorrelation,
                sampleSize = monthlyNodes.size
            )
            val completionPct = if (rollup.totalPlannedTasks > 0) {
                ((rollup.totalCompletedTasks * 100.0) / rollup.totalPlannedTasks).toInt().coerceIn(0, 100)
            } else 0

            val nonZeroEnergy = yearSummaries.filter { it.avgEnergy > 0f }
            val nonZeroMood = yearSummaries.filter { it.avgMood > 0f }

            val basePayload = StructuredReportPayload(
                periodType = ReportPeriodType.YEARLY.name,
                periodKey = yearKey,
                startDate = startDate.toString(),
                endDate = endDate.toString(),
                languageCode = lang.code,
                generatedAtMs = System.currentTimeMillis(),
                totalScore = rollup.avgTotalScore,
                previousPeriodKey = prev?.periodKey,
                previousScore = prev?.totalScore,
                scoreDelta = scoreDelta,
                pillars = pillars,
                plannedTasks = rollup.totalPlannedTasks,
                completedTasks = rollup.totalCompletedTasks,
                skippedTasks = rollup.totalSkippedTasks,
                pendingTasks = (rollup.totalPlannedTasks - rollup.totalCompletedTasks - rollup.totalSkippedTasks).coerceAtLeast(0),
                actualLoggedMinutes = yearSummaries.sumOf { it.totalLoggedMinutes },
                planCompletionPercent = completionPct,
                subPeriodRows = subRows,
                bestPeriodLabel = rollup.bestPeriodLabel,
                bestPeriodScore = rollup.bestPeriodScore,
                worstPeriodLabel = rollup.worstPeriodLabel,
                worstPeriodScore = rollup.worstPeriodScore,
                totalScreenMinutes = totalScreenMin,
                productiveScreenMinutes = productiveScreenMin,
                neutralScreenMinutes = neutralScreenMin,
                distractingScreenMinutes = distractingScreenMin,
                lateNightMinutes = rollup.totalLateNightMinutes,
                unlockCount = yearSummaries.sumOf { it.unlockCount },
                steps = rollup.avgDailySteps,
                stepGoal = settings.dailyStepGoal,
                sleepMinutes = rollup.avgSleepMinutes,
                sleepGoalMinutes = settings.dailySleepGoalMinutes,
                workoutMinutes = rollup.totalWorkoutMinutes,
                activeCalories = yearSummaries.sumOf { it.activeCalories },
                checkInCount = yearSummaries.sumOf { it.checkInCount },
                avgEnergy = if (nonZeroEnergy.isNotEmpty()) nonZeroEnergy.map { it.avgEnergy }.average().toFloat() else 0f,
                avgMood = if (nonZeroMood.isNotEmpty()) nonZeroMood.map { it.avgMood }.average().toFloat() else 0f,
                correlations = correlations,
                trendSeries = trendSeries,
                rollupNode = rollup
            )

            val enriched = enrichWithAiOrFallback(basePayload, settings, rollup.topSkippedReasons)
            persistReport(ReportPeriodType.YEARLY, enriched)
        }

    suspend fun regeneratePendingNarratives(): Int = withContext(Dispatchers.IO) {
        val pending = db.reportRecordDao().getPendingNarrativeReports()
        if (pending.isEmpty()) return@withContext 0

        val settings = settingsRepository.current()
        var updatedCount = 0

        for (record in pending) {
            val payload = runCatching {
                json.decodeFromString(StructuredReportPayload.serializer(), record.structuredReportJson)
            }.getOrNull() ?: continue

            val type = ReportPeriodType.fromString(record.periodType)
            if (payload.isPrivateDay) {
                val strings = ReportStrings.forLanguage(AppLanguage.fromCode(payload.languageCode))
                persistReport(
                    type,
                    payload.copy(
                        executiveSummary = strings.privateDayNotice,
                        aiNarrativePending = false,
                        generatedAtMs = System.currentTimeMillis()
                    )
                )
                updatedCount++
                continue
            }

            val aiResult = callAiForNarrative(payload, settings)
            if (aiResult.isSuccess) {
                val ai = aiResult.getOrThrow()
                val enriched = payload.copy(
                    generatedAtMs = System.currentTimeMillis(),
                    aiNarrativePending = false,
                    executiveSummary = ai.executiveSummary.trim(),
                    topWins = ai.topWins.filter { it.isNotBlank() }.ifEmpty { payload.topWins },
                    timeLeaks = ai.timeLeaks.filter { it.isNotBlank() }.ifEmpty { payload.timeLeaks },
                    skippedRootCauses = ai.skippedRootCauses.filter { it.isNotBlank() }.ifEmpty { payload.skippedRootCauses },
                    crossMetricInsights = ai.crossMetricInsights.filter { it.isNotBlank() }.ifEmpty { payload.crossMetricInsights },
                    nextPeriodActionPlan = ai.nextPeriodActionPlan.filter { it.isNotBlank() }.ifEmpty { payload.nextPeriodActionPlan }
                )
                persistReport(type, enriched)
                updatedCount++
            }
        }
        updatedCount
    }

    private suspend fun computeMonthNodeOnly(yearMonth: YearMonth): PeriodRollupNode {
        val start = yearMonth.atDay(1)
        val end = yearMonth.atEndOfMonth()
        val key = DrivePathBuilder.periodKeyForMonthly(yearMonth)
        val weeklyNodes = mutableListOf<PeriodRollupNode>()

        var monday = start.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        while (!monday.isAfter(end)) {
            val sunday = monday.plusDays(6)
            val weekKey = DrivePathBuilder.periodKeyForIsoWeek(monday)
            val existingWeekly = db.reportRecordDao().getByPeriod(ReportPeriodType.WEEKLY.name, weekKey)
            val decoded = existingWeekly?.let { decodeRollupNode(it.structuredReportJson) }
            val node = if (decoded != null && decoded.daysCount > 0) {
                decoded
            } else {
                val weekDays = db.dailySummaryDao().getRange(monday.toString(), sunday.toString())
                    .map { sanitizeDailyRollup(decodeDailyRollup(it)) }
                RollupMath.aggregateDailyIntoWeekly(weekKey, monday.toString(), sunday.toString(), weekDays)
            }
            if (node.daysCount > 0) weeklyNodes += node
            monday = monday.plusWeeks(1)
        }

        return RollupMath.aggregateChildNodes(key, start.toString(), end.toString(), weeklyNodes)
    }

    private suspend fun enrichWithAiOrFallback(
        base: StructuredReportPayload,
        settings: AppSettings,
        skippedReasons: List<String>
    ): StructuredReportPayload {
        val lang = AppLanguage.fromCode(base.languageCode)
        val det = buildDeterministicCritique(base, skippedReasons, lang)

        val aiResult = callAiForNarrative(base, settings)
        return if (aiResult.isSuccess) {
            val ai = aiResult.getOrThrow()
            base.copy(
                aiNarrativePending = false,
                executiveSummary = ai.executiveSummary.trim(),
                topWins = ai.topWins.filter { it.isNotBlank() }.ifEmpty { det.topWins },
                timeLeaks = ai.timeLeaks.filter { it.isNotBlank() }.ifEmpty { det.timeLeaks },
                skippedRootCauses = ai.skippedRootCauses.filter { it.isNotBlank() }.ifEmpty { det.skippedRootCauses },
                crossMetricInsights = ai.crossMetricInsights.filter { it.isNotBlank() }.ifEmpty { det.crossMetricInsights },
                nextPeriodActionPlan = ai.nextPeriodActionPlan.filter { it.isNotBlank() }.ifEmpty { det.nextPeriodActionPlan }
            )
        } else {
            base.copy(
                aiNarrativePending = true,
                executiveSummary = det.executiveSummary,
                topWins = det.topWins,
                timeLeaks = det.timeLeaks,
                skippedRootCauses = det.skippedRootCauses,
                crossMetricInsights = det.crossMetricInsights,
                nextPeriodActionPlan = det.nextPeriodActionPlan,
                deterministicNote = aiResult.exceptionOrNull()?.message.orEmpty()
            )
        }
    }

    private suspend fun callAiForNarrative(
        payload: StructuredReportPayload,
        settings: AppSettings
    ): Result<AiReportNarrativeResponse> {
        val langName = when (settings.language) {
            AppLanguage.UZ -> "Uzbek (Latin script)"
            AppLanguage.RU -> "Russian"
            AppLanguage.EN -> "English"
        }

        val systemPrompt = """
            You are DayLens AI, an honest, analytical personal productivity & health coach.
            Respond strictly in $langName.
            NEVER invent or alter numeric scores — use ONLY the deterministic metrics provided.
            Return ONLY a valid JSON object matching this exact schema:
            {
              "executiveSummary": "3-5 crisp, honest sentences assessing performance, trend vs previous period, and key driver",
              "topWins": ["2-4 concrete wins backed by numbers"],
              "timeLeaks": ["2-4 specific time leaks or distraction risks"],
              "skippedRootCauses": ["1-4 likely root causes for skipped tasks"],
              "crossMetricInsights": ["2-3 insights linking sleep, screen time, steps, and score"],
              "nextPeriodActionPlan": ["3-5 specific, measurable actions for next period"]
            }
        """.trimIndent()

        val condensedPrompt = buildAiUserPrompt(payload, settings)
        return aiRouter.completeValidatedJson(
            systemPrompt = systemPrompt,
            userPrompt = condensedPrompt,
            serializer = AiReportNarrativeResponse.serializer(),
            validator = { resp ->
                require(resp.executiveSummary.isNotBlank()) { "executiveSummary cannot be blank" }
            }
        )
    }

    private fun buildAiUserPrompt(p: StructuredReportPayload, settings: AppSettings): String {
        val sb = StringBuilder()
        sb.appendLine("Period: ${p.periodType} ${p.periodKey} (${p.startDate}..${p.endDate})")
        sb.appendLine("Deterministic Score: ${p.totalScore}/100 (prev=${p.previousScore ?: "none"}, delta=${p.scoreDelta})")
        sb.appendLine("Pillars: " + p.pillars.joinToString(", ") { "${it.label}=${"%.1f".format(it.score)}/${it.maxPts}" })
        sb.appendLine("Tasks: done=${p.completedTasks}/${p.plannedTasks} (${p.planCompletionPercent}%), skipped=${p.skippedTasks}")
        sb.appendLine("Screen: total=${p.totalScreenMinutes}m, prod=${p.productiveScreenMinutes}m, neutral=${p.neutralScreenMinutes}m, dist=${p.distractingScreenMinutes}m, lateNight=${p.lateNightMinutes}m (distLimit=${settings.distractingLimitMinutes}m)")
        sb.appendLine("Health: steps=${p.steps} (goal ${p.stepGoal}), sleep=${p.sleepMinutes}m (goal ${p.sleepGoalMinutes}m), workouts=${p.workoutMinutes}m")
        sb.appendLine("Correlations (r): sleepVsScore=${p.correlations.sleepVsScore}, distVsScore=${p.correlations.distractionVsScore}, stepsVsScore=${p.correlations.stepsVsScore}")
        if (p.topApps.isNotEmpty()) {
            sb.appendLine("Top apps: " + p.topApps.take(6).joinToString(", ") { "${it.label} ${it.minutes}m [${it.category}]" })
        }
        if (p.planVsActualRows.isNotEmpty()) {
            sb.appendLine("Daily timeline highlights (up to 12):")
            p.planVsActualRows.take(12).forEach { r ->
                val reason = if (r.skipReason.isNotBlank()) " reason=${r.skipReason}" else ""
                sb.appendLine("- ${r.timeWindow} | plan=${r.plannedTitle ?: "-"} (${r.plannedMinutes}m) | actual=${r.actualTitle ?: "-"} (${r.actualMinutes}m) | ${r.alignmentStatus}$reason")
            }
        }
        if (p.subPeriodRows.isNotEmpty()) {
            sb.appendLine("Best: ${p.bestPeriodLabel} (${p.bestPeriodScore}), Worst: ${p.worstPeriodLabel} (${p.worstPeriodScore})")
            sb.appendLine("Sub-period roll-ups:")
            p.subPeriodRows.forEach { s ->
                sb.appendLine("- ${s.periodKey}: score=${s.score}, prod=${s.productiveMinutes}m, dist=${s.distractingMinutes}m, steps=${s.steps}, sleep=${s.sleepMinutes}m, tasks=${s.completedTasks}/${s.plannedTasks}")
            }
        }
        if (p.rollupNode != null && p.rollupNode.topSkippedReasons.isNotEmpty()) {
            sb.appendLine("Top skipped reasons: " + p.rollupNode.topSkippedReasons.joinToString("; "))
        }
        return sb.toString()
    }

    private fun buildDeterministicCritique(
        p: StructuredReportPayload,
        skippedReasons: List<String>,
        lang: AppLanguage
    ): AiReportNarrativeResponse {
        val deltaPhrase = when {
            p.previousPeriodKey == null -> when (lang) {
                AppLanguage.UZ -> "bu boshlang'ich tayanch davr hisoblanadi."
                AppLanguage.RU -> "это базовый отчётный период."
                AppLanguage.EN -> "this serves as your baseline period."
            }
            p.scoreDelta > 0 -> when (lang) {
                AppLanguage.UZ -> "oldingi davrga (${p.previousPeriodKey}) nisbatan +${p.scoreDelta} ball o'sish kuzatildi."
                AppLanguage.RU -> "рост на +${p.scoreDelta} баллов относительно ${p.previousPeriodKey}."
                AppLanguage.EN -> "up +${p.scoreDelta} points vs ${p.previousPeriodKey}."
            }
            p.scoreDelta < 0 -> when (lang) {
                AppLanguage.UZ -> "oldingi davrga (${p.previousPeriodKey}) nisbatan ${p.scoreDelta} ball pasayish qayd etildi."
                AppLanguage.RU -> "снижение на ${p.scoreDelta} баллов относительно ${p.previousPeriodKey}."
                AppLanguage.EN -> "down ${p.scoreDelta} points vs ${p.previousPeriodKey}."
            }
            else -> when (lang) {
                AppLanguage.UZ -> "ball oldingi davr (${p.previousPeriodKey}) bilan bir xil."
                AppLanguage.RU -> "результат на уровне ${p.previousPeriodKey}."
                AppLanguage.EN -> "flat compared to ${p.previousPeriodKey}."
            }
        }

        val summary = when (lang) {
            AppLanguage.UZ -> "${p.periodKey} davri uchun yakuniy ball ${p.totalScore}/100 — $deltaPhrase Rejalashtirilgan vazifalarning ${p.completedTasks}/${p.plannedTasks} qismi (${p.planCompletionPercent}%) bajarildi. Chalg'ituvchi ekran vaqti ${Formatters.formatMinutes(p.distractingScreenMinutes)}, tungi foydalanish ${Formatters.formatMinutes(p.lateNightMinutes)}, uyqu ${Formatters.formatMinutes(p.sleepMinutes)} ni tashkil qildi."
            AppLanguage.RU -> "Итоговый балл за ${p.periodKey}: ${p.totalScore}/100 — $deltaPhrase Выполнено задач: ${p.completedTasks}/${p.plannedTasks} (${p.planCompletionPercent}%). Отвлекающее экранное время: ${Formatters.formatMinutes(p.distractingScreenMinutes)}, ночное: ${Formatters.formatMinutes(p.lateNightMinutes)}, сон: ${Formatters.formatMinutes(p.sleepMinutes)}."
            AppLanguage.EN -> "Overall score for ${p.periodKey} is ${p.totalScore}/100 — $deltaPhrase Task completion hit ${p.completedTasks}/${p.plannedTasks} (${p.planCompletionPercent}%). Distracting screen time totaled ${Formatters.formatMinutes(p.distractingScreenMinutes)}, late-night usage ${Formatters.formatMinutes(p.lateNightMinutes)}, and sleep ${Formatters.formatMinutes(p.sleepMinutes)}."
        }

        val wins = mutableListOf<String>()
        if (p.planCompletionPercent >= 70) {
            wins += when (lang) {
                AppLanguage.UZ -> "Reja bajarilishi yuqori: ${p.planCompletionPercent}% (${p.completedTasks}/${p.plannedTasks})."
                AppLanguage.RU -> "Высокое выполнение плана: ${p.planCompletionPercent}% (${p.completedTasks}/${p.plannedTasks})."
                AppLanguage.EN -> "Strong plan execution: ${p.planCompletionPercent}% (${p.completedTasks}/${p.plannedTasks})."
            }
        }
        if (p.steps >= p.stepGoal) {
            wins += when (lang) {
                AppLanguage.UZ -> "Qadam maqsadi bajarildi: ${p.steps} / ${p.stepGoal}."
                AppLanguage.RU -> "Цель по шагам выполнена: ${p.steps} / ${p.stepGoal}."
                AppLanguage.EN -> "Step goal hit: ${p.steps} / ${p.stepGoal}."
            }
        }
        if (p.sleepMinutes >= p.sleepGoalMinutes) {
            wins += when (lang) {
                AppLanguage.UZ -> "Uyqu me'yorda: ${Formatters.formatMinutes(p.sleepMinutes)}."
                AppLanguage.RU -> "Сон в норме: ${Formatters.formatMinutes(p.sleepMinutes)}."
                AppLanguage.EN -> "Sleep target met: ${Formatters.formatMinutes(p.sleepMinutes)}."
            }
        }
        if (p.bestPeriodLabel != "-" && p.subPeriodRows.isNotEmpty()) {
            wins += when (lang) {
                AppLanguage.UZ -> "Eng kuchli davr: ${p.bestPeriodLabel} (${p.bestPeriodScore}/100)."
                AppLanguage.RU -> "Самый сильный период: ${p.bestPeriodLabel} (${p.bestPeriodScore}/100)."
                AppLanguage.EN -> "Peak period: ${p.bestPeriodLabel} (${p.bestPeriodScore}/100)."
            }
        }
        if (wins.isEmpty()) {
            wins += when (lang) {
                AppLanguage.UZ -> "Ma'lumotlar tizimli qayd etildi (${p.totalScore}/100)."
                AppLanguage.RU -> "Метрики зафиксированы (${p.totalScore}/100) — это основа для роста."
                AppLanguage.EN -> "Consistent tracking maintained (${p.totalScore}/100) as a foundation to build on."
            }
        }

        val leaks = mutableListOf<String>()
        if (p.distractingScreenMinutes > 0) {
            leaks += when (lang) {
                AppLanguage.UZ -> "Chalg'ituvchi ilovalar: ${Formatters.formatMinutes(p.distractingScreenMinutes)}."
                AppLanguage.RU -> "Отвлекающие приложения: ${Formatters.formatMinutes(p.distractingScreenMinutes)}."
                AppLanguage.EN -> "Distracting app usage: ${Formatters.formatMinutes(p.distractingScreenMinutes)}."
            }
        }
        if (p.lateNightMinutes > 10) {
            leaks += when (lang) {
                AppLanguage.UZ -> "Tungi ekran vaqti: ${Formatters.formatMinutes(p.lateNightMinutes)} (uyqu sifatiga salbiy ta'sir)."
                AppLanguage.RU -> "Ночной экран: ${Formatters.formatMinutes(p.lateNightMinutes)} (риск для качества сна)."
                AppLanguage.EN -> "Late-night screen usage: ${Formatters.formatMinutes(p.lateNightMinutes)} (impacts sleep quality)."
            }
        }
        if (p.peakDistractingHour in 0..23) {
            leaks += when (lang) {
                AppLanguage.UZ -> "Eng ko'p chalg'ish soati: %02d:00.".format(p.peakDistractingHour)
                AppLanguage.RU -> "Пиковый час отвлечений: %02d:00.".format(p.peakDistractingHour)
                AppLanguage.EN -> "Peak distraction hour: %02d:00.".format(p.peakDistractingHour)
            }
        }
        if (p.worstPeriodLabel != "-" && p.subPeriodRows.size >= 2) {
            leaks += when (lang) {
                AppLanguage.UZ -> "Eng zaif davr: ${p.worstPeriodLabel} (${p.worstPeriodScore}/100)."
                AppLanguage.RU -> "Самый слабый период: ${p.worstPeriodLabel} (${p.worstPeriodScore}/100)."
                AppLanguage.EN -> "Weakest period: ${p.worstPeriodLabel} (${p.worstPeriodScore}/100)."
            }
        }

        val rootCauses = if (skippedReasons.isNotEmpty()) {
            skippedReasons.take(5)
        } else if (p.skippedTasks > 0) {
            listOf(
                when (lang) {
                    AppLanguage.UZ -> "${p.skippedTasks} ta vazifa o'tkazib yuborildi, sababi ko'rsatilmagan."
                    AppLanguage.RU -> "Пропущено задач: ${p.skippedTasks} (причины не указаны)."
                    AppLanguage.EN -> "${p.skippedTasks} task(s) were skipped without a logged reason."
                }
            )
        } else {
            listOf(
                when (lang) {
                    AppLanguage.UZ -> "Qoldirilgan vazifalar qayd etilmadi."
                    AppLanguage.RU -> "Пропусков задач не зафиксировано."
                    AppLanguage.EN -> "No skipped tasks recorded."
                }
            )
        }

        val insights = buildCorrelationInsights(p.correlations, lang)
        val actions = buildDeterministicActions(p, lang)

        return AiReportNarrativeResponse(
            executiveSummary = summary,
            topWins = wins,
            timeLeaks = leaks.ifEmpty {
                listOf(
                    when (lang) {
                        AppLanguage.UZ -> "Sezilarli vaqt yo'qotishlari aniqlanmadi."
                        AppLanguage.RU -> "Значимых утечек времени не обнаружено."
                        AppLanguage.EN -> "No major time leaks detected."
                    }
                )
            },
            skippedRootCauses = rootCauses,
            crossMetricInsights = insights,
            nextPeriodActionPlan = actions
        )
    }

    private fun buildCorrelationInsights(c: CorrelationMetrics, lang: AppLanguage): List<String> = listOf(
        when (lang) {
            AppLanguage.UZ -> "Uyqu va ball: r=${"%.2f".format(c.sleepVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.sleepVsScore, lang)})."
            AppLanguage.RU -> "Сон и балл: r=${"%.2f".format(c.sleepVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.sleepVsScore, lang)})."
            AppLanguage.EN -> "Sleep vs Score: r=${"%.2f".format(c.sleepVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.sleepVsScore, lang)})."
        },
        when (lang) {
            AppLanguage.UZ -> "Chalg'ituvchi ekran vaqti va ball: r=${"%.2f".format(c.distractionVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.distractionVsScore, lang)})."
            AppLanguage.RU -> "Отвлечения и балл: r=${"%.2f".format(c.distractionVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.distractionVsScore, lang)})."
            AppLanguage.EN -> "Distracting Screen Time vs Score: r=${"%.2f".format(c.distractionVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.distractionVsScore, lang)})."
        },
        when (lang) {
            AppLanguage.UZ -> "Qadamlar va ball: r=${"%.2f".format(c.stepsVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.stepsVsScore, lang)})."
            AppLanguage.RU -> "Шаги и балл: r=${"%.2f".format(c.stepsVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.stepsVsScore, lang)})."
            AppLanguage.EN -> "Steps vs Score: r=${"%.2f".format(c.stepsVsScore)} (${ReportMarkdownRenderer.describeCorrelation(c.stepsVsScore, lang)})."
        }
    )

    private fun buildDeterministicActions(p: StructuredReportPayload, lang: AppLanguage): List<String> {
        val actions = mutableListOf<String>()
        if (p.lateNightMinutes > 15) {
            actions += when (lang) {
                AppLanguage.UZ -> "Tungi oynadan 20 daqiqa oldin telefonni zaryadkaga qo'yish (maqsad: ≤10m tungi ekran)."
                AppLanguage.RU -> "Убирать телефон за 20 минут до ночного окна (цель: ≤10 мин ночью)."
                AppLanguage.EN -> "Park your phone 20m before late-night hours (target: ≤10m late-night screen time)."
            }
        }
        if (p.planCompletionPercent < 75) {
            actions += when (lang) {
                AppLanguage.UZ -> "Rejaga 1-2 ta kamroq, lekin muhim vazifa qo'yib, oraliqlarda 15 daqiqa tanaffus qoldirish."
                AppLanguage.RU -> "Планировать на 1–2 задачи меньше, добавляя буферы по 15 минут между блоками."
                AppLanguage.EN -> "Trim 1–2 low-priority blocks and insert 15m recovery buffers to push completion above 80%."
            }
        }
        if (p.steps < p.stepGoal) {
            val missing = p.stepGoal - p.steps
            actions += when (lang) {
                AppLanguage.UZ -> "Kunlik maqsadga yetish uchun qo'shimcha ~$missing qadam (15-20 daqiqa yurish) qo'shish."
                AppLanguage.RU -> "Добавить ~$missing шагов (15–20 мин прогулки) для достижения цели."
                AppLanguage.EN -> "Add ~$missing steps via a 15–20m walk to close your step goal gap."
            }
        }
        if (actions.isEmpty()) {
            actions += when (lang) {
                AppLanguage.UZ -> "Joriy intizom va uyqu jadvalini saqlab qolib, eng muhim chuqur ish blokini ertalabga belgilash."
                AppLanguage.RU -> "Сохранить текущий темп сна и дисциплины, защитив утренний блок глубокой работы."
                AppLanguage.EN -> "Protect your current sleep and discipline rhythm and lock in your top deep-work block first thing."
            }
        }
        return actions
    }

    private suspend fun persistReport(
        periodType: ReportPeriodType,
        payload: StructuredReportPayload
    ): ReportRecordEntity {
        val baseDir = File(context.filesDir, "reports/${periodType.folderName}")
        if (!baseDir.exists()) baseDir.mkdirs()

        val baseName = DrivePathBuilder.reportBaseFileName(payload.periodKey)
        val mdFile = File(baseDir, "$baseName.md")
        val jsonFile = File(baseDir, "$baseName.json")
        val pdfFile = File(baseDir, "$baseName.pdf")

        val jsonText = json.encodeToString(StructuredReportPayload.serializer(), payload)
        val markdownText = ReportMarkdownRenderer.render(payload)

        jsonFile.writeText(jsonText, Charsets.UTF_8)
        mdFile.writeText(markdownText, Charsets.UTF_8)
        pdfGenerator.generate(payload, pdfFile)

        val existing = db.reportRecordDao().getByPeriod(periodType.name, payload.periodKey)
        val syncStatus = if (payload.isPrivateDay) SyncStatus.SKIPPED_PRIVATE.name else SyncStatus.PENDING.name
        val now = System.currentTimeMillis()

        val entity = ReportRecordEntity(
            id = existing?.id ?: 0L,
            periodType = periodType.name,
            periodKey = payload.periodKey,
            startDate = payload.startDate,
            endDate = payload.endDate,
            totalScore = payload.totalScore,
            scoreDelta = payload.scoreDelta,
            aiNarrative = payload.executiveSummary,
            aiNarrativePending = payload.aiNarrativePending,
            structuredReportJson = jsonText,
            markdownPath = mdFile.absolutePath,
            jsonPath = jsonFile.absolutePath,
            pdfPath = pdfFile.absolutePath,
            drivePdfId = existing?.drivePdfId,
            driveMdId = existing?.driveMdId,
            driveJsonId = existing?.driveJsonId,
            syncStatus = syncStatus,
            lastSyncError = null,
            createdAtMs = existing?.createdAtMs ?: now,
            updatedAtMs = now
        )

        val insertedId = db.reportRecordDao().upsert(entity)
        val saved = entity.copy(id = if (existing != null && existing.id > 0L) existing.id else insertedId)
        onReportSavedCallback?.invoke(saved)
        return saved
    }

    private fun decodeDailyRollup(summary: DailySummaryEntity): CondensedDailyRollupJson {
        if (summary.summaryJson.isNotBlank() && summary.summaryJson != "{}") {
            runCatching {
                return json.decodeFromString(CondensedDailyRollupJson.serializer(), summary.summaryJson)
            }
        }
        return CondensedDailyRollupJson(
            date = summary.date,
            totalScore = summary.totalScore,
            planScore = summary.planScore,
            deepWorkScore = summary.deepWorkScore,
            digitalDisciplineScore = summary.digitalDisciplineScore,
            healthScore = summary.healthScore,
            consistencyScore = summary.consistencyScore,
            plannedCount = summary.totalPlanCount,
            completedCount = summary.completedPlanCount,
            skippedCount = summary.skippedPlanCount,
            skippedReasons = emptyList(),
            productiveMinutes = max(summary.productiveLogMinutes, (summary.productiveScreenMs / 60_000L).toInt()),
            totalScreenMinutes = (summary.totalScreenTimeMs / 60_000L).toInt(),
            distractingScreenMinutes = (summary.distractingScreenMs / 60_000L).toInt(),
            lateNightMinutes = (summary.lateNightScreenMs / 60_000L).toInt(),
            topApps = emptyList(),
            steps = summary.steps,
            sleepMinutes = summary.sleepMinutes,
            workoutMinutes = summary.workoutMinutes,
            avgEnergy = summary.avgEnergy,
            avgMood = summary.avgMood,
            isPrivateDay = summary.isPrivateDay
        )
    }

    private fun sanitizeDailyRollup(d: CondensedDailyRollupJson): CondensedDailyRollupJson {
        return if (d.isPrivateDay) d.copy(skippedReasons = emptyList(), topApps = emptyList()) else d
    }

    private fun decodeRollupNode(structuredJson: String): PeriodRollupNode? {
        if (structuredJson.isBlank() || structuredJson == "{}") return null
        return runCatching {
            json.decodeFromString(StructuredReportPayload.serializer(), structuredJson).rollupNode
        }.getOrNull()
    }

    private fun computeDailyCorrelations(summaries: List<DailySummaryEntity>): CorrelationMetrics {
        if (summaries.size < 2) return CorrelationMetrics(sampleSize = summaries.size)
        val scores = summaries.map { it.totalScore.toDouble() }
        val sleeps = summaries.map { it.sleepMinutes.toDouble() }
        val dists = summaries.map { (it.distractingScreenMs / 60_000L).toDouble() }
        val steps = summaries.map { it.steps.toDouble() }
        return CorrelationMetrics(
            sleepVsScore = RollupMath.pearsonCorrelation(sleeps, scores),
            distractionVsScore = RollupMath.pearsonCorrelation(dists, scores),
            stepsVsScore = RollupMath.pearsonCorrelation(steps, scores),
            sampleSize = summaries.size
        )
    }

    private fun aggregateTopAppsFromCondensed(days: List<CondensedDailyRollupJson>): List<AppUsageRow> {
        val pattern = Regex("""^(.+?)\s*\((\d+)m\)$""")
        val totals = mutableMapOf<String, Int>()
        days.filter { !it.isPrivateDay }.forEach { day ->
            day.topApps.forEach { entry ->
                val match = pattern.find(entry.trim())
                if (match != null) {
                    val name = match.groupValues[1].trim()
                    val mins = match.groupValues[2].toIntOrNull() ?: 0
                    totals[name] = (totals[name] ?: 0) + mins
                }
            }
        }
        return totals.entries
            .sortedByDescending { it.value }
            .take(8)
            .map { (label, mins) -> AppUsageRow(label = label, minutes = mins) }
    }
}
