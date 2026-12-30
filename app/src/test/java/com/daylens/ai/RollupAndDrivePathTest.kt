package com.daylens.ai

import com.daylens.ai.data.drive.DrivePathBuilder
import com.daylens.ai.data.repository.CondensedDailyRollupJson
import com.daylens.ai.domain.model.ReportPeriodType
import com.daylens.ai.domain.report.PeriodRollupNode
import com.daylens.ai.domain.report.RollupMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class RollupAndDrivePathTest {

    @Test
    fun aggregateDailyIntoWeekly_computesAveragesTotalsRedactsPrivateAndCorrelations() {
        val days = listOf(
            CondensedDailyRollupJson(
                date = "2026-12-21",
                totalScore = 40,
                planScore = 10f,
                deepWorkScore = 8f,
                digitalDisciplineScore = 5f,
                healthScore = 9f,
                consistencyScore = 8f,
                plannedCount = 4,
                completedCount = 1,
                skippedCount = 2,
                skippedReasons = listOf("Math homework: tired"),
                productiveMinutes = 60,
                totalScreenMinutes = 340,
                distractingScreenMinutes = 180,
                lateNightMinutes = 60,
                topApps = listOf("TikTok (120m)"),
                steps = 3000,
                sleepMinutes = 320,
                workoutMinutes = 0,
                avgEnergy = 2.0f,
                avgMood = 2.5f,
                isPrivateDay = false
            ),
            CondensedDailyRollupJson(
                date = "2026-12-22",
                totalScore = 50,
                planScore = 15f,
                deepWorkScore = 10f,
                digitalDisciplineScore = 8f,
                healthScore = 9f,
                consistencyScore = 8f,
                plannedCount = 4,
                completedCount = 2,
                skippedCount = 1,
                skippedReasons = listOf("Reading: late bus"),
                productiveMinutes = 90,
                totalScreenMinutes = 290,
                distractingScreenMinutes = 140,
                lateNightMinutes = 40,
                topApps = emptyList(),
                steps = 4500,
                sleepMinutes = 360,
                workoutMinutes = 15,
                avgEnergy = 2.5f,
                avgMood = 3.0f,
                isPrivateDay = false
            ),
            CondensedDailyRollupJson(
                date = "2026-12-23",
                totalScore = 60,
                planScore = 18f,
                deepWorkScore = 15f,
                digitalDisciplineScore = 10f,
                healthScore = 9f,
                consistencyScore = 8f,
                plannedCount = 3,
                completedCount = 2,
                skippedCount = 1,
                skippedReasons = emptyList(),
                productiveMinutes = 140,
                totalScreenMinutes = 250,
                distractingScreenMinutes = 110,
                lateNightMinutes = 25,
                topApps = emptyList(),
                steps = 6000,
                sleepMinutes = 390,
                workoutMinutes = 20,
                avgEnergy = 3.0f,
                avgMood = 3.2f,
                isPrivateDay = false
            ),
            CondensedDailyRollupJson(
                date = "2026-12-24",
                totalScore = 70,
                planScore = 21f,
                deepWorkScore = 18f,
                digitalDisciplineScore = 11f,
                healthScore = 10f,
                consistencyScore = 10f,
                plannedCount = 3,
                completedCount = 2,
                skippedCount = 1,
                skippedReasons = listOf("Secret private reason"),
                productiveMinutes = 180,
                totalScreenMinutes = 210,
                distractingScreenMinutes = 80,
                lateNightMinutes = 15,
                topApps = emptyList(),
                steps = 7500,
                sleepMinutes = 420,
                workoutMinutes = 30,
                avgEnergy = 3.5f,
                avgMood = 3.5f,
                isPrivateDay = true
            ),
            CondensedDailyRollupJson(
                date = "2026-12-25",
                totalScore = 80,
                planScore = 24f,
                deepWorkScore = 20f,
                digitalDisciplineScore = 12f,
                healthScore = 12f,
                consistencyScore = 12f,
                plannedCount = 4,
                completedCount = 3,
                skippedCount = 0,
                skippedReasons = emptyList(),
                productiveMinutes = 210,
                totalScreenMinutes = 180,
                distractingScreenMinutes = 60,
                lateNightMinutes = 5,
                topApps = emptyList(),
                steps = 9000,
                sleepMinutes = 450,
                workoutMinutes = 40,
                avgEnergy = 4.0f,
                avgMood = 4.0f,
                isPrivateDay = false
            ),
            CondensedDailyRollupJson(
                date = "2026-12-26",
                totalScore = 90,
                planScore = 27f,
                deepWorkScore = 23f,
                digitalDisciplineScore = 14f,
                healthScore = 13f,
                consistencyScore = 13f,
                plannedCount = 4,
                completedCount = 4,
                skippedCount = 0,
                skippedReasons = emptyList(),
                productiveMinutes = 240,
                totalScreenMinutes = 140,
                distractingScreenMinutes = 35,
                lateNightMinutes = 0,
                topApps = emptyList(),
                steps = 10500,
                sleepMinutes = 470,
                workoutMinutes = 45,
                avgEnergy = 4.5f,
                avgMood = 4.5f,
                isPrivateDay = false
            ),
            CondensedDailyRollupJson(
                date = "2026-12-27",
                totalScore = 96,
                planScore = 29f,
                deepWorkScore = 25f,
                digitalDisciplineScore = 14f,
                healthScore = 14f,
                consistencyScore = 14f,
                plannedCount = 5,
                completedCount = 5,
                skippedCount = 0,
                skippedReasons = emptyList(),
                productiveMinutes = 270,
                totalScreenMinutes = 120,
                distractingScreenMinutes = 20,
                lateNightMinutes = 0,
                topApps = emptyList(),
                steps = 12000,
                sleepMinutes = 500,
                workoutMinutes = 60,
                avgEnergy = 4.8f,
                avgMood = 4.8f,
                isPrivateDay = false
            )
        )

        val weekly = RollupMath.aggregateDailyIntoWeekly(
            weekKey = "2026-W52",
            startDate = "2026-12-21",
            endDate = "2026-12-27",
            days = days
        )

        assertEquals(7, weekly.daysCount)
        assertEquals(69, weekly.avgTotalScore) // 486 / 7 = 69.42 -> 69
        assertEquals("2026-12-27", weekly.bestPeriodLabel)
        assertEquals(96, weekly.bestPeriodScore)
        assertEquals("2026-12-21", weekly.worstPeriodLabel)
        assertEquals(40, weekly.worstPeriodScore)

        assertEquals(27, weekly.totalPlannedTasks)
        assertEquals(19, weekly.totalCompletedTasks)
        assertEquals(5, weekly.totalSkippedTasks)
        assertEquals(1190, weekly.totalProductiveMinutes)
        assertEquals(625, weekly.totalDistractingMinutes)
        assertEquals(210, weekly.totalWorkoutMinutes)

        // Private day's skippedReasons must be redacted; public day reasons remain
        assertTrue(weekly.topSkippedReasons.contains("Math homework: tired"))
        assertTrue(weekly.topSkippedReasons.contains("Reading: late bus"))
        assertFalse(weekly.topSkippedReasons.contains("Secret private reason"))

        // Monotonic positive correlations for sleep & steps; negative for distractions
        assertTrue("Expected positive sleep correlation, got ${weekly.sleepVsScoreCorrelation}", weekly.sleepVsScoreCorrelation > 0.9f)
        assertTrue("Expected positive steps correlation, got ${weekly.stepsVsScoreCorrelation}", weekly.stepsVsScoreCorrelation > 0.9f)
        assertTrue("Expected negative distraction correlation, got ${weekly.distractionVsScoreCorrelation}", weekly.distractionVsScoreCorrelation < -0.9f)
    }

    @Test
    fun aggregateChildNodes_rollsWeeklyIntoMonthlyAndMonthlyIntoYearly() {
        val weeklyNodes = (1..4).map { idx ->
            PeriodRollupNode(
                periodKey = "2026-W${48 + idx}",
                startDate = "2026-12-${(idx - 1) * 7 + 1}",
                endDate = "2026-12-${idx * 7}",
                daysCount = 7,
                avgTotalScore = 60 + idx * 5, // 65, 70, 75, 80
                avgPlanScore = 18f + idx,
                avgDeepWorkScore = 16f + idx,
                avgDigitalDisciplineScore = 10f,
                avgHealthScore = 10f,
                avgConsistencyScore = 10f,
                totalPlannedTasks = 20,
                totalCompletedTasks = 15,
                totalSkippedTasks = 3,
                totalProductiveMinutes = 1000 + idx * 100,
                totalScreenMinutes = 1400,
                totalDistractingMinutes = 500 - idx * 50,
                totalLateNightMinutes = 60,
                avgDailySteps = 7000 + idx * 500,
                avgSleepMinutes = 420 + idx * 10,
                totalWorkoutMinutes = 120,
                bestPeriodLabel = "Day",
                bestPeriodScore = 90,
                worstPeriodLabel = "Day",
                worstPeriodScore = 50,
                topSkippedReasons = listOf("Reason $idx", "Shared reason")
            )
        }

        val monthly = RollupMath.aggregateChildNodes(
            parentKey = "2026-12",
            startDate = "2026-12-01",
            endDate = "2026-12-31",
            children = weeklyNodes
        )

        assertEquals(28, monthly.daysCount)
        assertEquals(73, monthly.avgTotalScore) // (65+70+75+80)/4 = 72.5 -> 73
        assertEquals("2026-W52", monthly.bestPeriodLabel)
        assertEquals(80, monthly.bestPeriodScore)
        assertEquals("2026-W49", monthly.worstPeriodLabel)
        assertEquals(65, monthly.worstPeriodScore)
        assertEquals(5000, monthly.totalProductiveMinutes) // 1100+1200+1300+1400
        assertEquals(1500, monthly.totalDistractingMinutes) // 450+400+350+300
        assertEquals(480, monthly.totalWorkoutMinutes)
        assertEquals(5, monthly.topSkippedReasons.size) // Reason 1..4 + Shared reason (deduplicated)
        assertTrue(monthly.sleepVsScoreCorrelation > 0.9f)
        assertTrue(monthly.distractionVsScoreCorrelation < -0.9f)

        val monthDayCounts = listOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        val monthlyNodes = monthDayCounts.mapIndexed { idx, daysInMonth ->
            val monthNum = idx + 1
            PeriodRollupNode(
                periodKey = "2026-%02d".format(monthNum),
                startDate = "2026-%02d-01".format(monthNum),
                endDate = "2026-%02d-%02d".format(monthNum, daysInMonth),
                daysCount = daysInMonth,
                avgTotalScore = 65 + monthNum, // 66..77
                avgPlanScore = 20f,
                avgDeepWorkScore = 18f,
                avgDigitalDisciplineScore = 11f,
                avgHealthScore = 11f,
                avgConsistencyScore = 11f,
                totalPlannedTasks = 80,
                totalCompletedTasks = 65,
                totalSkippedTasks = 10,
                totalProductiveMinutes = 4000,
                totalScreenMinutes = 6000,
                totalDistractingMinutes = (2000 - monthNum * 50),
                totalLateNightMinutes = 200,
                avgDailySteps = 7500 + monthNum * 200,
                avgSleepMinutes = 420 + monthNum * 3,
                totalWorkoutMinutes = 500,
                bestPeriodLabel = "W",
                bestPeriodScore = 88,
                worstPeriodLabel = "W",
                worstPeriodScore = 52
            )
        }

        val yearly = RollupMath.aggregateChildNodes(
            parentKey = "2026",
            startDate = "2026-01-01",
            endDate = "2026-12-31",
            children = monthlyNodes
        )

        assertEquals(365, yearly.daysCount)
        assertEquals("2026-12", yearly.bestPeriodLabel)
        assertEquals(77, yearly.bestPeriodScore)
        assertEquals("2026-01", yearly.worstPeriodLabel)
        assertEquals(66, yearly.worstPeriodScore)
        assertEquals(48_000, yearly.totalProductiveMinutes)
        assertEquals(6_000, yearly.totalWorkoutMinutes)
        assertTrue(yearly.sleepVsScoreCorrelation > 0.9f)
        assertTrue(yearly.stepsVsScoreCorrelation > 0.9f)
        assertTrue(yearly.distractionVsScoreCorrelation < -0.9f)
    }

    @Test
    fun drivePathBuilder_buildsExactFolderPathsAndFileNames() {
        val targetDate = LocalDate.of(2026, 12, 30)

        // Daily
        val dailyKey = DrivePathBuilder.periodKeyForDaily(targetDate)
        assertEquals("2026-12-30", dailyKey)
        assertEquals(
            "DayLensAI/Reports/2026/Daily",
            DrivePathBuilder.reportDriveFolderPath(ReportPeriodType.DAILY, dailyKey)
        )
        assertEquals("2026-12-30_report.pdf", DrivePathBuilder.reportRemoteFileName(dailyKey, "pdf"))
        assertEquals("2026-12-30_report.md", DrivePathBuilder.reportRemoteFileName(dailyKey, "md"))
        assertEquals("2026-12-30_report.json", DrivePathBuilder.reportRemoteFileName(dailyKey, "json"))

        // Weekly (2026-12-30 falls in ISO week 53 of 2026)
        val weeklyKey = DrivePathBuilder.periodKeyForIsoWeek(targetDate)
        assertEquals("2026-W53", weeklyKey)
        assertEquals(
            "DayLensAI/Reports/2026/Weekly",
            DrivePathBuilder.reportDriveFolderPath(ReportPeriodType.WEEKLY, weeklyKey)
        )
        assertEquals("2026-W53_report.pdf", DrivePathBuilder.reportRemoteFileName(weeklyKey, "pdf"))

        // Monthly
        val monthlyKey = DrivePathBuilder.periodKeyForMonthly(YearMonth.of(2026, 12))
        assertEquals("2026-12", monthlyKey)
        assertEquals(
            "DayLensAI/Reports/2026/Monthly",
            DrivePathBuilder.reportDriveFolderPath(ReportPeriodType.MONTHLY, monthlyKey)
        )
        assertEquals("2026-12_report.md", DrivePathBuilder.reportRemoteFileName(monthlyKey, "md"))

        // Yearly
        val yearlyKey = DrivePathBuilder.periodKeyForYearly(2026)
        assertEquals("2026", yearlyKey)
        assertEquals(
            "DayLensAI/Reports/2026/Yearly",
            DrivePathBuilder.reportDriveFolderPath(ReportPeriodType.YEARLY, yearlyKey)
        )
        assertEquals("2026_report.json", DrivePathBuilder.reportRemoteFileName(yearlyKey, "json"))

        // Backups
        assertEquals("DayLensAI/Backups", DrivePathBuilder.BACKUPS_FOLDER_PATH)
        assertEquals(
            "daylens_backup_v1_2026-12-30.json",
            DrivePathBuilder.backupRemoteFileName(targetDate)
        )

        // Segment splitting
        assertEquals(
            listOf("DayLensAI", "Reports", "2026", "Daily"),
            DrivePathBuilder.splitFolderSegments("DayLensAI/Reports/2026/Daily")
        )
    }
}
