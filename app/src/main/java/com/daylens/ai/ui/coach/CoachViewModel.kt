package com.daylens.ai.ui.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.daylens.ai.AppContainer
import com.daylens.ai.data.ai.AiJsonParser
import com.daylens.ai.data.ai.AiParsedTaskJson
import com.daylens.ai.data.ai.PlanCritiquePayload
import com.daylens.ai.data.local.ChatMessageEntity
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.time.LocalDate

enum class CoachTargetDay {
    TOMORROW,
    TODAY
}

data class CoachUiState(
    val messages: List<ChatMessageEntity> = emptyList(),
    val targetDay: CoachTargetDay = CoachTargetDay.TOMORROW,
    val planCritiqueMode: Boolean = true,
    val isLoading: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val statusNote: String? = null
)

class CoachViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val targetDayFlow = MutableStateFlow(CoachTargetDay.TOMORROW)
    private val planModeFlow = MutableStateFlow(true)
    private val isLoadingFlow = MutableStateFlow(false)
    private val statusNoteFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<CoachUiState> = combine(
        container.database.chatMessageDao().observeAll(),
        targetDayFlow,
        planModeFlow,
        isLoadingFlow,
        combine(container.settingsRepository.settingsFlow, statusNoteFlow) { s, n -> s to n }
    ) { messages, target, planMode, loading, (settings, note) ->
        CoachUiState(
            messages = messages,
            targetDay = target,
            planCritiqueMode = planMode,
            isLoading = loading,
            settings = settings,
            statusNote = note
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CoachUiState()
    )

    fun setTargetDay(target: CoachTargetDay) {
        targetDayFlow.value = target
    }

    fun setPlanCritiqueMode(enabled: Boolean) {
        planModeFlow.value = enabled
    }

    fun clearStatusNote() {
        statusNoteFlow.value = null
    }

    fun sendUserPrompt(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || isLoadingFlow.value) return

        val today = LocalDate.now()
        val targetDate = when (targetDayFlow.value) {
            CoachTargetDay.TOMORROW -> today.plusDays(1)
            CoachTargetDay.TODAY -> today
        }
        val isPlanMode = planModeFlow.value

        viewModelScope.launch {
            isLoadingFlow.value = true
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
                    targetPlanDate = targetDate.toString(),
                    role = "USER",
                    content = text
                )
            )

            if (isPlanMode) {
                val critique = container.aiCoachService.critiqueAndBuildPlan(
                    targetDate = targetDate,
                    userPlanText = text
                )
                val critiqueJson = AiJsonParser.lenientJson.encodeToString(critique)
                container.database.chatMessageDao().insert(
                    ChatMessageEntity(
                        date = today.toString(),
                        targetPlanDate = targetDate.toString(),
                        role = "ASSISTANT",
                        content = critique.critiqueSummary,
                        critiqueCardJson = critiqueJson,
                        planApplied = false
                    )
                )
            } else {
                val reply = container.aiCoachService.chatWithCoach(text, today)
                container.database.chatMessageDao().insert(
                    ChatMessageEntity(
                        date = today.toString(),
                        targetPlanDate = "",
                        role = "ASSISTANT",
                        content = reply
                    )
                )
            }
            isLoadingFlow.value = false
        }
    }

    fun triggerReplanRestOfDay() {
        if (isLoadingFlow.value) return
        val today = LocalDate.now()
        viewModelScope.launch {
            isLoadingFlow.value = true
            val lang = container.settingsRepository.current().language
            val reqLabel = when (lang) {
                AppLanguage.UZ -> "Kun qolgan qismini qayta rejalashtirish (Re-plan Rest of Day)"
                AppLanguage.RU -> "Перепланировать остаток дня"
                AppLanguage.EN -> "Re-plan rest of today realistically"
            }
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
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
        replacePendingOnly: Boolean = true
    ) {
        viewModelScope.launch {
            val targetDate = runCatching {
                LocalDate.parse(message.targetPlanDate.ifBlank { LocalDate.now().plusDays(1).toString() })
            }.getOrDefault(LocalDate.now().plusDays(1))

            if (replacePendingOnly) {
                // Cancel existing pending reminders and replace pending tasks for that date
                val existing = container.database.planItemDao().getByDate(targetDate.toString())
                existing.forEach { container.reminderScheduler.cancelForPlanItem(it.id) }
                container.database.planItemDao().deletePendingForDate(targetDate.toString())
            } else {
                container.database.planItemDao().deleteAllForDate(targetDate.toString())
            }

            val entities = tasksToApply.map { it.toPlanEntity(targetDate) }
            val insertedIds = container.database.planItemDao().insertAll(entities)
            insertedIds.forEach { id ->
                container.database.planItemDao().getById(id)?.let {
                    container.reminderScheduler.scheduleForPlanItem(it)
                }
            }

            container.database.chatMessageDao().update(message.copy(planApplied = true))
            container.dayTrackingRepository.syncAndRecomputeDay(targetDate, refreshCollectors = false)
            statusNoteFlow.value = "Applied ${entities.size} tasks for $targetDate & scheduled reminders!"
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
        val today = LocalDate.now()
        viewModelScope.launch {
            isLoadingFlow.value = true
            val summaryMsg = "Sunday Reflection:\n• Win: $win\n• Time leak: $leak\n• Habits: $habits\n• Energy: $energy\n• Next week top 3: $nextGoals"
            container.database.chatMessageDao().insert(
                ChatMessageEntity(
                    date = today.toString(),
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
