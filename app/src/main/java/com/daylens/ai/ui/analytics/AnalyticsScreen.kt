package com.daylens.ai.ui.analytics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylens.ai.data.local.DailySummaryEntity
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.domain.model.AppSettings
import com.daylens.ai.domain.report.RollupMath
import com.daylens.ai.ui.theme.AmberWarn
import com.daylens.ai.ui.theme.EmeraldPrimary
import com.daylens.ai.ui.theme.IndigoAccent
import com.daylens.ai.ui.theme.RoseDanger
import com.daylens.ai.ui.theme.SkyInfo
import com.daylens.ai.ui.theme.scoreColor
import com.daylens.ai.util.Formatters
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private enum class AnalyticsRange(val days: Int, val label: String) {
    DAYS_7(7, "7 Days"),
    DAYS_30(30, "30 Days"),
    DAYS_90(90, "90 Days")
}

private data class StreakStats(
    val currentStreak: Int,
    val bestStreak: Int,
    val activeToday: Boolean
)

@Composable
fun AnalyticsScreen(
    db: DayLensDatabase,
    settingsRepository: SettingsRepository
) {
    var selectedRange by remember { mutableStateOf(AnalyticsRange.DAYS_30) }
    var selectedHeatmapDay by remember { mutableStateOf<DailySummaryEntity?>(null) }

    val today = remember { LocalDate.now() }
    val yearAgo = remember(today) { today.minusDays(364) }

    val allYearSummaries by remember(yearAgo, today) {
        db.dailySummaryDao().observeRange(yearAgo.toString(), today.toString())
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val settings by settingsRepository.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())

    val summaryMap = remember(allYearSummaries) {
        allYearSummaries.associateBy { it.date }
    }

    val rangeDates = remember(today, selectedRange) {
        (selectedRange.days - 1 downTo 0).map { today.minusDays(it.toLong()) }
    }

    val rangeSummaries = remember(summaryMap, rangeDates) {
        rangeDates.mapNotNull { summaryMap[it.toString()] }
    }

    val streaks = remember(summaryMap, today) {
        computeStreaks(summaryMap, today)
    }

    val avgScore = remember(rangeSummaries) {
        if (rangeSummaries.isEmpty()) 0 else rangeSummaries.map { it.totalScore }.average().roundToInt()
    }
    val avgProductiveMin = remember(rangeSummaries) {
        if (rangeSummaries.isEmpty()) 0 else rangeSummaries.map {
            max(it.productiveLogMinutes, (it.productiveScreenMs / 60_000L).toInt())
        }.average().roundToInt()
    }
    val avgSteps = remember(rangeSummaries) {
        if (rangeSummaries.isEmpty()) 0 else rangeSummaries.map { it.steps }.average().roundToInt()
    }
    val avgSleepMin = remember(rangeSummaries) {
        val nz = rangeSummaries.filter { it.sleepMinutes > 0 }
        if (nz.isEmpty()) 0 else nz.map { it.sleepMinutes }.average().roundToInt()
    }

    val stepsVsScoreR = remember(rangeSummaries) {
        RollupMath.pearsonCorrelation(
            rangeSummaries.map { it.steps.toDouble() },
            rangeSummaries.map { it.totalScore.toDouble() }
        )
    }
    val sleepVsScoreR = remember(rangeSummaries) {
        RollupMath.pearsonCorrelation(
            rangeSummaries.map { it.sleepMinutes.toDouble() },
            rangeSummaries.map { it.totalScore.toDouble() }
        )
    }
    val distractionVsScoreR = remember(rangeSummaries) {
        RollupMath.pearsonCorrelation(
            rangeSummaries.map { (it.distractingScreenMs / 60_000L).toDouble() },
            rangeSummaries.map { it.totalScore.toDouble() }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Analytics",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Trends, screen balance, correlations & weekly consistency",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Range selector
        item {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                AnalyticsRange.entries.forEachIndexed { idx, range ->
                    SegmentedButton(
                        shape = SegmentedButtonDefaults.itemShape(idx, AnalyticsRange.entries.size),
                        selected = selectedRange == range,
                        onClick = {
                            selectedRange = range
                            selectedHeatmapDay = null
                        }
                    ) {
                        Text(range.label)
                    }
                }
            }
        }

        // KPI row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KpiMiniCard("Avg Score", "$avgScore", scoreColor(avgScore), Modifier.weight(1f))
                KpiMiniCard("Deep Work", Formatters.formatMinutes(avgProductiveMin), IndigoAccent, Modifier.weight(1f))
                KpiMiniCard("Avg Steps", "$avgSteps", EmeraldPrimary, Modifier.weight(1f))
                KpiMiniCard("Avg Sleep", Formatters.formatMinutes(avgSleepMin), SkyInfo, Modifier.weight(1f))
            }
        }

        // Current & Best Streak Cards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StreakCard(
                    title = "Current Streak",
                    days = streaks.currentStreak,
                    subtitle = if (streaks.activeToday) "Active today (≥65 or check-in)" else "Log or hit 65+ today",
                    accentColor = EmeraldPrimary,
                    icon = {
                        Icon(
                            Icons.Default.LocalFireDepartment,
                            contentDescription = null,
                            tint = EmeraldPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                StreakCard(
                    title = "Best Streak",
                    days = streaks.bestStreak,
                    subtitle = "Last 365 days record",
                    accentColor = AmberWarn,
                    icon = {
                        Icon(
                            Icons.Default.EmojiEvents,
                            contentDescription = null,
                            tint = AmberWarn,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 1. Score Over Time Line Chart
        item {
            ChartCard(
                title = "Score Over Time",
                subtitle = "Dashed line marks streak threshold (65 pts)"
            ) {
                if (rangeSummaries.isEmpty()) {
                    EmptyChartHint("Track a day on Today tab to unlock your score trend.")
                } else {
                    ScoreLineChart(
                        dates = rangeDates,
                        summaryMap = summaryMap,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    val minScore = rangeSummaries.minOf { it.totalScore }
                    val maxScore = rangeSummaries.maxOf { it.totalScore }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Min: $minScore", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Avg: $avgScore", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = scoreColor(avgScore))
                        Text("Max: $maxScore", style = MaterialTheme.typography.labelSmall, color = EmeraldPrimary)
                    }
                }
            }
        }

        // 2. Productive vs Distracting Screen Time Stacked Bar Chart
        item {
            ChartCard(
                title = "Productive vs Distracting Screen Time",
                subtitle = "Daily stacked foreground usage"
            ) {
                if (rangeSummaries.isEmpty() || rangeSummaries.all { it.totalScreenTimeMs <= 0L }) {
                    EmptyChartHint("Grant Usage Access in Settings to visualize screen time splits.")
                } else {
                    ScreenTimeStackedBarChart(
                        dates = rangeDates,
                        summaryMap = summaryMap,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(185.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LegendDot("Productive", EmeraldPrimary)
                        LegendDot("Neutral", SkyInfo)
                        LegendDot("Distracting", RoseDanger)
                    }
                    Spacer(Modifier.height(4.dp))
                    val avgDist = (rangeSummaries.map { it.distractingScreenMs / 60_000L }.average()).roundToInt()
                    val avgLate = (rangeSummaries.map { it.lateNightScreenMs / 60_000L }.average()).roundToInt()
                    Text(
                        text = "Avg distracting: ${Formatters.formatMinutes(avgDist)}/day · Avg late-night: ${Formatters.formatMinutes(avgLate)}/day",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 3. Steps vs Score Scatter / Correlation Chart
        item {
            ChartCard(
                title = "Steps vs Score Correlation",
                subtitle = "Pearson r = ${"%.2f".format(stepsVsScoreR)} · ${describeR(stepsVsScoreR)}"
            ) {
                if (rangeSummaries.size < 2) {
                    EmptyChartHint("Need at least 2 tracked days to plot correlation.")
                } else {
                    StepsVsScoreScatterChart(
                        summaries = rangeSummaries,
                        stepGoal = settings.dailyStepGoal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                CorrelationMiniBar("Steps vs Score", stepsVsScoreR)
                Spacer(Modifier.height(6.dp))
                CorrelationMiniBar("Sleep vs Score", sleepVsScoreR)
                Spacer(Modifier.height(6.dp))
                CorrelationMiniBar("Distracting Screen vs Score", distractionVsScoreR)
            }
        }

        // 4. 5-Pillar Averages
        item {
            val weights = settings.rubricWeights.normalized()
            ChartCard(
                title = "Average 5-Pillar Rubric",
                subtitle = "Across ${rangeSummaries.size} logged day(s)"
            ) {
                if (rangeSummaries.isEmpty()) {
                    EmptyChartHint("No rubric data in this range yet.")
                } else {
                    val pillars = listOf(
                        Triple("Plan Completion", rangeSummaries.map { it.planScore }.average().toFloat(), weights.planCompletionPts),
                        Triple("Deep Work / Study", rangeSummaries.map { it.deepWorkScore }.average().toFloat(), weights.deepWorkPts),
                        Triple("Digital Discipline", rangeSummaries.map { it.digitalDisciplineScore }.average().toFloat(), weights.digitalDisciplinePts),
                        Triple("Health", rangeSummaries.map { it.healthScore }.average().toFloat(), weights.healthPts),
                        Triple("Consistency", rangeSummaries.map { it.consistencyScore }.average().toFloat(), weights.consistencyPts)
                    )
                    val colors = listOf(IndigoAccent, EmeraldPrimary, SkyInfo, AmberWarn, Color(0xFF7C3AED))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        pillars.forEachIndexed { i, (label, avgVal, maxPts) ->
                            val ratio = if (maxPts > 0) (avgVal / maxPts).coerceIn(0f, 1f) else 0f
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${"%.1f".format(avgVal)} / $maxPts",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { ratio },
                                    color = colors[i % colors.size],
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Weekly 7-Day Heatmap Grid
        item {
            ChartCard(
                title = "Weekly 7-Day Heatmap",
                subtitle = "Mon–Sun consistency grid (tap a cell for details)"
            ) {
                WeeklyHeatmapGrid(
                    today = today,
                    weeksCount = when (selectedRange) {
                        AnalyticsRange.DAYS_7 -> 4 // always show at least 4 weeks for visual richness
                        AnalyticsRange.DAYS_30 -> 5
                        AnalyticsRange.DAYS_90 -> 13
                    },
                    summaryMap = summaryMap,
                    selectedDate = selectedHeatmapDay?.date,
                    onDayClick = { day -> selectedHeatmapDay = day }
                )

                selectedHeatmapDay?.let { day ->
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(day.date, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text(
                                    "Steps: ${day.steps} · Sleep: ${Formatters.formatMinutes(day.sleepMinutes)} · Screen: ${Formatters.formatDurationMs(day.totalScreenTimeMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "${day.totalScore}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = scoreColor(day.totalScore)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Low", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    listOf(
                        MaterialTheme.colorScheme.surfaceVariant,
                        RoseDanger.copy(alpha = 0.6f),
                        AmberWarn.copy(alpha = 0.7f),
                        SkyInfo.copy(alpha = 0.8f),
                        EmeraldPrimary
                    ).forEach { col ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 2.dp)
                                .size(12.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(col)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("High", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun KpiMiniCard(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StreakCard(
    title: String,
    days: Int,
    subtitle: String,
    accentColor: Color,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = accentColor.copy(alpha = 0.11f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                icon()
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = accentColor)
            }
            Text(
                text = "$days ${if (days == 1) "day" else "days"}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChartCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
private fun EmptyChartHint(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
private fun ScoreLineChart(
    dates: List<LocalDate>,
    summaryMap: Map<String, DailySummaryEntity>,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier) {
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Y-axis labels
            Column(
                modifier = Modifier
                    .width(28.dp)
                    .fillMaxSize()
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                listOf("100", "75", "50", "25", "0").forEach { lbl ->
                    Text(lbl, style = MaterialTheme.typography.labelSmall, color = labelColor)
                }
            }
            Spacer(Modifier.width(6.dp))

            Canvas(modifier = Modifier.weight(1f).fillMaxSize()) {
                val w = size.width
                val h = size.height
                val topPad = 8f
                val bottomPad = 8f
                val plotH = (h - topPad - bottomPad).coerceAtLeast(10f)

                // Horizontal gridlines
                listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { frac ->
                    val y = topPad + (1f - frac) * plotH
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1f
                    )
                }

                // Dashed streak threshold line at 65
                val targetY = topPad + (1f - 0.65f) * plotH
                drawLine(
                    color = EmeraldPrimary.copy(alpha = 0.55f),
                    start = Offset(0f, targetY),
                    end = Offset(w, targetY),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )

                val points = dates.mapIndexedNotNull { idx, date ->
                    val entity = summaryMap[date.toString()] ?: return@mapIndexedNotNull null
                    val x = if (dates.size > 1) (idx.toFloat() / (dates.size - 1)) * w else w / 2f
                    val y = topPad + (1f - (entity.totalScore.coerceIn(0, 100) / 100f)) * plotH
                    Triple(x, y, entity.totalScore)
                }

                if (points.size >= 2) {
                    val fillPath = Path().apply {
                        moveTo(points.first().first, topPad + plotH)
                        points.forEach { (x, y, _) -> lineTo(x, y) }
                        lineTo(points.last().first, topPad + plotH)
                        close()
                    }
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(EmeraldPrimary.copy(alpha = 0.26f), EmeraldPrimary.copy(alpha = 0.02f)),
                            startY = topPad,
                            endY = topPad + plotH
                        )
                    )

                    val linePath = Path().apply {
                        moveTo(points.first().first, points.first().second)
                        for (i in 1 until points.size) {
                            lineTo(points[i].first, points[i].second)
                        }
                    }
                    drawPath(
                        path = linePath,
                        color = EmeraldPrimary,
                        style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                val dotRadius = if (dates.size <= 14) 7f else if (dates.size <= 35) 5f else 3.5f
                points.forEach { (x, y, score) ->
                    drawCircle(color = Color.White, radius = dotRadius + 2f, center = Offset(x, y))
                    drawCircle(color = scoreColor(score), radius = dotRadius, center = Offset(x, y))
                }
            }
        }

        // X-axis endpoints & midpoint labels
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (dates.isNotEmpty()) {
                Text(dates.first().toString().takeLast(5), style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text(dates[dates.size / 2].toString().takeLast(5), style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text(dates.last().toString().takeLast(5), style = MaterialTheme.typography.labelSmall, color = labelColor)
            }
        }
    }
}

@Composable
private fun ScreenTimeStackedBarChart(
    dates: List<LocalDate>,
    summaryMap: Map<String, DailySummaryEntity>,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    val maxTotalMinutes = remember(dates, summaryMap) {
        val peak = dates.maxOfOrNull { d ->
            ((summaryMap[d.toString()]?.totalScreenTimeMs ?: 0L) / 60_000L).toInt()
        } ?: 0
        max(60, ((peak + 59) / 60) * 60)
    }

    Column(modifier = modifier) {
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text("${maxTotalMinutes / 60}h", style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text("${maxTotalMinutes / 120}h", style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text("0h", style = MaterialTheme.typography.labelSmall, color = labelColor)
            }
            Spacer(Modifier.width(6.dp))

            Canvas(modifier = Modifier.weight(1f).fillMaxSize()) {
                val w = size.width
                val h = size.height
                listOf(0f, 0.5f, 1f).forEach { frac ->
                    val y = (1f - frac) * h
                    drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }

                val count = dates.size.coerceAtLeast(1)
                val slotW = w / count
                val barW = (slotW * 0.68f).coerceIn(3f, 38f)

                dates.forEachIndexed { idx, date ->
                    val entity = summaryMap[date.toString()] ?: return@forEachIndexed
                    val prodMin = (entity.productiveScreenMs / 60_000L).toFloat()
                    val neutMin = (entity.neutralScreenMs / 60_000L).toFloat()
                    val distMin = (entity.distractingScreenMs / 60_000L).toFloat()
                    if (prodMin + neutMin + distMin <= 0f) return@forEachIndexed

                    val x = idx * slotW + (slotW - barW) / 2f
                    var bottomY = h

                    fun drawSeg(mins: Float, color: Color) {
                        if (mins <= 0f) return
                        val segH = ((mins / maxTotalMinutes) * h).coerceAtLeast(2f)
                        val topY = (bottomY - segH).coerceAtLeast(0f)
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(x, topY),
                            size = Size(barW, bottomY - topY),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                        bottomY = topY
                    }

                    drawSeg(prodMin, EmeraldPrimary)
                    drawSeg(neutMin, SkyInfo)
                    drawSeg(distMin, RoseDanger)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 40.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (dates.isNotEmpty()) {
                Text(dates.first().toString().takeLast(5), style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text(dates[dates.size / 2].toString().takeLast(5), style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text(dates.last().toString().takeLast(5), style = MaterialTheme.typography.labelSmall, color = labelColor)
            }
        }
    }
}

@Composable
private fun StepsVsScoreScatterChart(
    summaries: List<DailySummaryEntity>,
    stepGoal: Int,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    val maxSteps = remember(summaries, stepGoal) {
        val peak = summaries.maxOfOrNull { it.steps } ?: stepGoal
        max(stepGoal, ((peak + 1999) / 2000) * 2000).coerceAtLeast(2000)
    }

    Column(modifier = modifier) {
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .width(28.dp)
                    .fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text("100", style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text("50", style = MaterialTheme.typography.labelSmall, color = labelColor)
                Text("0", style = MaterialTheme.typography.labelSmall, color = labelColor)
            }
            Spacer(Modifier.width(6.dp))

            Canvas(modifier = Modifier.weight(1f).fillMaxSize()) {
                val w = size.width
                val h = size.height
                val pad = 10f
                val plotW = (w - pad * 2f).coerceAtLeast(10f)
                val plotH = (h - pad * 2f).coerceAtLeast(10f)

                listOf(0f, 0.5f, 1f).forEach { frac ->
                    val y = pad + (1f - frac) * plotH
                    drawLine(gridColor, Offset(pad, y), Offset(w - pad, y), strokeWidth = 1f)
                }

                // Vertical step goal line
                val goalX = pad + (stepGoal.toFloat() / maxSteps).coerceIn(0f, 1f) * plotW
                drawLine(
                    color = SkyInfo.copy(alpha = 0.55f),
                    start = Offset(goalX, pad),
                    end = Offset(goalX, h - pad),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                )

                // Least-squares linear regression line
                if (summaries.size >= 2) {
                    val xs = summaries.map { it.steps.toDouble() }
                    val ys = summaries.map { it.totalScore.toDouble() }
                    val meanX = xs.average()
                    val meanY = ys.average()
                    var num = 0.0
                    var den = 0.0
                    for (i in xs.indices) {
                        val dx = xs[i] - meanX
                        num += dx * (ys[i] - meanY)
                        den += dx * dx
                    }
                    if (den > 1e-6) {
                        val slope = num / den
                        val intercept = meanY - slope * meanX
                        val y0 = (intercept).coerceIn(0.0, 100.0).toFloat()
                        val yMax = (intercept + slope * maxSteps).coerceIn(0.0, 100.0).toFloat()
                        drawLine(
                            color = IndigoAccent.copy(alpha = 0.7f),
                            start = Offset(pad, pad + (1f - y0 / 100f) * plotH),
                            end = Offset(pad + plotW, pad + (1f - yMax / 100f) * plotH),
                            strokeWidth = 2.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        )
                    }
                }

                summaries.forEach { d ->
                    val px = pad + (d.steps.toFloat() / maxSteps).coerceIn(0f, 1f) * plotW
                    val py = pad + (1f - (d.totalScore.coerceIn(0, 100) / 100f)) * plotH
                    drawCircle(color = Color.White, radius = 9f, center = Offset(px, py))
                    drawCircle(color = scoreColor(d.totalScore).copy(alpha = 0.85f), radius = 7f, center = Offset(px, py))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("0 steps", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("Goal ${stepGoal / 1000}k", style = MaterialTheme.typography.labelSmall, color = SkyInfo)
            Text("${maxSteps / 1000}k steps", style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

@Composable
private fun CorrelationMiniBar(label: String, r: Float) {
    val clamped = r.coerceIn(-1f, 1f)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val centerColor = MaterialTheme.colorScheme.onSurfaceVariant
    val barColor = if (clamped >= 0f) EmeraldPrimary else RoseDanger

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(126.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
        ) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(5f, 5f))
            if (abs(clamped) > 0.01f) {
                val half = cx * abs(clamped)
                val left = if (clamped >= 0f) cx else cx - half
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(left, 0f),
                    size = Size(half, h),
                    cornerRadius = CornerRadius(4f, 4f)
                )
            }
            drawLine(color = centerColor, start = Offset(cx, 0f), end = Offset(cx, h), strokeWidth = 2f)
        }
        Text(
            text = "${if (clamped > 0f) "+" else ""}${"%.2f".format(clamped)}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (abs(clamped) < 0.15f) MaterialTheme.colorScheme.onSurfaceVariant else barColor,
            modifier = Modifier.width(40.dp),
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun WeeklyHeatmapGrid(
    today: LocalDate,
    weeksCount: Int,
    summaryMap: Map<String, DailySummaryEntity>,
    selectedDate: String?,
    onDayClick: (DailySummaryEntity) -> Unit
) {
    val currentMonday = remember(today) { today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    val firstMonday = remember(currentMonday, weeksCount) {
        currentMonday.minusWeeks((weeksCount - 1).toLong())
    }
    val dayHeaders = listOf("M", "T", "W", "T", "F", "S", "S")
    val emptyCellColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val selectionBorder = MaterialTheme.colorScheme.onSurface

    val cellSize = if (weeksCount <= 6) 30.dp else 24.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Day-of-week column headers
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Spacer(modifier = Modifier.width(44.dp))
            dayHeaders.forEach { d ->
                Text(
                    text = d,
                    modifier = Modifier.width(cellSize),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        for (w in 0 until weeksCount) {
            val weekStart = firstMonday.plusWeeks(w.toLong())
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = weekStart.toString().takeLast(5),
                    modifier = Modifier.width(44.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                for (dow in 0 until 7) {
                    val date = weekStart.plusDays(dow.toLong())
                    val iso = date.toString()
                    val entity = summaryMap[iso]
                    val isFuture = date.isAfter(today)
                    val color = when {
                        isFuture -> Color.Transparent
                        entity == null -> emptyCellColor
                        entity.totalScore >= 80 -> EmeraldPrimary
                        entity.totalScore >= 60 -> SkyInfo.copy(alpha = 0.85f)
                        entity.totalScore >= 40 -> AmberWarn.copy(alpha = 0.8f)
                        else -> RoseDanger.copy(alpha = 0.7f)
                    }
                    val isSelected = iso == selectedDate

                    Box(
                        modifier = Modifier
                            .size(cellSize)
                            .clip(RoundedCornerShape(6.dp))
                            .background(color)
                            .then(
                                if (isSelected) Modifier.border(2.dp, selectionBorder, RoundedCornerShape(6.dp))
                                else if (date == today) Modifier.border(1.5.dp, EmeraldPrimary, RoundedCornerShape(6.dp))
                                else Modifier
                            )
                            .clickable(enabled = entity != null && !isFuture) {
                                if (entity != null) onDayClick(entity)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (!isFuture && entity != null && cellSize >= 28.dp) {
                            Text(
                                text = "${entity.totalScore}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun computeStreaks(summaryMap: Map<String, DailySummaryEntity>, today: LocalDate): StreakStats {
    fun qualifies(date: LocalDate): Boolean {
        val s = summaryMap[date.toString()] ?: return false
        return s.totalScore >= 65 || s.checkInCount > 0
    }

    val activeToday = qualifies(today)
    var current = 0
    var cursor = if (activeToday) today else today.minusDays(1)
    while (cursor >= today.minusDays(364) && qualifies(cursor)) {
        current++
        cursor = cursor.minusDays(1)
    }

    var best = 0
    var running = 0
    var day = today.minusDays(364)
    while (!day.isAfter(today)) {
        if (qualifies(day)) {
            running++
            if (running > best) best = running
        } else {
            running = 0
        }
        day = day.plusDays(1)
    }

    return StreakStats(currentStreak = current, bestStreak = best, activeToday = activeToday)
}

private fun describeR(r: Float): String {
    val a = abs(r)
    return when {
        a < 0.15f -> "no strong linear link"
        r > 0 && a >= 0.5f -> "strong positive"
        r > 0 -> "moderate positive"
        a >= 0.5f -> "strong negative"
        else -> "moderate negative"
    }
}
