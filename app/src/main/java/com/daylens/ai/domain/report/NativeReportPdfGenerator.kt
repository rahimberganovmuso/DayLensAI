package com.daylens.ai.domain.report

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.ReportPeriodType
import com.daylens.ai.domain.scoring.TimelineAlignmentStatus
import com.daylens.ai.util.Formatters
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Generates crisp multi-page A4 PDF reports (595 x 842 pts) using native android.graphics.pdf.PdfDocument
 * with Canvas-drawn charts (rubric bar chart, stacked screen-time bar, trend line chart, correlation bars).
 */
class NativeReportPdfGenerator {

    companion object {
        const val PAGE_WIDTH = 595
        const val PAGE_HEIGHT = 842
        private const val MARGIN_H = 36f
        private const val MARGIN_TOP = 36f
        private const val MARGIN_BOTTOM = 44f
        private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN_H * 2f) // 523f

        private val COL_SLATE_DARK = Color.rgb(15, 23, 42)
        private val COL_SLATE_MID = Color.rgb(71, 85, 105)
        private val COL_SLATE_LIGHT = Color.rgb(148, 163, 184)
        private val COL_BORDER = Color.rgb(226, 232, 240)
        private val COL_BG_CARD = Color.rgb(248, 250, 252)
        private val COL_BG_ROW_ALT = Color.rgb(241, 245, 249)
        private val COL_EMERALD = Color.rgb(5, 150, 105)
        private val COL_EMERALD_SOFT = Color.rgb(236, 253, 245)
        private val COL_INDIGO = Color.rgb(79, 70, 229)
        private val COL_INDIGO_SOFT = Color.rgb(238, 242, 255)
        private val COL_SKY = Color.rgb(2, 132, 199)
        private val COL_AMBER = Color.rgb(217, 119, 6)
        private val COL_AMBER_SOFT = Color.rgb(255, 251, 235)
        private val COL_ROSE = Color.rgb(225, 29, 72)
        private val COL_ROSE_SOFT = Color.rgb(255, 241, 242)

