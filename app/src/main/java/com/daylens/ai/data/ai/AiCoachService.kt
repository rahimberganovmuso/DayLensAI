package com.daylens.ai.data.ai

import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.domain.logging.NaturalLanguageActivityParser
import com.daylens.ai.domain.logging.ParsedActivityDraft
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.PlanPriority
import com.daylens.ai.domain.model.PlanStatus
import com.daylens.ai.util.Formatters
import java.time.LocalDate
import java.time.LocalTime

class AiCoachService(
    private val db: DayLensDatabase,
    private val settingsRepository: SettingsRepository,
    private val router: AiProviderRouter
) {

    private fun languageInstruction(lang: AppLanguage): String = when (lang) {
        AppLanguage.UZ -> "Write all natural-language text, explanations, warnings, and coaching advice in natural, clear Uzbek (O'zbek tilida, lotin yozuvida)."
        AppLanguage.EN -> "Write all natural-language text, explanations, warnings, and coaching advice in clear, direct English."
        AppLanguage.RU -> "Write all natural-language text, explanations, warnings, and coaching advice in clear, natural Russian (на русском языке)."
    }

    suspend fun parseNaturalActivityLog(
        date: LocalDate,
        rawInput: String
    ): List<ParsedActivityDraft> {
        val summary = db.dailySummaryDao().getByDate(date.toString())
        if (summary?.isPrivateDay == true) {
            return NaturalLanguageActivityParser.parseOffline(rawInput)
        }
        val settings = settingsRepository.current()
        val categories = settings.customCategories.joinToString(", ")

        val systemPrompt = """
            You convert natural-language daily activity check-ins into structured JSON rows.
            Allowed categories: [$categories].
            Return strictly JSON:
            {"activities":[{"title":"...","startTime":"HH:mm","endTime":"HH:mm","category":"...","energy":3,"mood":3,"notes":""}]}
        """.trimIndent()

        val result = router.completeValidatedJson(
            systemPrompt = systemPrompt,
            userPrompt = "Current local time: ${LocalTime.now().withSecond(0).withNano(0)}. User input: $rawInput",
            serializer = AiActivityParseResponse.serializer(),
            validator = { require(it.activities.isNotEmpty()) { "Activities list empty" } }
        )

        return result.getOrNull()?.activities
            ?.takeIf { it.isNotEmpty() }
            ?: NaturalLanguageActivityParser.parseOffline(rawInput)
    }

    suspend fun critiqueAndBuildPlan(
        targetDate: LocalDate,
        userPlanText: String
    ): PlanCritiquePayload {
        val settings = settingsRepository.current()
        val lang = settings.language
        val todayIso = LocalDate.now().toString()
        val todaySummary = db.dailySummaryDao().getByDate(todayIso)
        val isPrivateContext = todaySummary?.isPrivateDay == true ||
            db.dailySummaryDao().getByDate(targetDate.toString())?.isPrivateDay == true

        val offlineFallback = {
            buildDeterministicCritiqueFallback(
                targetDate = targetDate,
                rawText = userPlanText,
                lang = lang,
                lateStartHour = settings.lateNightStartHour,
                recentDistractingMinutes = ((todaySummary?.distractingScreenMs ?: 0L) / 60_000L).toInt()
            )
        }

        if (isPrivateContext) {
            return offlineFallback()
        }

        val recentContext = buildString {
            appendLine("User targets: Step goal=${settings.dailyStepGoal}, Deep work goal=${settings.dailyDeepWorkGoalMinutes}m, Sleep goal=${settings.dailySleepGoalMinutes}m, Distracting limit=${settings.distractingLimitMinutes}m, Sleep protection starts=${settings.lateNightStartHour}:00.")
            if (todaySummary != null && !todaySummary.isPrivateDay) {
                appendLine("Recent stats ($todayIso): Score=${todaySummary.totalScore}/100, Distracting screen=${todaySummary.distractingScreenMs / 60_000L}m, Late-night screen=${todaySummary.lateNightScreenMs / 60_000L}m, Steps=${todaySummary.steps}, Sleep=${todaySummary.sleepMinutes}m.")
            }
            appendLine("Allowed categories: ${settings.customCategories.joinToString(", ")}")
        }

        val systemPrompt = """
            You are DayLens AI Coach — an honest, supportive productivity & health planner.
            ${languageInstruction(lang)}
            Parse the user's plan for $targetDate into structured tasks AND run a rigorous 5-point Plan Critique:
            1. Total time realism / overbooking (>9-10h of intense tasks or overlapping slots)
            2. Missing breaks / buffers (>2.5h continuous deep work without 15-30m rest buffer)
            3. Sleep protection (workload extending past ${"%02d:00".format(settings.lateNightStartHour)} or cutting sleep < 7.5h)
            4. Low health / movement time (no walk, workout, or stretching block)
            5. Distracting-habit risks (vulnerable evening/post-study fatigue transitions)

            If the plan is weak or unrealistic, set "isPlanRealistic": false, explain clearly WHY in "critiqueSummary" and populate the specific warning strings in "flags", and provide concrete improved tasks (adding breaks, realistic durations, movement, earlier cutoff) in "suggestedRevisedPlan".

            Return ONLY valid JSON matching this exact schema:
            {
              "targetDate": "$targetDate",
              "isPlanRealistic": false,
              "critiqueSummary": "...",
              "flags": {
                "overbookedWarning": null,
                "missingBreaksWarning": null,
                "sleepProtectionWarning": null,
                "lowHealthWarning": null,
                "distractionRiskWarning": null
              },
              "parsedOriginalPlan": [
                {"title":"...","startTime":"09:00","endTime":"11:00","durationMinutes":120,"priority":"HIGH","category":"Study/University"}
              ],
              "suggestedRevisedPlan": [
                {"title":"...","startTime":"09:00","endTime":"10:45","durationMinutes":105,"priority":"HIGH","category":"Study/University"}
              ]
            }
        """.trimIndent()

        val userPrompt = "$recentContext\nUser's proposed plan for $targetDate:\n$userPlanText"

        return router.completeValidatedJson(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            serializer = PlanCritiquePayload.serializer(),
            validator = { payload ->
                require(payload.parsedOriginalPlan.isNotEmpty() || payload.suggestedRevisedPlan.isNotEmpty()) {
                    "Plan tasks missing"
                }
            }
        ).map {
            it.copy(
                targetDate = targetDate.toString(),
                usedCloudAi = true,
                cloudAiWarning = null
            ).validated()
        }.getOrElse { err ->
            offlineFallback().copy(
                usedCloudAi = false,
                cloudAiWarning = "Cloud AI unavailable (${err.message ?: "check API key in Settings"}) — generated with offline planner."
            )
        }
    }

    suspend fun replanRestOfDay(
        date: LocalDate = LocalDate.now(),
        now: LocalTime = LocalTime.now(),
        extraUserConstraint: String = ""
    ): PlanCritiquePayload {
        val settings = settingsRepository.current()
        val lang = settings.language
        val existingPlans = db.planItemDao().getByDate(date.toString())
        val remaining = existingPlans.filter {
            val st = PlanStatus.fromString(it.status)
            (st == PlanStatus.PENDING || st == PlanStatus.SNOOZED) &&
                !it.title.startsWith("Current time is", ignoreCase = true) &&
                !it.title.startsWith("My schedule broke down", ignoreCase = true) &&
                !it.title.startsWith("Re-plan ONLY", ignoreCase = true)
        }

        val todaySummary = db.dailySummaryDao().getByDate(date.toString())
        val fallback = {
            buildDeterministicReplanFallback(
                date = date,
                now = now,
                remaining = remaining,
                extraConstraint = extraUserConstraint,
                lang = lang,
                lateStartHour = settings.lateNightStartHour
            )
        }

        if (todaySummary?.isPrivateDay == true) {
            return fallback()
        }

        val systemPrompt = """
            You are DayLens AI Coach. ${languageInstruction(lang)}
            The user's schedule broke down at ${"%02d:%02d".format(now.hour, now.minute)} on $date.
            Re-schedule remaining tasks realistically between ${"%02d:%02d".format(now.hour, now.minute)} and ${"%02d:00".format(settings.lateNightStartHour)} with 15m recovery buffers, deferring low-priority overflow.
            Return ONLY valid JSON matching PlanCritiquePayload:
            {
              "targetDate": "$date",
              "isPlanRealistic": true,
              "critiqueSummary": "...",
              "flags": {"overbookedWarning": null, "missingBreaksWarning": null, "sleepProtectionWarning": null, "lowHealthWarning": null, "distractionRiskWarning": null},
              "parsedOriginalPlan": [{"title":"...","startTime":"HH:mm","endTime":"HH:mm","durationMinutes":60,"priority":"HIGH","category":"Study/University"}],
              "suggestedRevisedPlan": [{"title":"...","startTime":"HH:mm","endTime":"HH:mm","durationMinutes":60,"priority":"HIGH","category":"Study/University"}]
            }
        """.trimIndent()

        val tasksDesc = if (remaining.isEmpty()) {
            "No remaining tasks in DB."
        } else {
            remaining.joinToString("\n") {
                "- ${it.title} (${it.durationMinutes}m, priority=${it.priority}, category=${it.category}, originally ${Formatters.formatEpochTime(it.startTimeMs)})"
            }
        }
        val userPrompt = "Remaining tasks:\n$tasksDesc\nUser note: ${extraUserConstraint.ifBlank { "None" }}"

        return router.completeValidatedJson(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            serializer = PlanCritiquePayload.serializer(),
            validator = { require(it.suggestedRevisedPlan.isNotEmpty()) { "Empty revised plan" } }
        ).map {
            it.copy(
                targetDate = date.toString(),
                usedCloudAi = true,
                cloudAiWarning = null
            ).validated()
        }.getOrElse { err ->
            fallback().copy(
                usedCloudAi = false,
                cloudAiWarning = "Cloud AI unavailable (${err.message ?: "check API key in Settings"}) — generated with offline scheduler."
            )
        }
    }

    private fun buildDeterministicReplanFallback(
        date: LocalDate,
        now: LocalTime,
        remaining: List<PlanItemEntity>,
        extraConstraint: String,
        lang: AppLanguage,
        lateStartHour: Int
    ): PlanCritiquePayload {
        // Round current time up to next 15-min slot
        val roundedMin = ((now.minute / 15) + 1) * 15
        var cursor = if (roundedMin >= 60) {
            now.plusHours(1).withMinute(0).withSecond(0).withNano(0)
        } else {
            now.withMinute(roundedMin).withSecond(0).withNano(0)
        }
        val cutoff = LocalTime.of(lateStartHour.coerceIn(20, 23), 0)

        val customParsed = if (extraConstraint.isNotBlank()) {
            NaturalLanguageActivityParser.parseOffline(extraConstraint, defaultNow = cursor.plusHours(1))
        } else emptyList()

        val origList = when {
            customParsed.isNotEmpty() -> customParsed.map {
                AiParsedTaskJson(it.title, it.startTime, it.endTime, 60, "HIGH", it.category).normalized()
            }
            remaining.isNotEmpty() -> remaining.map {
                AiParsedTaskJson(
                    title = it.title,
                    startTime = Formatters.formatEpochTime(it.startTimeMs),
                    endTime = Formatters.formatEpochTime(it.endTimeMs),
                    durationMinutes = it.durationMinutes,
                    priority = it.priority,
                    category = it.category
                ).normalized()
            }
            else -> emptyList()
        }

        val revised = mutableListOf<AiParsedTaskJson>()
        var deferredCount = 0

        if (origList.isNotEmpty()) {
            val prioritized = origList.sortedBy {
                when (PlanPriority.fromString(it.priority)) {
                    PlanPriority.HIGH -> 0
                    PlanPriority.MEDIUM -> 1
                    PlanPriority.LOW -> 2
                }
            }
            for (task in prioritized) {
                if (!cursor.isBefore(cutoff.minusMinutes(25))) {
                    deferredCount++
                    continue
                }
                val availMin = ((cutoff.toSecondOfDay() - cursor.toSecondOfDay()) / 60).coerceAtLeast(25)
                val dur = task.durationMinutes.coerceIn(25, 90).coerceAtMost(availMin)
                val end = cursor.plusMinutes(dur.toLong())
                revised += task.copy(
                    startTime = "%02d:%02d".format(cursor.hour, cursor.minute),
                    endTime = "%02d:%02d".format(end.hour, end.minute),
                    durationMinutes = dur
                ).normalized()
                cursor = end.plusMinutes(15) // 15m recovery buffer
            }
        } else {
            // Sensible remaining-day blocks starting from `cursor`
            if (cursor.isBefore(cutoff.minusMinutes(45))) {
                val focusEnd = minOf(cursor.plusMinutes(60), cutoff.minusMinutes(30))
                revised += AiParsedTaskJson(
                    title = when (lang) {
                        AppLanguage.UZ -> "Asosiy fokus bloki"
                        AppLanguage.RU -> "Главный фокус-блок"
                        AppLanguage.EN -> "Priority Focus Block"
                    },
                    startTime = "%02d:%02d".format(cursor.hour, cursor.minute),
                    endTime = "%02d:%02d".format(focusEnd.hour, focusEnd.minute),
                    durationMinutes = ((focusEnd.toSecondOfDay() - cursor.toSecondOfDay()) / 60).coerceAtLeast(25),
                    priority = PlanPriority.HIGH.name,
                    category = ActivityCategories.STUDY
                ).normalized()
                cursor = focusEnd.plusMinutes(10)
            }
            if (cursor.isBefore(cutoff.minusMinutes(15))) {
                val walkEnd = minOf(cursor.plusMinutes(25), cutoff)
                revised += AiParsedTaskJson(
                    title = when (lang) {
                        AppLanguage.UZ -> "Kechki yurish va kun yakuni"
                        AppLanguage.RU -> "Вечерняя прогулка и итоги дня"
                        AppLanguage.EN -> "Evening Walk & Wind-Down"
                    },
                    startTime = "%02d:%02d".format(cursor.hour, cursor.minute),
                    endTime = "%02d:%02d".format(walkEnd.hour, walkEnd.minute),
                    durationMinutes = ((walkEnd.toSecondOfDay() - cursor.toSecondOfDay()) / 60).coerceAtLeast(15),
                    priority = PlanPriority.MEDIUM.name,
                    category = ActivityCategories.GYM
                ).normalized()
            }
        }

        val summary = when (lang) {
            AppLanguage.UZ -> "Soat ${"%02d:%02d".format(now.hour, now.minute)} dan ${"%02d:00".format(cutoff.hour)} gacha ${revised.size} ta vazifa 15 daqiqalik tanaffuslar bilan qayta joylashtirildi" +
                if (deferredCount > 0) " ($deferredCount ta vazifa uyquni himoya qilish uchun ertaga qoldirildi)." else "."
            AppLanguage.RU -> "С ${"%02d:%02d".format(now.hour, now.minute)} до ${"%02d:00".format(cutoff.hour)} перепланировано задач: ${revised.size} (с 15-мин буферами)" +
                if (deferredCount > 0) ", отложено на завтра ради сна: $deferredCount." else "."
            AppLanguage.EN -> "Re-scheduled ${revised.size} block(s) from ${"%02d:%02d".format(now.hour, now.minute)} until ${"%02d:00".format(cutoff.hour)} with 15m recovery buffers" +
                if (deferredCount > 0) " (deferred $deferredCount overflow task(s) to protect sleep)." else "."
        }

        return PlanCritiquePayload(
            targetDate = date.toString(),
            isPlanRealistic = deferredCount == 0,
            critiqueSummary = summary,
            flags = PlanCritiqueFlags(
                overbookedWarning = if (deferredCount > 0) "$deferredCount overflow task(s) deferred to tomorrow to protect ${"%02d:00".format(cutoff.hour)} sleep cutoff." else null
            ),
            parsedOriginalPlan = origList.ifEmpty { revised },
            suggestedRevisedPlan = revised
        ).validated()
    }

    suspend fun chatWithCoach(
        userMessage: String,
        date: LocalDate = LocalDate.now(),
        channel: String = "FREE_CHAT"
    ): String {
        val settings = settingsRepository.current()
        val lang = settings.language
        val summary = db.dailySummaryDao().getByDate(date.toString())
        val isPrivate = summary?.isPrivateDay == true

        if (isPrivate) {
            return when (lang) {
                AppLanguage.UZ -> "Maxfiy kun (Private Day) yoqilgan: xom yozuvlar bulutli AI'ga yuborilmaydi. Reja tuzish yoki maxfiy kun rejimini o'chirish orqali to'liq AI maslahat olishingiz mumkin."
                AppLanguage.RU -> "Включен Приватный день: сырые логи не отправляются в облачный ИИ. Отключите приватный режим для полного анализа или используйте локальное планирование."
                AppLanguage.EN -> "Private Day is enabled for $date: raw logs are not sent to cloud AI. Disable Private Day on the Today tab if you want cloud coaching on today's logs."
            }
        }

        val recentMessages = db.chatMessageDao().getRecentByChannel(channel, 6).reversed()
            .joinToString("\n") { "${it.role}: ${it.content.take(240)}" }

        val contextBlock = if (summary != null) {
            "Today ($date) score=${summary.totalScore}/100, plan=${summary.completedPlanCount}/${summary.totalPlanCount}, productive=${summary.productiveLogMinutes}m, screen=${summary.totalScreenTimeMs / 60_000L}m (distracting=${summary.distractingScreenMs / 60_000L}m), steps=${summary.steps}, sleep=${summary.sleepMinutes}m."
        } else "Date: $date"

        val systemPrompt = """
            You are DayLens AI Coach — a concise, insightful personal productivity, digital discipline, and health coach.
            ${languageInstruction(lang)}
            Be specific, practical, and honest. Keep responses under 180 words unless asked for detail.
        """.trimIndent()

        val fullPrompt = "Context: $contextBlock\nRecent conversation:\n$recentMessages\nUser: $userMessage"

        return router.activeProvider().complete(systemPrompt, fullPrompt, expectJson = false)
            .getOrElse { err ->
                offlineCoachReply(lang, summary?.totalScore ?: 0, err.message.orEmpty())
            }
    }

    /**
     * Evening AI check-in: the user texts how they spent the day and how they exercised.
     * AI returns 0..100 Productivity and Health judgments (Health covers walking, exercise,
     * sleep, and screen time; Productivity covers how the day was spent).
     */
    suspend fun evaluateEveningCheckIn(
        userText: String,
        date: LocalDate = LocalDate.now()
    ): EveningCheckInResult {
        val settings = settingsRepository.current()
        val lang = settings.language
        val summary = db.dailySummaryDao().getByDate(date.toString())

        val offlineFallback = {
            val prod: Int = if (summary != null) {
                val planRatio = if (summary.totalPlanCount > 0) {
                    summary.completedPlanCount.toFloat() / summary.totalPlanCount
                } else 0.35f
                val productiveRatio = (maxOf(summary.productiveLogMinutes, (summary.productiveScreenMs / 60_000L).toInt())
                    .toFloat() / settings.dailyDeepWorkGoalMinutes.coerceAtLeast(30)).coerceIn(0f, 1f)
                ((planRatio * 0.4f + productiveRatio * 0.6f) * 100f).toInt()
            } else 0
            val steps = summary?.steps ?: 0
            val sleep = summary?.sleepMinutes ?: 0
            val screenMin = ((summary?.totalScreenTimeMs ?: 0L) / 60_000L).toInt()
            val health = if (summary != null) {
                val stepsR = (steps.toFloat() / settings.dailyStepGoal.coerceAtLeast(1000)).coerceIn(0f, 1f)
                val sleepR = (sleep.toFloat() / settings.dailySleepGoalMinutes.coerceAtLeast(240)).coerceIn(0f, 1f)
                val screenR = if (screenMin <= settings.totalScreenLimitMinutes) 1f else 0.5f
                ((stepsR * 0.4f + sleepR * 0.3f + screenR * 0.3f) * 100f).toInt()
            } else 0
            val exerciseMin = extractExerciseMinutes(userText)
            val reply = when (lang) {
                AppLanguage.UZ -> EveningCheckInResult(
                    productivityScore = prod,
                    healthScore = health,
                    exerciseMinutes = exerciseMin,
                    productivityFeedback = "AI oflayn rejimda: kun reja va faol daqiqalar asosida baholandi.",
                    healthFeedback = "Qadamlar ($steps), uyqu (${sleep}m) va ekran vaqti (${screenMin}m) asosida baholandi.",
                    advice = "Ertaga harakat va fokus bloklarini rejalashtiring.",
                    usedCloudAi = false
                )
                AppLanguage.RU -> EveningCheckInResult(
                    productivityScore = prod,
                    healthScore = health,
                    exerciseMinutes = exerciseMin,
                    productivityFeedback = "Офлайн-оценка по выполнению плана и продуктивным минутам.",
                    healthFeedback = "Оценка по шагам ($steps), сну (${sleep}м) и экранному времени (${screenMin}м).",
                    advice = "Запланируйте движение и блоки фокуса на завтра.",
                    usedCloudAi = false
                )
                AppLanguage.EN -> EveningCheckInResult(
                    productivityScore = prod,
                    healthScore = health,
                    exerciseMinutes = exerciseMin,
                    productivityFeedback = "Offline estimate based on plan completion and productive minutes.",
                    healthFeedback = "Estimated from steps ($steps), sleep (${sleep}m), and screen time (${screenMin}m).",
                    advice = "Plan movement and focus blocks for tomorrow.",
                    usedCloudAi = false
                )
            }
            reply
        }

        if (summary?.isPrivateDay == true) return offlineFallback()

        val statsBlock = buildString {
            appendLine("Date: $date")
            appendLine("Tracked data: steps=${summary?.steps ?: 0}/${settings.dailyStepGoal}, sleep=${summary?.sleepMinutes ?: 0}m/${settings.dailySleepGoalMinutes}m, workout=${summary?.workoutMinutes ?: 0}m, total screen=${(summary?.totalScreenTimeMs ?: 0L) / 60_000L}m (limit ${settings.totalScreenLimitMinutes}m), distracting screen=${(summary?.distractingScreenMs ?: 0L) / 60_000L}m (limit ${settings.distractingLimitMinutes}m), late-night screen=${(summary?.lateNightScreenMs ?: 0L) / 60_000L}m, plan completed=${summary?.completedPlanCount ?: 0}/${summary?.totalPlanCount ?: 0}, productive minutes=${maxOf(summary?.productiveLogMinutes ?: 0, ((summary?.productiveScreenMs ?: 0L) / 60_000L).toInt())}.")
        }

        val systemPrompt = """
            You are DayLens AI's evening judge. The user is texting at the end of the day describing how they spent the day and how they exercised.
            ${languageInstruction(lang)}
            Judge TWO pillars, each 0-100 (be honest, specific, and fair; use both the user's text and the tracked data):
            1. productivityScore — how well the day was spent (focus, tasks done, time management, distractions).
            2. healthScore — covering walking, exercise/workout, sleep, and screen time.
            Also extract exerciseMinutes (total minutes of walking/exercise/workout mentioned by the user; 0 if none).
            Write productivityFeedback, healthFeedback and advice in the requested language, concise (1-2 sentences each).
            Return ONLY valid JSON:
            {"productivityScore": 0, "healthScore": 0, "exerciseMinutes": 0, "productivityFeedback": "...", "healthFeedback": "...", "advice": "..."}
        """.trimIndent()

        val userPrompt = "$statsBlock\nUser's evening check-in:\n$userText"

        return router.completeValidatedJson(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            serializer = EveningCheckInResult.serializer(),
            validator = { payload ->
                require(payload.productivityScore in 0..100 && payload.healthScore in 0..100) {
                    "Scores must be between 0 and 100"
                }
            }
        ).map { it.copy(usedCloudAi = true).clamped() }
            .getOrElse { offlineFallback() }
    }

    private fun extractExerciseMinutes(text: String): Int {
        val regex = Regex("""(\d{1,3})\s*(min|minute|minutes|m\b|daqiqa|daq|мин)""", RegexOption.IGNORE_CASE)
        val matches = regex.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        return matches.maxOrNull()?.coerceIn(0, 600) ?: 0
    }

    suspend fun evaluateSundayReflection(
        biggestWin: String,
        biggestTimeLeak: String,
        habitStatus: String,
        energyPattern: String,
        top3NextWeekGoals: String
    ): String {
        val lang = settingsRepository.current().language
        val prompt = """
            Weekly Sunday 5-Question Reflection:
            1. Biggest win: $biggestWin
            2. Biggest time leak: $biggestTimeLeak
            3. Habit consistency status: $habitStatus
            4. Energy pattern observed: $energyPattern
            5. Top 3 goals for next week: $top3NextWeekGoals
            Provide a sharp weekly coaching synthesis: celebrate the win, diagnose the root cause of the time leak, align tasks with the energy pattern, and sharpen the 3 goals into concrete daily rules.
        """.trimIndent()

        return chatWithCoach(prompt, channel = "SUNDAY_REFLECTION")
    }

    fun buildDeterministicCritiqueFallback(
        targetDate: LocalDate,
        rawText: String,
        lang: AppLanguage,
        lateStartHour: Int = 23,
        recentDistractingMinutes: Int = 0
    ): PlanCritiquePayload {
        val drafts = NaturalLanguageActivityParser.parseOffline(rawText, defaultNow = LocalTime.of(9, 0))
        val origTasks = if (drafts.isNotEmpty()) {
            drafts.mapIndexed { index, d ->
                val start = ParsedActivityDraft.parseHHmm(d.startTime) ?: LocalTime.of((9 + index * 2).coerceAtMost(21), 0)
                val end = ParsedActivityDraft.parseHHmm(d.endTime) ?: start.plusMinutes(90)
                val dur = ((end.toSecondOfDay() - start.toSecondOfDay()) / 60).let { if (it > 0) it else 60 }
                AiParsedTaskJson(
                    title = d.title,
                    startTime = d.startTime,
                    endTime = d.endTime,
                    durationMinutes = dur,
                    priority = if (ActivityCategories.isProductiveDeepWork(d.category)) PlanPriority.HIGH.name else PlanPriority.MEDIUM.name,
                    category = d.category
                ).normalized()
            }
        } else {
            listOf(
                AiParsedTaskJson("Deep Focus Block 1", "09:00", "11:00", 120, "HIGH", ActivityCategories.STUDY),
                AiParsedTaskJson("Walk & Recovery Buffer", "11:00", "11:30", 30, "MEDIUM", ActivityCategories.GYM),
                AiParsedTaskJson("Project / Coding Block", "14:00", "16:00", 120, "HIGH", ActivityCategories.CODING)
            )
        }

        val totalMinutes = origTasks.sumOf { it.durationMinutes }
        val overbooked = totalMinutes > 540 // > 9 hours
        val hasLateNight = origTasks.any {
            val end = ParsedActivityDraft.parseHHmm(it.endTime)
            val start = ParsedActivityDraft.parseHHmm(it.startTime)
            (end != null && (end.hour >= lateStartHour || end.hour in 0..5) && end != LocalTime.MIDNIGHT) ||
                (start != null && (start.hour >= lateStartHour || start.hour in 0..5))
        }
        val hasHealth = origTasks.any {
            it.category.equals(ActivityCategories.GYM, ignoreCase = true) ||
                it.title.lowercase().let { t -> t.contains("gym") || t.contains("walk") || t.contains("zal") || t.contains("sport") }
        }
        val hasLongNoBreak = origTasks.any { it.durationMinutes >= 150 } ||
            origTasks.zipWithNext().any { (a, b) -> a.endTime == b.startTime && (a.durationMinutes + b.durationMinutes) >= 180 }
        val distractionRisk = recentDistractingMinutes > 60

        val flags = when (lang) {
            AppLanguage.UZ -> PlanCritiqueFlags(
                overbookedWarning = if (overbooked) "Reja haddan tashqari zich (${totalMinutes / 60}s ${totalMinutes % 60}d). Real bajarish uchun zaxira vaqt yetishmaydi." else null,
                missingBreaksWarning = if (hasLongNoBreak) "Uzluksiz og'ir bloklar orasida 15–20 daqiqalik tanaffus/bufer yo'q." else null,
                sleepProtectionWarning = if (hasLateNight) "Kechki soat ${"%02d:00".format(lateStartHour)} dan keyingi yuklama uyqu sifatiga zarar yetkazadi." else null,
                lowHealthWarning = if (!hasHealth) "Rejada jismoniy harakat, yurish yoki sport bloki ko'rinmayapti." else null,
                distractionRiskWarning = if (distractionRisk) "Bugungi chalg'ituvchi ekran vaqti (${recentDistractingMinutes} daq) yuqori — o'qishdan keyin telefon tuzog'idan ehtiyot bo'ling." else null
            )
            AppLanguage.RU -> PlanCritiqueFlags(
                overbookedWarning = if (overbooked) "План перегружен (${totalMinutes / 60}ч ${totalMinutes % 60}м) без резерва на непредвиденные дела." else null,
                missingBreaksWarning = if (hasLongNoBreak) "Нет 15–20 минутных перерывов между длинными рабочими блоками." else null,
                sleepProtectionWarning = if (hasLateNight) "Нагрузка после ${"%02d:00".format(lateStartHour)} нарушает защиту сна." else null,
                lowHealthWarning = if (!hasHealth) "В плане отсутствует прогулка или тренировка." else null,
                distractionRiskWarning = if (distractionRisk) "Высокое отвлекающее экранное время (${recentDistractingMinutes} мин) — риск срыва вечером." else null
            )
            AppLanguage.EN -> PlanCritiqueFlags(
                overbookedWarning = if (overbooked) "Schedule is overbooked (${totalMinutes / 60}h ${totalMinutes % 60}m planned) with zero slip buffer." else null,
                missingBreaksWarning = if (hasLongNoBreak) "Long back-to-back blocks (>2.5h) lack 15–20m recovery buffers." else null,
                sleepProtectionWarning = if (hasLateNight) "Tasks past ${"%02d:00".format(lateStartHour)} threaten sleep recovery." else null,
                lowHealthWarning = if (!hasHealth) "No movement, walk, or workout block is scheduled." else null,
                distractionRiskWarning = if (distractionRisk) "Recent distracting screen time (${recentDistractingMinutes}m) increases fatigue-scrolling risk." else null
            )
        }

        // Build concrete revised plan addressing detected weaknesses
        val revised = mutableListOf<AiParsedTaskJson>()
        for (task in origTasks) {
            val s = ParsedActivityDraft.parseHHmm(task.startTime) ?: LocalTime.of(9, 0)
            val clampedStart = if (s.hour >= lateStartHour) LocalTime.of((lateStartHour - 2).coerceAtLeast(18), 0) else s
            val trimmedDur = if (task.durationMinutes >= 150) task.durationMinutes - 15 else task.durationMinutes
            val rawEnd = clampedStart.plusMinutes(trimmedDur.toLong())
            val safeEnd = if (rawEnd.hour >= lateStartHour && clampedStart.hour < lateStartHour) {
                LocalTime.of(lateStartHour, 0).minusMinutes(15)
            } else rawEnd

            revised += task.copy(
                startTime = "%02d:%02d".format(clampedStart.hour, clampedStart.minute),
                endTime = "%02d:%02d".format(safeEnd.hour, safeEnd.minute)
            ).normalized()
        }

        if (!hasHealth) {
            val walkTitle = when (lang) {
                AppLanguage.UZ -> "Faol yurish / jismoniy mashq (30 daq)"
                AppLanguage.RU -> "Активная прогулка / разминка (30 мин)"
                AppLanguage.EN -> "Active Walk & Movement Reset (30m)"
            }
            revised += AiParsedTaskJson(
                title = walkTitle,
                startTime = "17:30",
                endTime = "18:00",
                durationMinutes = 30,
                priority = PlanPriority.MEDIUM.name,
                category = ActivityCategories.GYM
            )
        }

        val sortedRevised = revised.sortedBy { it.startTime }
        val realistic = flags.allWarnings().isEmpty()

        val summaryText = when (lang) {
            AppLanguage.UZ -> if (realistic) {
                "Rejangiz muvozanatli ko'rinadi (${origTasks.size} ta vazifa). Eslatmalarni yoqish uchun tasdiqlang."
            } else {
                "Rejangizda ${flags.allWarnings().size} ta zaif nuqta aniqlandi. Quyidagi taklif etilgan rejada tanaffuslar, uyqu himoyasi va harakat bloki muvozanatlashtirildi (Oflayn/Mahalliy tahlil yoki AI zaxirasi)."
            }
            AppLanguage.RU -> if (realistic) {
                "План сбалансирован (${origTasks.size} задач). Примените его для включения напоминаний."
            } else {
                "Обнаружено ${flags.allWarnings().size} рисков в расписании. Предложенный вариант добавляет буферы отдыха, движение и защиту сна."
            }
            AppLanguage.EN -> if (realistic) {
                "Your plan looks balanced (${origTasks.size} tasks). Apply it to schedule timed reminders."
            } else {
                "Found ${flags.allWarnings().size} schedule risk(s). The suggested revision adds recovery buffers, protects your sleep cutoff, and includes movement."
            }
        }

        return PlanCritiquePayload(
            targetDate = targetDate.toString(),
            isPlanRealistic = realistic,
            critiqueSummary = summaryText,
            flags = flags,
            parsedOriginalPlan = origTasks,
            suggestedRevisedPlan = sortedRevised
        ).validated()
    }

    private fun offlineCoachReply(lang: AppLanguage, score: Int, err: String): String {
        val hint = if (err.contains("not configured", ignoreCase = true)) {
            when (lang) {
                AppLanguage.UZ -> "Settings bo'limida Gemini yoki OpenAI API kalitini kiriting."
                AppLanguage.RU -> "Введите API-ключ Gemini или OpenAI в разделе Settings."
                AppLanguage.EN -> "Enter your Gemini or OpenAI API key in Settings to enable live cloud AI chat."
            }
        } else {
            when (lang) {
                AppLanguage.UZ -> "Internet yoki AI ulanish xatosi ($err)."
                AppLanguage.RU -> "Ошибка сети или ИИ ($err)."
                AppLanguage.EN -> "Offline / AI connection error ($err)."
            }
        }
        return when (lang) {
            AppLanguage.UZ -> "$hint Hozirgi mahalliy ballingiz: $score/100. 'Plan Critique' rejimida oflayn tahlildan ham foydalanishingiz mumkin!"
            AppLanguage.RU -> "$hint Ваш текущий локальный балл: $score/100. Вы также можете строить план в режиме проверки расписания!"
            AppLanguage.EN -> "$hint Your current deterministic score is $score/100. You can still parse and critique plans locally!"
        }
    }
}
