package com.daylens.ai.domain.report

import com.daylens.ai.data.repository.CondensedDailyRollupJson
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.ReportPeriodType
import com.daylens.ai.domain.scoring.TimelineAlignmentStatus
import com.daylens.ai.domain.scoring.TimelineComparisonRow
import com.daylens.ai.util.Formatters
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@Serializable
data class PillarScoreRow(
    val label: String,
    val score: Float,
    val maxPts: Int
)

@Serializable
data class AppUsageRow(
    val label: String,
    val packageName: String = "",
    val category: String = "",
    val minutes: Int,
    val lateNightMinutes: Int = 0
)

@Serializable
data class TrendPoint(
    val label: String,
    val totalScore: Int,
    val productiveMinutes: Int = 0,
    val distractingMinutes: Int = 0,
    val screenMinutes: Int = 0,
    val steps: Int = 0,
    val sleepMinutes: Int = 0,
    val workoutMinutes: Int = 0
)

@Serializable
data class CorrelationMetrics(
    val sleepVsScore: Float = 0f,
    val distractionVsScore: Float = 0f,
    val stepsVsScore: Float = 0f,
    val sampleSize: Int = 0
)

@Serializable
data class SubPeriodHighlight(
    val periodKey: String,
    val score: Int,
    val productiveMinutes: Int,
    val distractingMinutes: Int,
    val steps: Int,
    val sleepMinutes: Int,
    val completedTasks: Int,
    val plannedTasks: Int
)

@Serializable
data class StructuredReportPayload(
    val schemaVersion: Int = 1,
    val periodType: String,
    val periodKey: String,
    val startDate: String,
    val endDate: String,
    val languageCode: String = AppLanguage.UZ.code,
    val generatedAtMs: Long = System.currentTimeMillis(),
    val isPrivateDay: Boolean = false,
    val aiNarrativePending: Boolean = false,
    val totalScore: Int,
    val previousPeriodKey: String? = null,
    val previousScore: Int? = null,
    val scoreDelta: Int = 0,
    val pillars: List<PillarScoreRow> = emptyList(),
    val executiveSummary: String = "",
    val topWins: List<String> = emptyList(),
    val timeLeaks: List<String> = emptyList(),
    val skippedRootCauses: List<String> = emptyList(),
    val crossMetricInsights: List<String> = emptyList(),
    val nextPeriodActionPlan: List<String> = emptyList(),
    val plannedTasks: Int = 0,
    val completedTasks: Int = 0,
    val skippedTasks: Int = 0,
    val pendingTasks: Int = 0,
    val plannedMinutes: Int = 0,
    val actualLoggedMinutes: Int = 0,
    val planCompletionPercent: Int = 0,
    val planVsActualRows: List<TimelineComparisonRow> = emptyList(),
    val subPeriodRows: List<SubPeriodHighlight> = emptyList(),
    val bestPeriodLabel: String = "-",
    val bestPeriodScore: Int = 0,
    val worstPeriodLabel: String = "-",
    val worstPeriodScore: Int = 0,
    val totalScreenMinutes: Int = 0,
    val productiveScreenMinutes: Int = 0,
    val neutralScreenMinutes: Int = 0,
    val distractingScreenMinutes: Int = 0,
    val lateNightMinutes: Int = 0,
    val unlockCount: Int = 0,
    val peakDistractingHour: Int = -1,
    val topApps: List<AppUsageRow> = emptyList(),
    val steps: Int = 0,
    val stepGoal: Int = 8000,
    val sleepMinutes: Int = 0,
    val sleepGoalMinutes: Int = 450,
    val workoutMinutes: Int = 0,
    val activeCalories: Int = 0,
    val avgHeartRate: Int = 0,
    val checkInCount: Int = 0,
    val avgEnergy: Float = 0f,
    val avgMood: Float = 0f,
    val correlations: CorrelationMetrics = CorrelationMetrics(),
    val trendSeries: List<TrendPoint> = emptyList(),
    val rollupNode: PeriodRollupNode? = null,
    val dailyRollup: CondensedDailyRollupJson? = null,
    val deterministicNote: String = ""
)