        private val DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }

    fun generate(payload: StructuredReportPayload, outputFile: File): File {
        outputFile.parentFile?.let { if (!it.exists()) it.mkdirs() }

        val lang = AppLanguage.fromCode(payload.languageCode)
        val strings = ReportStrings.forLanguage(lang)
        val type = ReportPeriodType.fromString(payload.periodType)
        val isDaily = type == ReportPeriodType.DAILY

        val doc = PdfDocument()
        val cursor = PageCursor(doc, payload, strings, type)

        try {
            cursor.startFirstPage()
            drawHeroHeader(cursor, payload, strings, type)

            // 1. Executive Summary Card
            drawSectionHeader(cursor, "1. ${strings.executiveSummary}", COL_EMERALD)
            if (payload.isPrivateDay) {
                drawCalloutCard(
                    cursor = cursor,
                    title = strings.privateDayTitle,
                    body = strings.privateDayNotice,
                    accentColor = COL_INDIGO,
                    bgColor = COL_INDIGO_SOFT
                )
            } else {
                if (payload.aiNarrativePending) {
                    drawCalloutCard(
                        cursor = cursor,
                        title = "AI",
                        body = strings.aiPendingNote,
                        accentColor = COL_AMBER,
                        bgColor = COL_AMBER_SOFT
                    )
                }
                drawBodyCard(cursor, payload.executiveSummary.ifBlank { strings.noData })
            }

            // 2. 5-Pillar Rubric Bar Chart
            drawSectionHeader(cursor, "2. ${strings.pillarBreakdown}", COL_INDIGO)
            drawRubricBarChart(cursor, payload.pillars)

            // 3. Trend Line Chart (when >= 2 data points exist)
            if (payload.trendSeries.size >= 2) {
                drawSectionHeader(cursor, strings.trendTitle, COL_SKY)
                drawScoreTrendLineChart(cursor, payload.trendSeries)
            }

            // 4. Screen Time Breakdown & Top Apps
            drawSectionHeader(cursor, "3. ${strings.screenTimeTitle}", COL_ROSE)
            drawScreenTimeSection(cursor, payload, strings, isDaily)

            // 5. Health & Readiness
            drawSectionHeader(cursor, "4. ${strings.healthTitle}", COL_EMERALD)
            drawHealthSection(cursor, payload, strings, isDaily)

            // 6. Plan vs Actual (Daily) OR Sub-Period Highlights (Weekly+)
            if (isDaily) {
                drawSectionHeader(cursor, "5. ${strings.planVsActualTitle}", COL_INDIGO)
                drawPlanVsActualTable(cursor, payload, strings)
            } else {
                drawSectionHeader(cursor, "5. ${strings.subPeriodTitle}", COL_INDIGO)
                drawSubPeriodTable(cursor, payload, strings)
            }

            // 7. Cross-Metric Correlations (Pearson r)
            drawSectionHeader(cursor, "6. ${strings.correlationsTitle}", COL_SKY)
            drawCorrelationsChart(cursor, payload.correlations, strings, lang)

            // 8. Honest Critique & Action Plan
            drawSectionHeader(cursor, "7. ${strings.critiqueTitle}", COL_AMBER)
            drawCritiqueBlock(cursor, strings.topWins, payload.topWins, COL_EMERALD, COL_EMERALD_SOFT, strings.noData)
            drawCritiqueBlock(cursor, strings.timeLeaks, payload.timeLeaks, COL_ROSE, COL_ROSE_SOFT, strings.noData)
            drawCritiqueBlock(cursor, strings.skippedRootCauses, payload.skippedRootCauses, COL_AMBER, COL_AMBER_SOFT, strings.noData)
            drawCritiqueBlock(cursor, strings.crossMetricInsights, payload.crossMetricInsights, COL_SKY, Color.rgb(240, 249, 255), strings.noData)
            drawCritiqueBlock(cursor, strings.nextActionPlan, payload.nextPeriodActionPlan, COL_INDIGO, COL_INDIGO_SOFT, strings.noData)

            cursor.finishCurrentPage()

            FileOutputStream(outputFile).use { fos ->
                doc.writeTo(fos)
                fos.flush()
            }
            return outputFile
        } finally {
            doc.close()
        }
    }

    private fun drawHeroHeader(
        cursor: PageCursor,
        payload: StructuredReportPayload,
        s: ReportStrings,
        type: ReportPeriodType
    ) {
        val c = cursor.canvas
        val boxH = 104f
        val top = cursor.y
        val rect = RectF(MARGIN_H, top, PAGE_WIDTH - MARGIN_H, top + boxH)

        // Dark slate hero card
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_SLATE_DARK }
        c.drawRoundRect(rect, 12f, 12f, bgPaint)

        // Emerald accent bar on left edge
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_EMERALD }
        c.drawRoundRect(RectF(MARGIN_H, top, MARGIN_H + 6f, top + boxH), 3f, 3f, accentPaint)

        // Left metadata text
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(52, 211, 153)
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        c.drawText("DAYLENS AI  ·  ${s.titleFor(type).uppercase()}", MARGIN_H + 18f, top + 24f, brandPaint)

        val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 21f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText(payload.periodKey, MARGIN_H + 18f, top + 50f, keyPaint)

        val rangeStr = if (payload.startDate == payload.endDate) payload.startDate else "${payload.startDate}  →  ${payload.endDate}"
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(203, 213, 225)
            textSize = 9.5f
        }
        c.drawText(rangeStr, MARGIN_H + 18f, top + 68f, subPaint)

        val genTime = Instant.ofEpochMilli(payload.generatedAtMs)
            .atZone(ZoneId.systemDefault())
            .format(DT_FMT)
        val genPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_LIGHT
            textSize = 8f
        }
        val taskSummary = "${s.colTasks}: ${payload.completedTasks}/${payload.plannedTasks} (${payload.planCompletionPercent}%)"
        c.drawText("${s.generatedAt}: $genTime   ·   $taskSummary", MARGIN_H + 18f, top + 87f, genPaint)

        // Right score badge
        val badgeW = 104f
        val badgeH = 74f
        val badgeLeft = PAGE_WIDTH - MARGIN_H - badgeW - 14f
        val badgeTop = top + 15f
        val scoreCol = scoreColorInt(payload.totalScore)

        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 41, 59) }
        val badgeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = scoreCol
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        val badgeRect = RectF(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH)
        c.drawRoundRect(badgeRect, 10f, 10f, badgeBg)
        c.drawRoundRect(badgeRect, 10f, 10f, badgeStroke)

        val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 27f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val cx = badgeRect.centerX()
        c.drawText("${payload.totalScore}", cx, badgeTop + 36f, scorePaint)

        val outOfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_LIGHT
            textSize = 8.5f
            textAlign = Paint.Align.CENTER
        }
        c.drawText("/ 100", cx, badgeTop + 48f, outOfPaint)

        val deltaStr = when {
            payload.previousPeriodKey == null -> s.baseline
            payload.scoreDelta > 0 -> "▲ +${payload.scoreDelta}"
            payload.scoreDelta < 0 -> "▼ ${payload.scoreDelta}"
            else -> "• 0"
        }
        val deltaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                payload.previousPeriodKey == null -> COL_SLATE_LIGHT
                payload.scoreDelta > 0 -> Color.rgb(52, 211, 153)
                payload.scoreDelta < 0 -> Color.rgb(251, 113, 133)
                else -> Color.rgb(148, 163, 184)
            }
            textSize = 8.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        c.drawText(deltaStr, cx, badgeTop + 63f, deltaPaint)

        cursor.y += boxH + 14f
    }

    private fun drawSectionHeader(cursor: PageCursor, title: String, accentColor: Int) {
        cursor.ensureSpace(34f)
        val c = cursor.canvas
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        c.drawRoundRect(RectF(MARGIN_H, cursor.y + 3f, MARGIN_H + 4f, cursor.y + 17f), 2f, 2f, pillPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_DARK
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText(title, MARGIN_H + 11f, cursor.y + 15f, titlePaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_BORDER
            strokeWidth = 0.8f
        }
        c.drawLine(MARGIN_H, cursor.y + 22f, PAGE_WIDTH - MARGIN_H, cursor.y + 22f, linePaint)
        cursor.y += 28f
    }

    private fun drawCalloutCard(
        cursor: PageCursor,
        title: String,
        body: String,
        accentColor: Int,
        bgColor: Int
    ) {
        val textW = (CONTENT_WIDTH - 28f).toInt()
        val titleLayout = makeLayout(title, textW, 9.5f, accentColor, bold = true)
        val bodyLayout = makeLayout(body, textW, 9f, COL_SLATE_DARK, bold = false)
        val totalH = titleLayout.height + bodyLayout.height + 20f

        cursor.ensureSpace(totalH + 6f)
        val c = cursor.canvas
        val rect = RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + totalH)
        c.drawRoundRect(rect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        c.drawRoundRect(RectF(MARGIN_H, cursor.y, MARGIN_H + 4f, cursor.y + totalH), 2f, 2f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor })

        drawLayout(c, titleLayout, MARGIN_H + 14f, cursor.y + 8f)
        drawLayout(c, bodyLayout, MARGIN_H + 14f, cursor.y + 12f + titleLayout.height)
        cursor.y += totalH + 8f
    }

    private fun drawBodyCard(cursor: PageCursor, body: String) {
        val textW = (CONTENT_WIDTH - 24f).toInt()
        val bodyLayout = makeLayout(body, textW, 9.3f, COL_SLATE_DARK, bold = false)
        val totalH = bodyLayout.height + 18f

        cursor.ensureSpace(totalH + 6f)
        val c = cursor.canvas
        val rect = RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + totalH)
        c.drawRoundRect(rect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BG_CARD })
        c.drawRoundRect(rect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        })
        drawLayout(c, bodyLayout, MARGIN_H + 12f, cursor.y + 9f)
        cursor.y += totalH + 10f
    }

    private fun drawRubricBarChart(cursor: PageCursor, pillars: List<PillarScoreRow>) {
        if (pillars.isEmpty()) return
        val rowH = 24f
        val chartH = pillars.size * rowH + 16f
        cursor.ensureSpace(chartH + 10f)

        val c = cursor.canvas
        val cardRect = RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + chartH)
        c.drawRoundRect(cardRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BG_CARD })
        c.drawRoundRect(cardRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        })

        val labelW = 148f
        val valueW = 78f
        val barLeft = MARGIN_H + 14f + labelW
        val barMaxW = CONTENT_WIDTH - 28f - labelW - valueW
        val barColors = listOf(COL_INDIGO, COL_EMERALD, COL_SKY, COL_AMBER, Color.rgb(124, 58, 237))

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_DARK
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_MID
            textSize = 8.8f
            textAlign = Paint.Align.RIGHT
        }
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BORDER }

        pillars.forEachIndexed { idx, p ->
            val ry = cursor.y + 12f + idx * rowH
            val pct = if (p.maxPts > 0) (p.score / p.maxPts).coerceIn(0f, 1f) else 0f
            val fillColor = barColors[idx % barColors.size]

            c.drawText(truncateText(p.label, labelPaint, labelW - 8f), MARGIN_H + 14f, ry + 11f, labelPaint)

            val trackRect = RectF(barLeft, ry + 2f, barLeft + barMaxW, ry + 13f)
            c.drawRoundRect(trackRect, 5f, 5f, trackPaint)

            if (pct > 0f) {
                val fillW = max(6f, barMaxW * pct)
                c.drawRoundRect(
                    RectF(barLeft, ry + 2f, barLeft + fillW, ry + 13f),
                    5f, 5f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
                )
            }

            val pctInt = (pct * 100).toInt()
            c.drawText("${"%.1f".format(p.score)}/${p.maxPts} ($pctInt%)", PAGE_WIDTH - MARGIN_H - 12f, ry + 11f, valPaint)
        }

        cursor.y += chartH + 12f
    }

    private fun drawScoreTrendLineChart(cursor: PageCursor, points: List<TrendPoint>) {
        val chartH = 148f
        cursor.ensureSpace(chartH + 12f)
        val c = cursor.canvas

        val cardRect = RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + chartH)
        c.drawRoundRect(cardRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BG_CARD })
        c.drawRoundRect(cardRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        })

        val plotLeft = MARGIN_H + 34f
        val plotRight = PAGE_WIDTH - MARGIN_H - 16f
        val plotTop = cursor.y + 18f
        val plotBottom = cursor.y + chartH - 26f
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_BORDER
            strokeWidth = 0.7f
        }
        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_LIGHT
            textSize = 7.5f
            textAlign = Paint.Align.RIGHT
        }

        listOf(0, 25, 50, 75, 100).forEach { tick ->
            val gy = plotBottom - (tick / 100f) * plotH
            c.drawLine(plotLeft, gy, plotRight, gy, gridPaint)
            c.drawText("$tick", plotLeft - 6f, gy + 2.5f, axisPaint)
        }

        val stepX = if (points.size > 1) plotW / (points.size - 1) else 0f
        val coords = points.mapIndexed { i, p ->
            val px = plotLeft + i * stepX
            val py = plotBottom - (p.totalScore.coerceIn(0, 100) / 100f) * plotH
            px to py
        }

        // Fill gradient under line
        val fillPath = Path().apply {
            moveTo(coords.first().first, plotBottom)
            coords.forEach { (x, y) -> lineTo(x, y) }
            lineTo(coords.last().first, plotBottom)
            close()
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, plotTop, 0f, plotBottom,
                Color.argb(65, 2, 132, 199),
                Color.argb(4, 2, 132, 199),
                Shader.TileMode.CLAMP
            )
        }
        c.drawPath(fillPath, fillPaint)

        // Line stroke
        val linePath = Path().apply {
            moveTo(coords.first().first, coords.first().second)
            for (i in 1 until coords.size) lineTo(coords[i].first, coords[i].second)
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SKY
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        c.drawPath(linePath, strokePaint)

        // Points & thin X-labels
        val xLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_MID
            textSize = 7f
            textAlign = Paint.Align.CENTER
        }
        val stride = max(1, (points.size / 8))
        val dotWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        coords.forEachIndexed { idx, (px, py) ->
            val scoreCol = scoreColorInt(points[idx].totalScore)
            c.drawCircle(px, py, 3.8f, dotWhite)
            c.drawCircle(px, py, 2.7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scoreCol })

            if (points.size <= 10) {
                val valLbl = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COL_SLATE_DARK
                    textSize = 7f
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                c.drawText("${points[idx].totalScore}", px, max(plotTop - 4f, py - 6f), valLbl)
            }

            if (idx == 0 || idx == points.lastIndex || idx % stride == 0) {
                c.drawText(points[idx].label, px, plotBottom + 13f, xLabelPaint)
            }
        }

        cursor.y += chartH + 12f
    }

    private fun drawScreenTimeSection(
        cursor: PageCursor,
        payload: StructuredReportPayload,
        s: ReportStrings,
        isDaily: Boolean
    ) {
        cursor.ensureSpace(78f)
        val c = cursor.canvas
        val kpiGap = 8f
        val kpiCount = 5
        val kpiW = (CONTENT_WIDTH - kpiGap * (kpiCount - 1)) / kpiCount
        val items = listOf(
            Triple(s.totalScreen, Formatters.formatMinutes(payload.totalScreenMinutes), COL_SLATE_DARK),
            Triple(s.productive, Formatters.formatMinutes(payload.productiveScreenMinutes), COL_EMERALD),
            Triple(s.neutral, Formatters.formatMinutes(payload.neutralScreenMinutes), COL_SKY),
            Triple(s.distracting, Formatters.formatMinutes(payload.distractingScreenMinutes), COL_ROSE),
            Triple(s.lateNight, Formatters.formatMinutes(payload.lateNightMinutes), COL_AMBER)
        )
        items.forEachIndexed { idx, (label, value, color) ->
            drawMiniKpiBox(c, MARGIN_H + idx * (kpiW + kpiGap), cursor.y, kpiW, 44f, label, value, color)
        }
        cursor.y += 52f

        // Stacked proportional bar
        val total = max(1, payload.productiveScreenMinutes + payload.neutralScreenMinutes + payload.distractingScreenMinutes)
        val barH = 14f
        val barRect = RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + barH)
        c.drawRoundRect(barRect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BORDER })
        if (payload.totalScreenMinutes > 0) {
            var bx = MARGIN_H
            val segs = listOf(
                payload.productiveScreenMinutes to COL_EMERALD,
                payload.neutralScreenMinutes to COL_SKY,
                payload.distractingScreenMinutes to COL_ROSE
            )
            segs.forEach { (mins, col) ->
                if (mins > 0) {
                    val segW = CONTENT_WIDTH * (mins.toFloat() / total.toFloat())
                    c.drawRect(RectF(bx, cursor.y, bx + segW, cursor.y + barH),
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
                    bx += segW
                }
            }
        }
        cursor.y += barH + 8f

        if (isDaily) {
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COL_SLATE_MID
                textSize = 8.3f
            }
            val peakStr = if (payload.peakDistractingHour in 0..23) "%02d:00".format(payload.peakDistractingHour) else "—"
            c.drawText("${s.unlocks}: ${payload.unlockCount}   ·   ${s.peakHour}: $peakStr", MARGIN_H, cursor.y + 8f, metaPaint)
            cursor.y += 16f
        }

        if (payload.topApps.isNotEmpty() && !payload.isPrivateDay) {
            cursor.ensureSpace(32f)
            val cols = floatArrayOf(MARGIN_H, MARGIN_H + 225f, MARGIN_H + 345f, MARGIN_H + 445f)
            drawTableHeader(cursor, listOf(s.colApp, s.colCategory, s.colTime, s.colLate), cols)
            payload.topApps.take(8).forEachIndexed { idx, app ->
                cursor.ensureSpace(20f)
                drawTableRow(
                    cursor = cursor,
                    values = listOf(
                        app.label,
                        app.category.ifBlank { "-" },
                        Formatters.formatMinutes(app.minutes),
                        Formatters.formatMinutes(app.lateNightMinutes)
                    ),
                    colXs = cols,
                    alt = idx % 2 == 1,
                    statusDotColor = when {
                        app.category.equals("PRODUCTIVE", ignoreCase = true) -> COL_EMERALD
                        app.category.equals("DISTRACTING", ignoreCase = true) -> COL_ROSE
                        else -> COL_SKY
                    }
                )
            }
            cursor.y += 8f
        } else {
            cursor.y += 6f
        }
    }

    private fun drawHealthSection(
        cursor: PageCursor,
        payload: StructuredReportPayload,
        s: ReportStrings,
        isDaily: Boolean
    ) {
        cursor.ensureSpace(74f)
        val c = cursor.canvas
        val gap = 10f
        val boxW = (CONTENT_WIDTH - gap * 2f) / 3f
        val avgSuffix = if (isDaily) "" else " (${s.avgPrefix})"

        val stepRatio = if (payload.stepGoal > 0) (payload.steps.toFloat() / payload.stepGoal).coerceIn(0f, 1f) else 0f
        val sleepRatio = if (payload.sleepGoalMinutes > 0) (payload.sleepMinutes.toFloat() / payload.sleepGoalMinutes).coerceIn(0f, 1f) else 0f
        val workoutRatio = (payload.workoutMinutes / if (isDaily) 30f else 180f).coerceIn(0f, 1f)

        drawGoalProgressCard(
            c, MARGIN_H, cursor.y, boxW, 56f,
            "${s.stepsLabel}$avgSuffix",
            "${payload.steps} / ${payload.stepGoal}",
            stepRatio, COL_EMERALD
        )
        drawGoalProgressCard(
            c, MARGIN_H + boxW + gap, cursor.y, boxW, 56f,
            "${s.sleepLabel}$avgSuffix",
            "${Formatters.formatMinutes(payload.sleepMinutes)} / ${Formatters.formatMinutes(payload.sleepGoalMinutes)}",
            sleepRatio, COL_INDIGO
        )
        drawGoalProgressCard(
            c, MARGIN_H + (boxW + gap) * 2f, cursor.y, boxW, 56f,
            s.workoutLabel,
            Formatters.formatMinutes(payload.workoutMinutes),
            workoutRatio, COL_SKY
        )
        cursor.y += 64f

        val extraParts = mutableListOf<String>()
        if (payload.activeCalories > 0) extraParts += "${s.caloriesLabel}: ${payload.activeCalories} kcal"
        if (payload.avgHeartRate > 0) extraParts += "${s.heartRateLabel}: ${payload.avgHeartRate} bpm"
        if (payload.avgEnergy > 0f || payload.avgMood > 0f) {
            extraParts += "${s.energyMoodLabel}: ${"%.1f".format(payload.avgEnergy)}/5 · ${"%.1f".format(payload.avgMood)}/5"
        }
        if (extraParts.isNotEmpty()) {
            val extraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COL_SLATE_MID
                textSize = 8.4f
            }
            c.drawText(extraParts.joinToString("   ·   "), MARGIN_H, cursor.y + 8f, extraPaint)
            cursor.y += 18f
        }
    }

    private fun drawPlanVsActualTable(cursor: PageCursor, payload: StructuredReportPayload, s: ReportStrings) {
        if (payload.planVsActualRows.isEmpty()) {
            drawBodyCard(cursor, s.noData)
            return
        }
        val cols = floatArrayOf(MARGIN_H, MARGIN_H + 74f, MARGIN_H + 236f, MARGIN_H + 392f)
        drawTableHeader(cursor, listOf(s.colWindow, s.colPlanned, s.colActual, s.colStatus), cols)
        payload.planVsActualRows.forEachIndexed { idx, row ->
            cursor.ensureSpace(22f)
            val planned = row.plannedTitle?.let { "${it.take(26)} (${row.plannedMinutes}m)" } ?: "—"
            val actual = row.actualTitle?.let { "${it.take(26)} (${row.actualMinutes}m)" } ?: "—"
            val statusStr = s.formatAlignment(row.alignmentStatus)
            val dotCol = when (row.alignmentStatus) {
                TimelineAlignmentStatus.ON_TRACK, TimelineAlignmentStatus.COMPLETED_SHIFTED -> COL_EMERALD
                TimelineAlignmentStatus.SKIPPED, TimelineAlignmentStatus.UNPLANNED_DISTRACTION -> COL_ROSE
                TimelineAlignmentStatus.PARTIAL_OVERLAP, TimelineAlignmentStatus.PENDING -> COL_AMBER
                else -> COL_SKY
            }
            drawTableRow(cursor, listOf(row.timeWindow, planned, actual, statusStr), cols, idx % 2 == 1, dotCol)
        }
        cursor.y += 10f
    }

    private fun drawSubPeriodTable(cursor: PageCursor, payload: StructuredReportPayload, s: ReportStrings) {
        cursor.ensureSpace(44f)
        val c = cursor.canvas
        val halfW = (CONTENT_WIDTH - 10f) / 2f
        drawMiniKpiBox(
            c, MARGIN_H, cursor.y, halfW, 38f,
            s.bestLabel, "${payload.bestPeriodLabel}  (${payload.bestPeriodScore}/100)", COL_EMERALD
        )
        drawMiniKpiBox(
            c, MARGIN_H + halfW + 10f, cursor.y, halfW, 38f,
            s.worstLabel, "${payload.worstPeriodLabel}  (${payload.worstPeriodScore}/100)", COL_ROSE
        )
        cursor.y += 46f

        if (payload.subPeriodRows.isEmpty()) {
            drawBodyCard(cursor, s.noData)
            return
        }
        val cols = floatArrayOf(MARGIN_H, MARGIN_H + 110f, MARGIN_H + 170f, MARGIN_H + 310f, MARGIN_H + 440f)
        drawTableHeader(cursor, listOf(s.colPeriod, s.colScore, s.colProdDist, s.colStepsSleep, s.colTasks), cols)
        payload.subPeriodRows.forEachIndexed { idx, row ->
            cursor.ensureSpace(20f)
            val prodDist = "${Formatters.formatMinutes(row.productiveMinutes)} / ${Formatters.formatMinutes(row.distractingMinutes)}"
            val stepsSleep = "${row.steps} / ${Formatters.formatMinutes(row.sleepMinutes)}"
            drawTableRow(
                cursor,
                listOf(row.periodKey, "${row.score}", prodDist, stepsSleep, "${row.completedTasks}/${row.plannedTasks}"),
                cols,
                idx % 2 == 1,
                scoreColorInt(row.score)
            )
        }
        cursor.y += 10f
    }

    private fun drawCorrelationsChart(
        cursor: PageCursor,
        corr: CorrelationMetrics,
        s: ReportStrings,
        lang: AppLanguage
    ) {
        val rows = listOf(
            s.sleepVsScore to corr.sleepVsScore,
            s.distractionVsScore to corr.distractionVsScore,
            s.stepsVsScore to corr.stepsVsScore
        )
        val totalH = rows.size * 26f + 22f
        cursor.ensureSpace(totalH + 8f)
        val c = cursor.canvas
        val cardRect = RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + totalH)
        c.drawRoundRect(cardRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BG_CARD })
        c.drawRoundRect(cardRect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        })

        val labelW = 148f
        val infoW = 146f
        val trackLeft = MARGIN_H + 14f + labelW
        val trackW = CONTENT_WIDTH - 28f - labelW - infoW
        val centerX = trackLeft + trackW / 2f

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_DARK
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_MID
            textSize = 8f
            textAlign = Paint.Align.RIGHT
        }

        rows.forEachIndexed { idx, (label, r) ->
            val ry = cursor.y + 14f + idx * 26f
            c.drawText(label, MARGIN_H + 14f, ry + 11f, labelPaint)

            // Track [-1 .. +1]
            c.drawRoundRect(RectF(trackLeft, ry + 3f, trackLeft + trackW, ry + 12f), 4f, 4f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BORDER })
            // Zero center tick
            c.drawLine(centerX, ry + 1f, centerX, ry + 14f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_SLATE_MID; strokeWidth = 1f })

            val clamped = r.coerceIn(-1f, 1f)
            if (abs(clamped) > 0.01f) {
                val halfW = (trackW / 2f) * abs(clamped)
                val barCol = if (clamped >= 0f) COL_EMERALD else COL_ROSE
                val left = if (clamped >= 0f) centerX else centerX - halfW
                val right = if (clamped >= 0f) centerX + halfW else centerX
                c.drawRoundRect(RectF(left, ry + 3f, right, ry + 12f), 3f, 3f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barCol })
            }

            val desc = ReportMarkdownRenderer.describeCorrelation(r, lang)
            c.drawText("r = ${"%.2f".format(r)} ($desc)", PAGE_WIDTH - MARGIN_H - 12f, ry + 11f, valPaint)
        }

        cursor.y += totalH + 12f
    }

    private fun drawCritiqueBlock(
        cursor: PageCursor,
        title: String,
        items: List<String>,
        accentColor: Int,
        bgColor: Int,
        emptyText: String
    ) {
        val text = if (items.isEmpty()) emptyText else items.joinToString("\n") { "•  $it" }
        drawCalloutCard(cursor, title, text, accentColor, bgColor)
    }

    private fun drawMiniKpiBox(
        c: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        label: String,
        value: String,
        accentColor: Int
    ) {
        val rect = RectF(x, y, x + w, y + h)
        c.drawRoundRect(rect, 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BG_CARD })
        c.drawRoundRect(rect, 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.7f
        })
        val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_MID
            textSize = 7.5f
        }
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText(truncateText(label, lblPaint, w - 12f), x + 8f, y + 15f, lblPaint)
        c.drawText(truncateText(value, valPaint, w - 12f), x + 8f, y + h - 10f, valPaint)
    }

    private fun drawGoalProgressCard(
        c: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        label: String,
        value: String,
        ratio: Float,
        color: Int
    ) {
        val rect = RectF(x, y, x + w, y + h)
        c.drawRoundRect(rect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = COL_BG_CARD })
        c.drawRoundRect(rect, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = COL_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        })
        val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = COL_SLATE_MID; textSize = 8f }
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = COL_SLATE_DARK
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText(truncateText(label, lblPaint, w - 16f), x + 10f, y + 16f, lblPaint)
        c.drawText(truncateText(value, valPaint, w - 16f), x + 10f, y + 32f, valPaint)

        val barW = w - 20f
        c.drawRoundRect(RectF(x + 10f, y + 40f, x + 10f + barW, y + 47f), 3.5f, 3.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = COL_BORDER })
        if (ratio > 0f) {
            c.drawRoundRect(RectF(x + 10f, y + 40f, x + 10f + max(4f, barW * ratio.coerceIn(0f, 1f)), y + 47f),
                3.5f, 3.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        }
    }

    private fun drawTableHeader(cursor: PageCursor, labels: List<String>, colXs: FloatArray) {
        cursor.ensureSpace(22f)
        val c = cursor.canvas
        val h = 19f
        c.drawRoundRect(RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + h), 4f, 4f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_SLATE_DARK })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 8f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        labels.forEachIndexed { idx, lbl ->
            c.drawText(lbl, colXs[idx] + 6f, cursor.y + 12.5f, paint)
        }
        cursor.y += h
    }

    private fun drawTableRow(
        cursor: PageCursor,
        values: List<String>,
        colXs: FloatArray,
        alt: Boolean,
        statusDotColor: Int? = null
    ) {
        val c = cursor.canvas
        val h = 19f
        if (alt) {
            c.drawRect(RectF(MARGIN_H, cursor.y, PAGE_WIDTH - MARGIN_H, cursor.y + h),
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BG_ROW_ALT })
        }
        c.drawLine(MARGIN_H, cursor.y + h, PAGE_WIDTH - MARGIN_H, cursor.y + h,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BORDER; strokeWidth = 0.5f })

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COL_SLATE_DARK
            textSize = 7.9f
        }
        values.forEachIndexed { idx, value ->
            val maxW = if (idx < colXs.lastIndex) (colXs[idx + 1] - colXs[idx] - 12f)
            else (PAGE_WIDTH - MARGIN_H - colXs[idx] - 12f)
            var tx = colXs[idx] + 6f
            if (idx == values.lastIndex && statusDotColor != null) {
                c.drawCircle(tx + 3f, cursor.y + h / 2f, 2.8f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = statusDotColor })
                tx += 9f
            }
            c.drawText(truncateText(value, paint, maxW - if (idx == values.lastIndex && statusDotColor != null) 9f else 0f),
                tx, cursor.y + 12.5f, paint)
        }
        cursor.y += h
    }

    private fun makeLayout(text: String, widthPx: Int, textSize: Float, color: Int, bold: Boolean): StaticLayout {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.textSize = textSize
            this.typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, tp, max(16, widthPx))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(1.5f, 1.15f)
            .build()
    }

    private fun drawLayout(c: Canvas, layout: StaticLayout, x: Float, y: Float) {
        c.save()
        c.translate(x, y)
        layout.draw(c)
        c.restore()
    }

    private fun truncateText(text: String, paint: Paint, maxWidth: Float): String {
        if (maxWidth <= 8f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellW = paint.measureText(ellipsis)
        val count = paint.breakText(text, true, (maxWidth - ellW).coerceAtLeast(4f), null)
        return text.take(count).trimEnd() + ellipsis
    }

    private fun scoreColorInt(score: Int): Int = when {
        score >= 80 -> COL_EMERALD
        score >= 60 -> COL_SKY
        score >= 40 -> COL_AMBER
        else -> COL_ROSE
    }

    private class PageCursor(
        private val doc: PdfDocument,
        private val payload: StructuredReportPayload,
        private val s: ReportStrings,
        private val type: ReportPeriodType
    ) {
        private var currentPage: PdfDocument.Page? = null
        lateinit var canvas: Canvas
        var pageNumber: Int = 0
        var y: Float = MARGIN_TOP

        fun startFirstPage() {
            startNewPage(drawCompactHeader = false)
        }

        fun ensureSpace(neededHeight: Float) {
            if (y + neededHeight > PAGE_HEIGHT - MARGIN_BOTTOM) {
                finishCurrentPage()
                startNewPage(drawCompactHeader = true)
            }
        }

        private fun startNewPage(drawCompactHeader: Boolean) {
            pageNumber++
            val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            val page = doc.startPage(info)
            currentPage = page
            canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            y = MARGIN_TOP

            if (drawCompactHeader) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COL_SLATE_MID
                    textSize = 8f
                }
                canvas.drawText("DayLens AI  ·  ${s.titleFor(type)} (${payload.periodKey})", MARGIN_H, y - 10f, p)
                canvas.drawLine(MARGIN_H, y - 4f, PAGE_WIDTH - MARGIN_H, y - 4f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BORDER; strokeWidth = 0.7f })
                y += 4f
            }
        }

        fun finishCurrentPage() {
            val page = currentPage ?: return
            // Footer line & page number
            val footerY = PAGE_HEIGHT - 22f
            canvas.drawLine(MARGIN_H, footerY - 12f, PAGE_WIDTH - MARGIN_H, footerY - 12f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COL_BORDER; strokeWidth = 0.7f })
            val leftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COL_SLATE_LIGHT
                textSize = 7.5f
            }
            val rightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COL_SLATE_MID
                textSize = 7.8f
                textAlign = Paint.Align.RIGHT
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText("DayLens AI  ·  ${payload.periodKey}  ·  ${payload.startDate}", MARGIN_H, footerY, leftPaint)
            canvas.drawText("${s.pageLabel} $pageNumber", PAGE_WIDTH - MARGIN_H, footerY, rightPaint)
            doc.finishPage(page)
            currentPage = null
        }
    }
}
