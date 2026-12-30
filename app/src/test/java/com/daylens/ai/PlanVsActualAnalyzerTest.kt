package com.daylens.ai

import com.daylens.ai.data.local.ActivityLogEntity
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.PlanPriority
import com.daylens.ai.domain.model.PlanStatus
import com.daylens.ai.domain.scoring.PlanVsActualAnalyzer
import com.daylens.ai.domain.scoring.TimelineAlignmentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PlanVsActualAnalyzerTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private val testDate: LocalDate = LocalDate.of(2026, 12, 30)

    private fun epochUtc(hour: Int, minute: Int): Long =
        testDate.atTime(hour, minute).atZone(utc).toInstant().toEpochMilli()

    @Test
    fun analyze_classifiesOnTrackShiftedSkippedUnplannedAndComputesDeltas() {
        val plans = listOf(
            // 1) Exact overlap -> ON_TRACK
            PlanItemEntity(
                id = 1L,
                date = testDate.toString(),
                title = "Algorithms Study",
                startTimeMs = epochUtc(8, 0),
                endTimeMs = epochUtc(9, 30),
                durationMinutes = 90,
                priority = PlanPriority.HIGH.name,
                category = ActivityCategories.STUDY,
                status = PlanStatus.DONE.name
            ),
            // 2) Shifted > 45m -> COMPLETED_SHIFTED (planned 10:00, done at 13:00 for 75m)
            PlanItemEntity(
                id = 2L,
                date = testDate.toString(),
                title = "Operating Systems Lecture",
                startTimeMs = epochUtc(10, 0),
                endTimeMs = epochUtc(11, 0),
                durationMinutes = 60,
                priority = PlanPriority.MEDIUM.name,
                category = ActivityCategories.STUDY,
                status = PlanStatus.DONE.name
            ),
            // 3) SKIPPED with skip reason
            PlanItemEntity(
                id = 3L,
                date = testDate.toString(),
                title = "Linear Algebra Practice",
                startTimeMs = epochUtc(11, 30),
                endTimeMs = epochUtc(12, 30),
                durationMinutes = 60,
                priority = PlanPriority.MEDIUM.name,
                category = ActivityCategories.STUDY,
                status = PlanStatus.SKIPPED.name,
                skipReason = "Doctor appointment"
            ),
            // 4) PENDING with no matching log
            PlanItemEntity(
                id = 4L,
                date = testDate.toString(),
                title = "Evening Review",
                startTimeMs = epochUtc(19, 0),
                endTimeMs = epochUtc(20, 0),
                durationMinutes = 60,
                priority = PlanPriority.LOW.name,
                category = ActivityCategories.STUDY,
                status = PlanStatus.PENDING.name
            )
        )

        val logs = listOf(
            ActivityLogEntity(
                id = 101L,
                date = testDate.toString(),
                title = "Algorithms Study",
                startTimeMs = epochUtc(8, 0),
                endTimeMs = epochUtc(9, 30),
                durationMinutes = 90,
                category = ActivityCategories.STUDY
            ),
            ActivityLogEntity(
                id = 102L,
                date = testDate.toString(),
                title = "Operating Systems Lecture",
                startTimeMs = epochUtc(13, 0),
                endTimeMs = epochUtc(14, 15),
                durationMinutes = 75,
                category = ActivityCategories.STUDY
            ),
            ActivityLogEntity(
                id = 103L,
                date = testDate.toString(),
                title = "Kotlin Side Project",
                startTimeMs = epochUtc(15, 0),
                endTimeMs = epochUtc(16, 0),
                durationMinutes = 60,
                category = ActivityCategories.CODING
            ),
            ActivityLogEntity(
                id = 104L,
                date = testDate.toString(),
                title = "TikTok Reels",
                startTimeMs = epochUtc(21, 0),
                endTimeMs = epochUtc(21, 45),
                durationMinutes = 45,
                category = ActivityCategories.WASTED
            )
        )

        val summary = PlanVsActualAnalyzer.analyze(plans, logs, zone = utc)

        assertEquals(4, summary.totalPlannedItems)
        assertEquals(2, summary.completedItems)
        assertEquals(1, summary.skippedItems)
        assertEquals(1, summary.pendingItems)
        assertEquals(50, summary.completionPercent)
        assertEquals(270, summary.plannedTotalMinutes)
        assertEquals(150, summary.completedPlannedMinutes)
        assertEquals(270, summary.actualLoggedMinutes)
        assertEquals(listOf("Linear Algebra Practice: Doctor appointment"), summary.skippedReasons)

        assertEquals(6, summary.rows.size)

        val onTrack = summary.rows.first { it.plannedTitle == "Algorithms Study" }
        assertEquals(TimelineAlignmentStatus.ON_TRACK, onTrack.alignmentStatus)
        assertEquals("08:00–09:30", onTrack.timeWindow)
        assertEquals(90, onTrack.plannedMinutes)
        assertEquals(90, onTrack.actualMinutes)
        assertEquals(0, onTrack.deltaMinutes)

        val shifted = summary.rows.first { it.plannedTitle == "Operating Systems Lecture" }
        assertEquals(TimelineAlignmentStatus.COMPLETED_SHIFTED, shifted.alignmentStatus)
        assertEquals("10:00–11:00", shifted.timeWindow)
        assertEquals(60, shifted.plannedMinutes)
        assertEquals(75, shifted.actualMinutes)
        assertEquals(15, shifted.deltaMinutes)

        val skipped = summary.rows.first { it.plannedTitle == "Linear Algebra Practice" }
        assertEquals(TimelineAlignmentStatus.SKIPPED, skipped.alignmentStatus)
        assertEquals(0, skipped.actualMinutes)
        assertEquals(-60, skipped.deltaMinutes)
        assertEquals("Doctor appointment", skipped.skipReason)

        val pending = summary.rows.first { it.plannedTitle == "Evening Review" }
        assertEquals(TimelineAlignmentStatus.PENDING, pending.alignmentStatus)
        assertNull(pending.actualTitle)
        assertEquals(0, pending.actualMinutes)
        assertEquals(-60, pending.deltaMinutes)

        val unplannedProductive = summary.rows.first { it.actualTitle == "Kotlin Side Project" }
        assertEquals(TimelineAlignmentStatus.UNPLANNED_PRODUCTIVE, unplannedProductive.alignmentStatus)
        assertEquals("15:00–16:00", unplannedProductive.timeWindow)
        assertNull(unplannedProductive.plannedTitle)
        assertEquals(0, unplannedProductive.plannedMinutes)
        assertEquals(60, unplannedProductive.deltaMinutes)

        val unplannedDistraction = summary.rows.first { it.actualTitle == "TikTok Reels" }
        assertEquals(TimelineAlignmentStatus.UNPLANNED_DISTRACTION, unplannedDistraction.alignmentStatus)
        assertEquals("21:00–21:45", unplannedDistraction.timeWindow)
        assertNull(unplannedDistraction.plannedTitle)
        assertEquals(0, unplannedDistraction.plannedMinutes)
        assertEquals(45, unplannedDistraction.deltaMinutes)

        // Verify chronological sort order by startEpochMs
        assertTrue(
            summary.rows.zipWithNext().all { (a, b) -> a.startEpochMs <= b.startEpochMs }
        )
    }

    @Test
    fun analyze_emptyPlanListWithLogs_returnsZeroCompletionPercentAndUnplannedRows() {
        val logs = listOf(
            ActivityLogEntity(
                id = 1L,
                date = testDate.toString(),
                title = "Morning Run",
                startTimeMs = epochUtc(7, 0),
                endTimeMs = epochUtc(7, 30),
                durationMinutes = 30,
                category = ActivityCategories.GYM
            )
        )

        val summary = PlanVsActualAnalyzer.analyze(emptyList(), logs, zone = utc)

        assertEquals(0, summary.totalPlannedItems)
        assertEquals(0, summary.completionPercent)
        assertEquals(30, summary.actualLoggedMinutes)
        assertEquals(1, summary.rows.size)
        assertEquals(TimelineAlignmentStatus.UNPLANNED_NEUTRAL, summary.rows.first().alignmentStatus)
    }
}
