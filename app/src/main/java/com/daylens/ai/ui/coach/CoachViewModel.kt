package com.daylens.ai.ui.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.daylens.ai.AppContainer
import com.daylens.ai.data.ai.AiJsonParser
import com.daylens.ai.data.ai.AiParsedTaskJson
import com.daylens.ai.data.local.ChatMessageEntity
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.AppSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.time.LocalDate

enum class CoachChannel(val id: String, val tabLabel: String) {
    PLAN_TOMORROW("PLAN_TOMORROW", "Plan Tomorrow"),
    PLAN_TODAY("PLAN_TODAY", "Plan Today"),
    EVENING_CHECKIN("EVENING_CHECKIN", "Evening Check-in"),
    FREE_CHAT("FREE_CHAT", "Free Coach Chat"),
    REPLAN_TODAY("REPLAN_TODAY", "Re-plan Rest of Day"),
    SUNDAY_REFLECTION("SUNDAY_REFLECTION", "Sunday 5-Q Reflection")
}

data class CoachUiState(
    val activeChannel: CoachChannel = CoachChannel.PLAN_TOMORROW,
    val messages: List<ChatMessageEntity> = emptyList(),
    val isLoading: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val statusNote: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class CoachViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val activeChannelFlow = MutableStateFlow(CoachChannel.PLAN_TOMORROW)
    private val isLoadingFlow = MutableStateFlow(false)
    private val statusNoteFlow = MutableStateFlow<String?>(null)

    private val channelMessagesFlow = activeChannelFlow.flatMapLatest { ch ->
        container.database.chatMessageDao().observeByChannel(ch.id)
    }

    val uiState: StateFlow<CoachUiState> = combine(
        activeChannelFlow,
        channelMessagesFlow,
        isLoadingFlow,
        container.settingsRepository.settingsFlow,
        statusNoteFlow
    ) { channel, messages, loading, settings, note ->
        CoachUiState(
            activeChannel = channel,
            messages = messages,
            isLoading = loading,
            settings = settings,
            statusNote = note
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CoachUiState()
    )

    fun selectChannel(channel: CoachChannel) {
        activeChannelFlow.value = channel
    }

    fun clearCurrentChannel() {
        val ch = activeChannelFlow.value
        viewModelScope.launch {
            container.database.chatMessageDao().clearChannel(ch.id)
            statusNoteFlow.value = "Cleared '${ch.tabLabel}' chat."
        }
    }

    fun clearStatusNote() {
        statusNoteFlow.value = null
    }

    fun sendUserPrompt(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || isLoadingFlow.value) return

        val channel = activeChannelFlow.value
        val today = LocalDate.now()
        val targetDate = when (channel) {
            CoachChannel.PLAN_TOMORROW -> today.plusDays(1)
            CoachChannel.PLAN_TODAY, CoachChannel.REPLAN_TODAY, CoachChannel.EVENING_CHECKIN -> today
            CoachChannel.FREE_CHAT, CoachChannel.SUNDAY_REFLECTION -> null
        }

        viewModelScope.launch {
            isLoadingFlow.value = true
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
                    channel = channel.id,
                    targetPlanDate = targetDate?.toString().orEmpty(),
                    role = "USER",
                    content = text
                )
            )

            when (channel) {
                CoachChannel.PLAN_TOMORROW, CoachChannel.PLAN_TODAY -> {
                    val dateForPlan = targetDate ?: today.plusDays(1)
                    val critique = container.aiCoachService.critiqueAndBuildPlan(
                        targetDate = dateForPlan,
                        userPlanText = text
                    )
                    val critiqueJson = AiJsonParser.lenientJson.encodeToString(critique)
                    container.database.chatMessageDao().insert(
                        ChatMessageEntity(
                            date = today.toString(),
                            channel = channel.id,
                            targetPlanDate = dateForPlan.toString(),
                            role = "ASSISTANT",
                            content = critique.critiqueSummary,
                            critiqueCardJson = critiqueJson,
                            planApplied = false
                        )
                    )
                }
                CoachChannel.REPLAN_TODAY -> {
                    val critique = container.aiCoachService.replanRestOfDay(
                        date = today,
                        extraUserConstraint = text
                    )
                    val critiqueJson = AiJsonParser.lenientJson.encodeToString(critique)
                    container.database.chatMessageDao().insert(
                        ChatMessageEntity(
                            date = today.toString(),
                            channel = channel.id,
                            targetPlanDate = today.toString(),
                            role = "ASSISTANT",
                            content = critique.critiqueSummary,
                            critiqueCardJson = critiqueJson,
                            planApplied = false
                        )
                    )
                }
                CoachChannel.EVENING_CHECKIN -> {
                    val result = container.aiCoachService.evaluateEveningCheckIn(
                        userText = text,
                        date = today
                    )
                    // Save AI judgment into today's summary & recompute Health/Productivity score
                    runCatching {
                        container.dayTrackingRepository.saveAiEveningJudgment(
                            date = today,
                            productivityScore = result.productivityScore.toFloat(),
                            healthScore = result.healthScore.toFloat(),
                            exerciseMinutes = result.exerciseMinutes
                        )
                    }
                    container.database.chatMessageDao().insert(
                        ChatMessageEntity(
                            date = today.toString(),
                            channel = channel.id,
                            targetPlanDate = today.toString(),
                            role = "ASSISTANT",
                            content = result.toChatReply()
                        )
                    )
                    // Refresh today's report so the AI judgment is reflected immediately
                    runCatching { container.reportEngine.generateDailyReport(today) }
                    statusNoteFlow.value = "Evening check-in saved: Productivity ${result.productivityScore}/100 · Health ${result.healthScore}/100"
                }
                CoachChannel.FREE_CHAT, CoachChannel.SUNDAY_REFLECTION -> {
                    val reply = container.aiCoachService.chatWithCoach(
                        userMessage = text,
                        date = today,
                        channel = channel.id
                    )
                    container.database.chatMessageDao().insert(
                        ChatMessageEntity(
                            date = today.toString(),
                            channel = channel.id,
                            targetPlanDate = "",
                            role = "ASSISTANT",
                            content = reply
                        )
                    )
                }
            }
            isLoadingFlow.value = false
        }
    }

    fun triggerReplanRestOfDay() {
        if (isLoadingFlow.value) return
        activeChannelFlow.value = CoachChannel.REPLAN_TODAY
        val today = LocalDate.now()
        viewModelScope.launch {
            isLoadingFlow.value = true
            val lang = container.settingsRepository.current().language
            val reqLabel = when (lang) {
                AppLanguage.UZ -> "Kun qolgan qismini hozirgi vaqtdan qayta rejalashtir"
                AppLanguage.RU -> "Перепланируй остаток сегодняшнего дня с текущего момента"
                AppLanguage.EN -> "Re-plan remaining tasks from right now until bedtime"
            }
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
                    channel = CoachChannel.REPLAN_TODAY.id,
                    targetPlanDate = today.toString(),
                    role = "USER",
                    content = reqLabel
                )
            )
            val critique = container.aiCoachService.replanRestOfDay(today)
            val critiqueJson = AiJsonParser.lenientJson.encodeToString(critique)
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
                    channel = CoachChannel.REPLAN_TODAY.id,
                    targetPlanDate = today.toString(),
                    role = "ASSISTANT",
                    content = critique.critiqueSummary,
                    critiqueCardJson = critiqueJson,
                    planApplied = false
                )
            )
            isLoadingFlow.value = false
        }
    }

    fun applyPlanFromCard(
        message: ChatMessageEntity,
        tasksToApply: List<AiParsedTaskJson>,
        appliedVariant: String = "SUGGESTED",
        replacePendingOnly: Boolean = true
    ) {
        if (tasksToApply.isEmpty()) {
            statusNoteFlow.value = "Cannot apply an empty plan."
            return
        }
        viewModelScope.launch {
            val cleanedTasks = tasksToApply.map { it.normalized() }
            val targetDate = runCatching {
                LocalDate.parse(message.targetPlanDate.ifBlank { LocalDate.now().plusDays(1).toString() })
            }.getOrDefault(LocalDate.now().plusDays(1))

            if (replacePendingOnly) {
                val existing = container.database.planItemDao().getByDate(targetDate.toString())
                existing.forEach { container.reminderScheduler.cancelForPlanItem(it.id) }
                container.database.planItemDao().deletePendingForDate(targetDate.toString())
            } else {
                container.database.planItemDao().deleteAllForDate(targetDate.toString())
            }

            val entities = cleanedTasks.map { it.toPlanEntity(targetDate) }
            val insertedIds = container.database.planItemDao().insertAll(entities)
            insertedIds.forEach { id ->
                container.database.planItemDao().getById(id)?.let {
                    container.reminderScheduler.scheduleForPlanItem(it)
                }
            }

            // Persist updated tasks & appliedVariant back into critiqueCardJson so the UI card updates immediately!
            val existingCritique = message.critiqueCardJson?.let { raw ->
                AiJsonParser.decodeStrictOrError(raw, com.daylens.ai.data.ai.PlanCritiquePayload.serializer()).getOrNull()
            }
            val updatedCritiqueJson = existingCritique?.let { crit ->
                val updatedPayload = if (appliedVariant == "EDITED") {
                    crit.copy(
                        suggestedRevisedPlan = cleanedTasks,
                        appliedVariant = "EDITED"
                    )
                } else {
                    crit.copy(appliedVariant = appliedVariant)
                }
                AiJsonParser.lenientJson.encodeToString(updatedPayload)
            } ?: message.critiqueCardJson

            container.database.chatMessageDao().update(
                message.copy(
                    critiqueCardJson = updatedCritiqueJson,
                    planApplied = true
                )
            )
            container.dayTrackingRepository.syncAndRecomputeDay(targetDate, refreshCollectors = false)
            val label = when (appliedVariant) {
                "EDITED" -> "Saved & scheduled ${entities.size} edited task(s) for $targetDate!"
                "ORIGINAL" -> "Scheduled ${entities.size} original task(s) for $targetDate!"
                else -> "Scheduled ${entities.size} suggested task(s) for $targetDate!"
            }
            statusNoteFlow.value = label
        }
    }

    fun submitSundayReflection(
        win: String,
        leak: String,
        habits: String,
        energy: String,
        nextGoals: String
    ) {
        if (isLoadingFlow.value) return
        activeChannelFlow.value = CoachChannel.SUNDAY_REFLECTION
        val today = LocalDate.now()
        viewModelScope.launch {
            isLoadingFlow.value = true
            val summaryMsg = "Sunday Reflection:\n• Win: $win\n• Time leak: $leak\n• Habits: $habits\n• Energy: $energy\n• Next week top 3: $nextGoals"
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
                    channel = CoachChannel.SUNDAY_REFLECTION.id,
                    role = "USER",
                    content = summaryMsg
                )
            )
            val reply = container.aiCoachService.evaluateSundayReflection(
                biggestWin = win,
                biggestTimeLeak = leak,
                habitStatus = habits,
                energyPattern = energy,
                top3NextWeekGoals = nextGoals
            )
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
                    channel = CoachChannel.SUNDAY_REFLECTION.id,
                    role = "ASSISTANT",
                    content = reply
                )
            )
            isLoadingFlow.value = false
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return CoachViewModel(container) as T
                }
            }
    }
}