data class ReportStrings(
    val language: AppLanguage,
    val reportTitleDaily: String,
    val reportTitleWeekly: String,
    val reportTitleMonthly: String,
    val reportTitleYearly: String,
    val generatedAt: String,
    val overallScore: String,
    val vsPrevious: String,
    val baseline: String,
    val executiveSummary: String,
    val aiPendingNote: String,
    val privateDayTitle: String,
    val privateDayNotice: String,
    val pillarBreakdown: String,
    val pillarPlan: String,
    val pillarDeepWork: String,
    val pillarDigital: String,
    val pillarHealth: String,
    val pillarConsistency: String,
    val planVsActualTitle: String,
    val timelineTitle: String,
    val subPeriodTitle: String,
    val bestWorstTitle: String,
    val bestLabel: String,
    val worstLabel: String,
    val screenTimeTitle: String,
    val totalScreen: String,
    val productive: String,
    val neutral: String,
    val distracting: String,
    val lateNight: String,
    val unlocks: String,
    val peakHour: String,
    val topAppsTitle: String,
    val healthTitle: String,
    val stepsLabel: String,
    val sleepLabel: String,
    val workoutLabel: String,
    val caloriesLabel: String,
    val heartRateLabel: String,
    val energyMoodLabel: String,
    val correlationsTitle: String,
    val sleepVsScore: String,
    val distractionVsScore: String,
    val stepsVsScore: String,
    val trendTitle: String,
    val critiqueTitle: String,
    val topWins: String,
    val timeLeaks: String,
    val skippedRootCauses: String,
    val crossMetricInsights: String,
    val nextActionPlan: String,
    val colWindow: String,
    val colPlanned: String,
    val colActual: String,
    val colStatus: String,
    val colPeriod: String,
    val colScore: String,
    val colProdDist: String,
    val colStepsSleep: String,
    val colTasks: String,
    val colApp: String,
    val colCategory: String,
    val colTime: String,
    val colLate: String,
    val noData: String,
    val daysCountLabel: String,
    val avgPrefix: String,
    val totalPrefix: String,
    val pageLabel: String,
    val ofTasksDone: String
) {
    fun titleFor(type: ReportPeriodType): String = when (type) {
        ReportPeriodType.DAILY -> reportTitleDaily
        ReportPeriodType.WEEKLY -> reportTitleWeekly
        ReportPeriodType.MONTHLY -> reportTitleMonthly
        ReportPeriodType.YEARLY -> reportTitleYearly
    }

    fun formatAlignment(status: TimelineAlignmentStatus): String = when (language) {
        AppLanguage.UZ -> when (status) {
            TimelineAlignmentStatus.ON_TRACK -> "Vaqtida"
            TimelineAlignmentStatus.COMPLETED_SHIFTED -> "Bajarildi (ko'chirildi)"
            TimelineAlignmentStatus.PARTIAL_OVERLAP -> "Qisman"
            TimelineAlignmentStatus.SKIPPED -> "O'tkazib yuborildi"
            TimelineAlignmentStatus.PENDING -> "Kutilmoqda"
            TimelineAlignmentStatus.UNPLANNED_PRODUCTIVE -> "Rejasiz foydali"
            TimelineAlignmentStatus.UNPLANNED_DISTRACTION -> "Rejasiz chalg'ish"
            TimelineAlignmentStatus.UNPLANNED_NEUTRAL -> "Rejasiz neytral"
        }
        AppLanguage.RU -> when (status) {
            TimelineAlignmentStatus.ON_TRACK -> "По плану"
            TimelineAlignmentStatus.COMPLETED_SHIFTED -> "Выполнено (смещено)"
            TimelineAlignmentStatus.PARTIAL_OVERLAP -> "Частично"
            TimelineAlignmentStatus.SKIPPED -> "Пропущено"
            TimelineAlignmentStatus.PENDING -> "Ожидает"
            TimelineAlignmentStatus.UNPLANNED_PRODUCTIVE -> "Внеплан. полезное"
            TimelineAlignmentStatus.UNPLANNED_DISTRACTION -> "Внеплан. отвлечение"
            TimelineAlignmentStatus.UNPLANNED_NEUTRAL -> "Внеплан. нейтральное"
        }
        AppLanguage.EN -> when (status) {
            TimelineAlignmentStatus.ON_TRACK -> "On Track"
            TimelineAlignmentStatus.COMPLETED_SHIFTED -> "Done (Shifted)"
            TimelineAlignmentStatus.PARTIAL_OVERLAP -> "Partial"
            TimelineAlignmentStatus.SKIPPED -> "Skipped"
            TimelineAlignmentStatus.PENDING -> "Pending"
            TimelineAlignmentStatus.UNPLANNED_PRODUCTIVE -> "Unplanned Prod."
            TimelineAlignmentStatus.UNPLANNED_DISTRACTION -> "Unplanned Distr."
            TimelineAlignmentStatus.UNPLANNED_NEUTRAL -> "Unplanned Neutral"
        }
    }

    companion object {
        fun forLanguage(lang: AppLanguage): ReportStrings = when (lang) {
            AppLanguage.UZ -> ReportStrings(
                language = AppLanguage.UZ,
                reportTitleDaily = "Kunlik Hisobot",
                reportTitleWeekly = "Haftalik Hisobot",
                reportTitleMonthly = "Oylik Hisobot",
                reportTitleYearly = "Yillik Hisobot",
                generatedAt = "Yaratilgan vaqt",
                overallScore = "Umumiy Ball",
                vsPrevious = "oldingi davrga nisbatan",
                baseline = "Boshlang'ich davr",
                executiveSummary = "Qisqa AI Xulosasi",
                aiPendingNote = "Oflayn yoki AI javobi mavjud emasligi sababli deterministik hisobot yaratildi. Internet tiklangach AI tahlilini qayta ishga tushirishingiz mumkin.",
                privateDayTitle = "Maxfiy kun — AI va bulut sinxronizatsiyasi o'chirilgan",
                privateDayNotice = "Bu kun maxfiy (Private Day) deb belgilangan. Shaxsiy ma'lumotlaringizni himoya qilish maqsadida bulutli AI tahlili hamda Google Drive sinxronizatsiyasi o'tkazib yuborildi. Faqat lokal metrikalar hisoblandi.",
                pillarBreakdown = "2 Ustun: Produktivlik va Salomatlik",
                pillarPlan = "Produktivlik (AI)",
                pillarDeepWork = "Chuqur ish / O'qish",
                pillarDigital = "Raqamli intizom",
                pillarHealth = "Salomatlik (AI)",
                pillarConsistency = "Barqarorlik",
                planVsActualTitle = "Reja va Amaliyot Taqqoslash",
                timelineTitle = "Xronologik Vaqt Jadvali",
                subPeriodTitle = "Ichki Davrlar Kesimi",
                bestWorstTitle = "Eng yaxshi va eng zaif davrlar",
                bestLabel = "Eng yaxshi",
                worstLabel = "Eng zaif",
                screenTimeTitle = "Ekran Vaqti Tahlili",
                totalScreen = "Jami",
                productive = "Foydali",
                neutral = "Neytral",
                distracting = "Chalg'ituvchi",
                lateNight = "Tungi vaqt",
                unlocks = "Qulf ochishlar",
                peakHour = "Eng chalg'ituvchi soat",
                topAppsTitle = "Top Ilovalar",
                healthTitle = "Salomatlik va Faollik",
                stepsLabel = "Qadamlar",
                sleepLabel = "Uyqu",
                workoutLabel = "Mashg'ulot",
                caloriesLabel = "Faol kaloriya",
                heartRateLabel = "O'rtacha puls",
                energyMoodLabel = "Energiya / Kayfiyat",
                correlationsTitle = "Ko'rsatkichlararo Bog'liqlik (Pearson r)",
                sleepVsScore = "Uyqu va Ball",
                distractionVsScore = "Chalg'ish va Ball",
                stepsVsScore = "Qadamlar va Ball",
                trendTitle = "Ball Dinamikasi",
                critiqueTitle = "Halol AI Tanqid va Tavsiyalar",
                topWins = "Asosiy Yutuqlar",
                timeLeaks = "Vaqt Yo'qotishlari",
                skippedRootCauses = "Qoldirilgan Vazifalar Sabablari",
                crossMetricInsights = "Chuqur Tahliliy Xulosalar",
                nextActionPlan = "Keyingi Davr Harakatlar Rejasi",
                colWindow = "Vaqt",
                colPlanned = "Reja",
                colActual = "Amaliyot",
                colStatus = "Holat",
                colPeriod = "Davr",
                colScore = "Ball",
                colProdDist = "Foyd./Chalg'.",
                colStepsSleep = "Qadam/Uyqu",
                colTasks = "Vazifalar",
                colApp = "Ilova",
                colCategory = "Toifa",
                colTime = "Vaqt",
                colLate = "Tungi",
                noData = "Ma'lumot yo'q",
                daysCountLabel = "kun",
                avgPrefix = "O'rt.",
                totalPrefix = "Jami",
                pageLabel = "Sahifa",
                ofTasksDone = "bajarildi"
            )
            AppLanguage.RU -> ReportStrings(
                language = AppLanguage.RU,
                reportTitleDaily = "Дневной отчёт",
                reportTitleWeekly = "Недельный отчёт",
                reportTitleMonthly = "Месячный отчёт",
                reportTitleYearly = "Годовой отчёт",
                generatedAt = "Сформировано",
                overallScore = "Общий балл",
                vsPrevious = "к прошлому периоду",
                baseline = "Базовый период",
                executiveSummary = "Краткое резюме ИИ",
                aiPendingNote = "Из-за отсутствия сети или ошибки ИИ сохранён полный детерминированный отчёт. Повторите генерацию ИИ-анализа при появлении подключения.",
                privateDayTitle = "Приватный день — ИИ и облачная синхронизация пропущены",
                privateDayNotice = "Этот день отмечен как приватный (Private Day). Для защиты личных данных облачный запрос к ИИ и загрузка в Google Drive отключены. Рассчитаны только локальные показатели.",
                pillarBreakdown = "2 критерия: Продуктивность и Здоровье",
                pillarPlan = "Продуктивность (ИИ)",
                pillarDeepWork = "Глубокая работа",
                pillarDigital = "Цифровая дисциплина",
                pillarHealth = "Здоровье (ИИ)",
                pillarConsistency = "Регулярность",
                planVsActualTitle = "План vs Факт",
                timelineTitle = "Хронология дня",
                subPeriodTitle = "Сводка по подпериодам",
                bestWorstTitle = "Лучший и слабый периоды",
                bestLabel = "Лучший",
                worstLabel = "Слабый",
                screenTimeTitle = "Анализ экранного времени",
                totalScreen = "Всего",
                productive = "Полезное",
                neutral = "Нейтральное",
                distracting = "Отвлекающее",
                lateNight = "Ночное",
                unlocks = "Разблокировки",
                peakHour = "Пик отвлечений",
                topAppsTitle = "Топ приложений",
                healthTitle = "Здоровье и активность",
                stepsLabel = "Шаги",
                sleepLabel = "Сон",
                workoutLabel = "Тренировки",
                caloriesLabel = "Акт. калории",
                heartRateLabel = "Ср. пульс",
                energyMoodLabel = "Энергия / Настроение",
                correlationsTitle = "Корреляции метрик (Пирсон r)",
                sleepVsScore = "Сон и балл",
                distractionVsScore = "Отвлечения и балл",
                stepsVsScore = "Шаги и балл",
                trendTitle = "Динамика балла",
                critiqueTitle = "Честный разбор и план действий",
                topWins = "Главные победы",
                timeLeaks = "Утечки времени",
                skippedRootCauses = "Причины пропусков задач",
                crossMetricInsights = "Межметрические инсайты",
                nextActionPlan = "План на следующий период",
                colWindow = "Время",
                colPlanned = "План",
                colActual = "Факт",
                colStatus = "Статус",
                colPeriod = "Период",
                colScore = "Балл",
                colProdDist = "Пол./Отвл.",
                colStepsSleep = "Шаги/Сон",
                colTasks = "Задачи",
                colApp = "Приложение",
                colCategory = "Категория",
                colTime = "Время",
                colLate = "Ночь",
                noData = "Нет данных",
                daysCountLabel = "дн.",
                avgPrefix = "Ср.",
                totalPrefix = "Всего",
                pageLabel = "Стр.",
                ofTasksDone = "выполнено"
            )
            AppLanguage.EN -> ReportStrings(
                language = AppLanguage.EN,
                reportTitleDaily = "Daily Report",
                reportTitleWeekly = "Weekly Report",
                reportTitleMonthly = "Monthly Report",
                reportTitleYearly = "Yearly Report",
                generatedAt = "Generated",
                overallScore = "Overall Score",
                vsPrevious = "vs previous period",
                baseline = "Baseline period",
                executiveSummary = "Executive AI Summary",
                aiPendingNote = "Offline or AI API unavailable — a full deterministic report was generated. Tap Retry Pending AI once connected to enrich this narrative.",
                privateDayTitle = "Private Day — AI & Cloud Sync Skipped",
                privateDayNotice = "This day is marked as a Private Day. Cloud AI analysis and Google Drive sync were intentionally skipped to protect your privacy. Only local deterministic metrics are shown.",
                pillarBreakdown = "2-Pillar Breakdown: Productivity & Health",
                pillarPlan = "Productivity (AI)",
                pillarDeepWork = "Deep Work / Study",
                pillarDigital = "Digital Discipline",
                pillarHealth = "Health (AI)",
                pillarConsistency = "Consistency",
                planVsActualTitle = "Plan vs Actual Comparison",
                timelineTitle = "Chronological Timeline",
                subPeriodTitle = "Sub-Period Breakdown",
                bestWorstTitle = "Best & Worst Periods",
                bestLabel = "Best",
                worstLabel = "Worst",
                screenTimeTitle = "Screen Time Breakdown",
                totalScreen = "Total",
                productive = "Productive",
                neutral = "Neutral",
                distracting = "Distracting",
                lateNight = "Late-Night",
                unlocks = "Unlocks",
                peakHour = "Peak Distraction Hour",
                topAppsTitle = "Top Apps",
                healthTitle = "Health & Readiness",
                stepsLabel = "Steps",
                sleepLabel = "Sleep",
                workoutLabel = "Workouts",
                caloriesLabel = "Active Calories",
                heartRateLabel = "Avg Heart Rate",
                energyMoodLabel = "Energy / Mood",
                correlationsTitle = "Cross-Metric Correlations (Pearson r)",
                sleepVsScore = "Sleep vs Score",
                distractionVsScore = "Distraction vs Score",
                stepsVsScore = "Steps vs Score",
                trendTitle = "Score Trend",
                critiqueTitle = "Honest AI Critique & Action Plan",
                topWins = "Top Wins",
                timeLeaks = "Time Leaks",
                skippedRootCauses = "Skipped-Task Root Causes",
                crossMetricInsights = "Cross-Metric Insights",
                nextActionPlan = "Next Period Action Plan",
                colWindow = "Window",
                colPlanned = "Planned",
                colActual = "Actual",
                colStatus = "Status",
                colPeriod = "Period",
                colScore = "Score",
                colProdDist = "Prod/Dist",
                colStepsSleep = "Steps/Sleep",
                colTasks = "Tasks",
                colApp = "App",
                colCategory = "Category",
                colTime = "Time",
                colLate = "Late",
                noData = "No data",
                daysCountLabel = "days",
                avgPrefix = "Avg",
                totalPrefix = "Total",
                pageLabel = "Page",
                ofTasksDone = "done"
            )
        }
    }
}

