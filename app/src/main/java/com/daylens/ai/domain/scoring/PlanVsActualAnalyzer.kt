package com.daylens.ai.domain.scoring

import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.PlanStatus
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class TimelineAlignmentStatus {
    ON_TRACK,
    COMPLETED_SHIFTED,
    PARTIAL_OVERLAP,
    SKIPPED,
    PENDING,
    UNPLANNED_PRODUCTIVE,
    UNPLANNED_DISTRACTION,
    UNPLANNED_NEUTRAL
}

@Serializable
data class TimelineComparisonRow(
    val timeWindow: String,
    val startEpochMs: Long,
    val plannedTitle: String?,
    val plannedMinutes: Int,
    val actualTitle: String?,
    val actualMinutes: Int,
    val category: String,
    val alignmentStatus: TimelineAlignmentStatus,
    val skipReason: String = "",
    val deltaMinutes: Int = 0
)

@Serializable
data class PlanVsActualSummary(
    val totalPlannedItems: Int,
    val completedItems: Int,
    val skippedItems: Int,
    val pendingItems: Int,
    val plannedTotalMinutes: Int,
    val completedPlannedMinutes: Int,
    val actualLoggedMinutes: Int,
    val completionPercent: Int,
    val skippedReasons: List<String>,
    val rows: List<TimelineComparisonRow>
)

object PlanVsActualAnalyzer {

    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun analyze(
        planItems: List<PlanItemEntity>,
        activityLogs: List<ActivityLogEntity>,
        zone: ZoneId = ZoneId.systemDefault()
    ): PlanVsActualSummary {
        val matchedLogIds = mutableSetOf<Long>()
        val rows = mutableListOf<TimelineComparisonRow>()

        var completedCount = 0
        var skippedCount = 0
        var pendingCount = 0
        var completedPlannedMinutes = 0
        val skipReasons = mutableListOf<String>()

        for (plan in planItems.sortedBy { it.startTimeMs }) {
            val status = PlanStatus.fromString(plan.status)
            val bestLog = findBestMatchingLog(plan, activityLogs, matchedLogIds)
            if (bestLog != null) {
                matchedLogIds += bestLog.id
            }

            val alignment = when (status) {
                PlanStatus.DONE -> {
                    completedCount++
                    completedPlannedMinutes += plan.durationMinutes
                    if (bestLog != null && abs(bestLog.startTimeMs - plan.startTimeMs) > 45 * 60_000L) {
                        TimelineAlignmentStatus.COMPLETED_SHIFTED
                    } else {
                        TimelineAlignmentStatus.ON_TRACK
                    }
                }
                PlanStatus.SKIPPED -> {
                    skippedCount++
                    if (plan.skipReason.isNotBlank()) {
                        skipReasons += "${plan.title}: ${plan.skipReason}"
                    }
                    TimelineAlignmentStatus.SKIPPED
                }
                PlanStatus.PENDING, PlanStatus.SNOOZED -> {
                    pendingCount++
                    if (bestLog != null) TimelineAlignmentStatus.PARTIAL_OVERLAP
                    else TimelineAlignmentStatus.PENDING
                }
            }

            val actualMinutes = when {
                bestLog != null -> bestLog.durationMinutes
                status == PlanStatus.DONE -> plan.durationMinutes
                else -> 0
            }

            rows += TimelineComparisonRow(
                timeWindow = formatWindow(plan.startTimeMs, plan.endTimeMs, zone),
                startEpochMs = plan.startTimeMs,
                plannedTitle = plan.title,
                plannedMinutes = plan.durationMinutes,
                actualTitle = bestLog?.title ?: if (status == PlanStatus.DONE) plan.title else null,
                actualMinutes = actualMinutes,
                category = plan.category,
                alignmentStatus = alignment,
                skipReason = plan.skipReason,
                deltaMinutes = actualMinutes - plan.durationMinutes
            )
        }

        // Unplanned logged activities
        for (log in activityLogs.sortedBy { it.startTimeMs }) {
            if (log.id in matchedLogIds) continue
            val unplannedStatus = when {
                ActivityCategories.isProductiveDeepWork(log.category) -> TimelineAlignmentStatus.UNPLANNED_PRODUCTIVE
                ActivityCategories.isWastedOrDistracting(log.category) -> TimelineAlignmentStatus.UNPLANNED_DISTRACTION
                else -> TimelineAlignmentStatus.UNPLANNED_NEUTRAL
            }
            rows += TimelineComparisonRow(
                timeWindow = formatWindow(log.startTimeMs, log.endTimeMs, zone),
                startEpochMs = log.startTimeMs,
                plannedTitle = null,
                plannedMinutes = 0,
                actualTitle = log.title,
                actualMinutes = log.durationMinutes,
                category = log.category,
                alignmentStatus = unplannedStatus,
                deltaMinutes = log.durationMinutes
            )
        }

        val sortedRows = rows.sortedBy { it.startEpochMs }
        val totalPlanned = planItems.size
        val completionPct = if (totalPlanned > 0) {
            ((completedCount * 100.0) / totalPlanned).toInt().coerceIn(0, 100)
        } else {
            0
        }

        return PlanVsActualSummary(
            totalPlannedItems = totalPlanned,
            completedItems = completedCount,
            skippedItems = skippedCount,
            pendingItems = pendingCount,
            plannedTotalMinutes = planItems.sumOf { it.durationMinutes },
            completedPlannedMinutes = completedPlannedMinutes,
            actualLoggedMinutes = activityLogs.sumOf { it.durationMinutes },
            completionPercent = completionPct,
            skippedReasons = skipReasons,
            rows = sortedRows
        )
    }

    private fun findBestMatchingLog(
        plan: PlanItemEntity,
        logs: List<ActivityLogEntity>,
        alreadyMatched: Set<Long>
    ): ActivityLogEntity? {
        return logs
            .filter { it.id !in alreadyMatched }
            .mapNotNull { log ->
                val overlapMin = overlapMinutes(plan.startTimeMs, plan.endTimeMs, log.startTimeMs, log.endTimeMs)
                val sameCategory = plan.category.equals(log.category, ignoreCase = true)
                val titleSimilarity = tokenOverlapScore(plan.title, log.title)
                val score = (overlapMin * 2) + (if (sameCategory) 25 else 0) + (titleSimilarity * 40).toInt()
                if (overlapMin >= 10 || titleSimilarity >= 0.45f) log to score else null
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun overlapMinutes(s1: Long, e1: Long, s2: Long, e2: Long): Int {
        val start = max(s1, s2)
        val end = min(e1, e2)
        return if (end > start) ((end - start) / 60_000L).toInt() else 0
    }

    private fun tokenOverlapScore(a: String, b: String): Float {
        val tokensA = a.lowercase().split(Regex("""\W+""")).filter { it.length > 2 }.toSet()
        val tokensB = b.lowercase().split(Regex("""\W+""")).filter { it.length > 2 }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
        val inter = tokensA.intersect(tokensB).size
        return inter.toFloat() / min(tokensA.size, tokensB.size).toFloat()
    }

    private fun formatWindow(startMs: Long, endMs: Long, zone: ZoneId): String {
        val s = Instant.ofEpochMilli(startMs).atZone(zone).toLocalTime().format(TIME_FMT)
        val e = Instant.ofEpochMilli(endMs).atZone(zone).toLocalTime().format(TIME_FMT)
        return "$s–$e"
    }
}