object ReportMarkdownRenderer {

    private val DT_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun render(payload: StructuredReportPayload): String {
        val lang = AppLanguage.fromCode(payload.languageCode)
        val s = ReportStrings.forLanguage(lang)
        val type = ReportPeriodType.fromString(payload.periodType)
        val isDaily = type == ReportPeriodType.DAILY
        val generatedStr = Instant.ofEpochMilli(payload.generatedAtMs)
            .atZone(ZoneId.systemDefault())
            .format(DT_FMT)

        val sb = StringBuilder()
        sb.appendLine("# DayLens AI — ${s.titleFor(type)} (${payload.periodKey})")
        sb.appendLine()
        val rangeLabel = if (payload.startDate == payload.endDate) payload.startDate else "${payload.startDate} – ${payload.endDate}"
        sb.appendLine("**Period:** $rangeLabel  ")
        sb.appendLine("**${s.generatedAt}:** $generatedStr")
        sb.appendLine()

        // Overall score & delta
        val deltaText = when {
            payload.previousPeriodKey == null -> s.baseline
            payload.scoreDelta > 0 -> "+${payload.scoreDelta} ${s.vsPrevious} (${payload.previousPeriodKey})"
            payload.scoreDelta < 0 -> "${payload.scoreDelta} ${s.vsPrevious} (${payload.previousPeriodKey})"
            else -> "0 ${s.vsPrevious} (${payload.previousPeriodKey})"
        }
        sb.appendLine("## 1. ${s.overallScore}")
        sb.appendLine("- **${payload.totalScore} / 100** ($deltaText)")
        sb.appendLine("- **${s.colTasks}:** ${payload.completedTasks}/${payload.plannedTasks} ${s.ofTasksDone} (${payload.planCompletionPercent}%) · Skipped: ${payload.skippedTasks}")
        if (!isDaily && payload.rollupNode != null) {
            sb.appendLine("- **${s.daysCountLabel}:** ${payload.rollupNode.daysCount} ${s.daysCountLabel}")
        }
        sb.appendLine()

        // 5-pillar table
        sb.appendLine("### ${s.pillarBreakdown}")
        sb.appendLine("| Pillar | Score | Max | % |")
        sb.appendLine("| :--- | ---: | ---: | ---: |")
        payload.pillars.forEach { p ->
            val pct = if (p.maxPts > 0) ((p.score / p.maxPts) * 100f).toInt().coerceIn(0, 100) else 0
            sb.appendLine("| ${p.label} | ${formatOneDecimal(p.score)} | ${p.maxPts} | ${pct}% |")
        }
        sb.appendLine()

        // Executive summary
        sb.appendLine("## 2. ${s.executiveSummary}")
        if (payload.isPrivateDay) {
            sb.appendLine("> **${s.privateDayTitle}**  ")
            sb.appendLine("> ${s.privateDayNotice}")
        } else {
            if (payload.aiNarrativePending) {
                sb.appendLine("> *${s.aiPendingNote}*")
                sb.appendLine()
            }
            sb.appendLine(payload.executiveSummary.ifBlank { s.noData })
        }
        sb.appendLine()

        // Section 3: Plan vs Actual (Daily) or Best/Worst + Sub-Periods (Weekly+)
        if (isDaily) {
            sb.appendLine("## 3. ${s.planVsActualTitle}")
            if (payload.planVsActualRows.isEmpty()) {
                sb.appendLine("_${s.noData}_")
            } else {
                sb.appendLine("| ${s.colWindow} | ${s.colPlanned} | ${s.colActual} | ${s.colStatus} |")
                sb.appendLine("| :--- | :--- | :--- | :--- |")
                payload.planVsActualRows.forEach { row ->
                    val plannedStr = row.plannedTitle?.let { "${sanitizeMd(it)} (${row.plannedMinutes}m)" } ?: "—"
                    val actualStr = row.actualTitle?.let { "${sanitizeMd(it)} (${row.actualMinutes}m)" } ?: "—"
                    val statusStr = s.formatAlignment(row.alignmentStatus) +
                        if (row.skipReason.isNotBlank()) " (${sanitizeMd(row.skipReason)})" else ""
                    sb.appendLine("| ${row.timeWindow} | $plannedStr | $actualStr | $statusStr |")
                }
            }
        } else {
            sb.appendLine("## 3. ${s.subPeriodTitle}")
            sb.appendLine("- **${s.bestLabel}:** ${payload.bestPeriodLabel} (${payload.bestPeriodScore}/100)")
            sb.appendLine("- **${s.worstLabel}:** ${payload.worstPeriodLabel} (${payload.worstPeriodScore}/100)")
            sb.appendLine()
            if (payload.subPeriodRows.isEmpty()) {
                sb.appendLine("_${s.noData}_")
            } else {
                sb.appendLine("| ${s.colPeriod} | ${s.colScore} | ${s.colProdDist} | ${s.colStepsSleep} | ${s.colTasks} |")
                sb.appendLine("| :--- | ---: | :--- | :--- | ---: |")
                payload.subPeriodRows.forEach { row ->
                    val prodDist = "${Formatters.formatMinutes(row.productiveMinutes)} / ${Formatters.formatMinutes(row.distractingMinutes)}"
                    val stepsSleep = "${row.steps} / ${Formatters.formatMinutes(row.sleepMinutes)}"
                    sb.appendLine("| ${row.periodKey} | ${row.score} | $prodDist | $stepsSleep | ${row.completedTasks}/${row.plannedTasks} |")
                }
            }
        }
        sb.appendLine()

        // Section 4: Screen time
        sb.appendLine("## 4. ${s.screenTimeTitle}")
        sb.appendLine("- **${s.totalScreen}:** ${Formatters.formatMinutes(payload.totalScreenMinutes)}")
        sb.appendLine("- **${s.productive}:** ${Formatters.formatMinutes(payload.productiveScreenMinutes)}")
        sb.appendLine("- **${s.neutral}:** ${Formatters.formatMinutes(payload.neutralScreenMinutes)}")
        sb.appendLine("- **${s.distracting}:** ${Formatters.formatMinutes(payload.distractingScreenMinutes)}")
        sb.appendLine("- **${s.lateNight}:** ${Formatters.formatMinutes(payload.lateNightMinutes)}")
        if (isDaily) {
            sb.appendLine("- **${s.unlocks}:** ${payload.unlockCount}")
            if (payload.peakDistractingHour in 0..23) {
                sb.appendLine("- **${s.peakHour}:** %02d:00".format(payload.peakDistractingHour))
            }
        }
        if (payload.topApps.isNotEmpty() && !payload.isPrivateDay) {
            sb.appendLine()
            sb.appendLine("### ${s.topAppsTitle}")
            sb.appendLine("| ${s.colApp} | ${s.colCategory} | ${s.colTime} | ${s.colLate} |")
            sb.appendLine("| :--- | :--- | ---: | ---: |")
            payload.topApps.forEach { app ->
                sb.appendLine("| ${sanitizeMd(app.label)} | ${app.category.ifBlank { "-" }} | ${Formatters.formatMinutes(app.minutes)} | ${Formatters.formatMinutes(app.lateNightMinutes)} |")
            }
        }
        sb.appendLine()

        // Section 5: Health
        sb.appendLine("## 5. ${s.healthTitle}")
        val stepPct = if (payload.stepGoal > 0) ((payload.steps * 100.0) / payload.stepGoal).toInt() else 0
        val sleepPct = if (payload.sleepGoalMinutes > 0) ((payload.sleepMinutes * 100.0) / payload.sleepGoalMinutes).toInt() else 0
        val avgTag = if (isDaily) "" else " (${s.avgPrefix})"
        sb.appendLine("- **${s.stepsLabel}$avgTag:** ${payload.steps} / ${payload.stepGoal} ($stepPct%)")
        sb.appendLine("- **${s.sleepLabel}$avgTag:** ${Formatters.formatMinutes(payload.sleepMinutes)} / ${Formatters.formatMinutes(payload.sleepGoalMinutes)} ($sleepPct%)")
        sb.appendLine("- **${s.workoutLabel}:** ${Formatters.formatMinutes(payload.workoutMinutes)}")
        if (payload.activeCalories > 0) {
            sb.appendLine("- **${s.caloriesLabel}:** ${payload.activeCalories} kcal")
        }
        if (payload.avgHeartRate > 0) {
            sb.appendLine("- **${s.heartRateLabel}:** ${payload.avgHeartRate} bpm")
        }
        if (payload.avgEnergy > 0f || payload.avgMood > 0f) {
            sb.appendLine("- **${s.energyMoodLabel}:** ${formatOneDecimal(payload.avgEnergy)}/5 · ${formatOneDecimal(payload.avgMood)}/5")
        }
        sb.appendLine()

        // Section 6: Correlations
        sb.appendLine("## 6. ${s.correlationsTitle}")
        sb.appendLine("- **${s.sleepVsScore}:** r = ${formatTwoDecimal(payload.correlations.sleepVsScore)} (${describeCorrelation(payload.correlations.sleepVsScore, lang)})")
        sb.appendLine("- **${s.distractionVsScore}:** r = ${formatTwoDecimal(payload.correlations.distractionVsScore)} (${describeCorrelation(payload.correlations.distractionVsScore, lang)})")
        sb.appendLine("- **${s.stepsVsScore}:** r = ${formatTwoDecimal(payload.correlations.stepsVsScore)} (${describeCorrelation(payload.correlations.stepsVsScore, lang)})")
        sb.appendLine()

        // Section 7: Honest Critique
        sb.appendLine("## 7. ${s.critiqueTitle}")
        appendBulletSection(sb, s.topWins, payload.topWins, s.noData)
        appendBulletSection(sb, s.timeLeaks, payload.timeLeaks, s.noData)
        appendBulletSection(sb, s.skippedRootCauses, payload.skippedRootCauses, s.noData)
        appendBulletSection(sb, s.crossMetricInsights, payload.crossMetricInsights, s.noData)
        appendBulletSection(sb, s.nextActionPlan, payload.nextPeriodActionPlan, s.noData)

        return sb.toString().trimEnd() + "\n"
    }

    private fun appendBulletSection(sb: StringBuilder, heading: String, items: List<String>, emptyText: String) {
        sb.appendLine("### $heading")
        if (items.isEmpty()) {
            sb.appendLine("- _${emptyText}_")
        } else {
            items.forEach { sb.appendLine("- $it") }
        }
        sb.appendLine()
    }

    private fun sanitizeMd(text: String): String =
        text.replace("|", "/").replace("\n", " ").trim()

    fun formatOneDecimal(v: Float): String = "%.1f".format(v)
    fun formatTwoDecimal(v: Float): String = "%.2f".format(v)

    fun describeCorrelation(r: Float, lang: AppLanguage): String {
        val a = abs(r)
        return when (lang) {
            AppLanguage.UZ -> when {
                a < 0.15f -> "deyarli bog'liqlik yo'q"
                r > 0 && a >= 0.5f -> "kuchli ijobiy"
                r > 0 -> "mo'tadil ijobiy"
                a >= 0.5f -> "kuchli salbiy"
                else -> "mo'tadil salbiy"
            }
            AppLanguage.RU -> when {
                a < 0.15f -> "связь почти отсутствует"
                r > 0 && a >= 0.5f -> "сильная положительная"
                r > 0 -> "умеренная положительная"
                a >= 0.5f -> "сильная отрицательная"
                else -> "умеренная отрицательная"
            }
            AppLanguage.EN -> when {
                a < 0.15f -> "negligible"
                r > 0 && a >= 0.5f -> "strong positive"
                r > 0 -> "moderate positive"
                a >= 0.5f -> "strong negative"
                else -> "moderate negative"
            }
        }
    }
}
