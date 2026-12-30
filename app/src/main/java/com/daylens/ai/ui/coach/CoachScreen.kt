package com.daylens.ai.ui.coach

import android.Manifest
import android.app.Activity
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylens.ai.data.ai.AiJsonParser
import com.daylens.ai.data.ai.AiParsedTaskJson
import com.daylens.ai.data.ai.PlanCritiquePayload
import com.daylens.ai.data.collector.PermissionsHelper
import com.daylens.ai.data.collector.VoiceRecognitionHelper
import com.daylens.ai.data.local.ChatMessageEntity
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.PlanPriority
import com.daylens.ai.ui.theme.AmberWarn
import com.daylens.ai.ui.theme.EmeraldPrimary
import com.daylens.ai.ui.theme.RoseDanger
import com.daylens.ai.ui.theme.SkyInfo
import java.time.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoachScreen(
    viewModel: CoachViewModel,
    onOpenScheduleOnTodayTab: (LocalDate) -> Unit = {},
    onOpenAiSettings: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val voiceHelper = remember { VoiceRecognitionHelper(context) }
    val isImeVisible = WindowInsets.isImeVisible

    DisposableEffect(Unit) {
        onDispose { voiceHelper.stopListening() }
    }

    val draftByChannel = remember { mutableStateMapOf<CoachChannel, String>() }
    val activeChannel = state.activeChannel
    val inputText = draftByChannel[activeChannel].orEmpty()

    var isListening by remember { mutableStateOf(false) }
    var showSundayDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var editingPlanPair by remember { mutableStateOf<Pair<ChatMessageEntity, List<AiParsedTaskJson>>?>(null) }

    LaunchedEffect(activeChannel, state.messages.size, isImeVisible) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    val fallbackSpeechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        isListening = false
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            if (spoken.isNotBlank()) {
                val prev = draftByChannel[activeChannel].orEmpty()
                draftByChannel[activeChannel] = if (prev.isBlank()) spoken else "$prev $spoken"
            }
        }
    }

    fun startSpeechForCurrentChannel() {
        isListening = true
        val ok = voiceHelper.startListening(
            localeTag = state.settings.language.speechLocale,
            onPartial = {},
            onFinalResult = { text ->
                isListening = false
                val prev = draftByChannel[activeChannel].orEmpty()
                draftByChannel[activeChannel] = if (prev.isBlank()) text else "$prev $text"
            },
            onError = {
                isListening = false
                runCatching {
                    fallbackSpeechLauncher.launch(
                        voiceHelper.buildFallbackIntent(
                            state.settings.language.speechLocale,
                            "Speak your message"
                        )
                    )
                }
            }
        )
        if (!ok) {
            isListening = false
            runCatching {
                fallbackSpeechLauncher.launch(
                    voiceHelper.buildFallbackIntent(
                        state.settings.language.speechLocale,
                        "Speak your message"
                    )
                )
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startSpeechForCurrentChannel()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Header + 5 Independent Chat Channel Tabs
        Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeChannel.tabLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Separate chat · ${state.settings.language.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        if (state.messages.isNotEmpty()) {
                            IconButton(onClick = { showClearConfirm = true }) {
                                Icon(
                                    Icons.Default.DeleteSweep,
                                    contentDescription = "Clear this chat",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CoachChannel.entries.forEach { channel ->
                        FilterChip(
                            selected = activeChannel == channel,
                            onClick = { viewModel.selectChannel(channel) },
                            label = { Text(channel.tabLabel) }
                        )
                    }
                }
            }
        }

        state.statusNote?.let { note ->
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.clearStatusNote() }
            ) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        if (activeChannel == CoachChannel.REPLAN_TODAY) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Reschedule remaining tasks from current time",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { viewModel.triggerReplanRestOfDay() },
                        enabled = !state.isLoading
                    ) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Re-plan Now", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        } else if (activeChannel == CoachChannel.SUNDAY_REFLECTION) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Guided 5-question weekly review",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { showSundayDialog = true },
                        enabled = !state.isLoading
                    ) {
                        Text("Open 5-Q Form", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // Messages List for ONLY the selected channel
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.messages.isEmpty()) {
                item {
                    ChannelEmptyPromptCard(
                        channel = activeChannel,
                        lang = state.settings.language
                    )
                }
            }

            items(state.messages, key = { it.id }) { msg ->
                val isUser = msg.role == "USER"
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                ) {
                    Surface(
                        color = if (isUser) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(if (isUser) 0.85f else 0.96f)
                    ) {
                        Text(
                            text = msg.content,
                            color = if (isUser) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    val critique = remember(msg.critiqueCardJson) {
                        msg.critiqueCardJson?.let { raw ->
                            AiJsonParser.decodeStrictOrError(raw, PlanCritiquePayload.serializer()).getOrNull()
                        }
                    }

                    if (critique != null) {
                        Spacer(Modifier.height(8.dp))
                        PlanCritiqueCardWidget(
                            message = msg,
                            critique = critique,
                            onKeepOriginal = {
                                viewModel.applyPlanFromCard(
                                    message = msg,
                                    tasksToApply = critique.parsedOriginalPlan,
                                    appliedVariant = "ORIGINAL"
                                )
                            },
                            onApplySuggested = {
                                viewModel.applyPlanFromCard(
                                    message = msg,
                                    tasksToApply = critique.suggestedRevisedPlan,
                                    appliedVariant = "SUGGESTED"
                                )
                            },
                            onEditBeforeApply = {
                                val seed = critique.suggestedRevisedPlan.ifEmpty { critique.parsedOriginalPlan }
                                editingPlanPair = msg to seed
                            },
                            onViewInTodayTab = {
                                val target = runCatching { LocalDate.parse(critique.targetDate) }
                                    .getOrDefault(LocalDate.now())
                                onOpenScheduleOnTodayTab(target)
                            },
                            onOpenAiSettings = onOpenAiSettings
                        )
                    }
                }
            }
        }

        // Bottom Input Composer
        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        if (isListening) {
                            voiceHelper.stopListening()
                            isListening = false
                        } else if (PermissionsHelper.hasAudioPermission(context)) {
                            startSpeechForCurrentChannel()
                        } else {
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                ) {
                    Icon(
                        Icons.Default.Mic,
                        contentDescription = "Speak",
                        tint = if (isListening) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { draftByChannel[activeChannel] = it },
                    placeholder = {
                        Text(
                            when (activeChannel) {
                                CoachChannel.PLAN_TOMORROW -> "Speak/type tomorrow's plan (e.g. 09:00-11:30 Study OS...)"
                                CoachChannel.PLAN_TODAY -> "Speak/type today's plan (e.g. 14:00-16:00 Code, 17:30 Gym...)"
                                CoachChannel.REPLAN_TODAY -> "Describe remaining tasks or constraints for tonight..."
                                CoachChannel.EVENING_CHECKIN -> "Tell AI how you spent your day & how you exercised (e.g. walked 40 min, gym 30 min)..."
                                CoachChannel.FREE_CHAT -> "Ask your AI Coach anything..."
                                CoachChannel.SUNDAY_REFLECTION -> "Add weekly reflection notes or follow-up questions..."
                            }
                        )
                    },
                    maxLines = 4,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = {
                        val toSend = inputText
                        draftByChannel[activeChannel] = ""
                        viewModel.sendUserPrompt(toSend)
                    },
                    enabled = inputText.isNotBlank() && !state.isLoading
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear '${activeChannel.tabLabel}'?") },
            text = { Text("Only messages in this '${activeChannel.tabLabel}' tab will be deleted. Other Coach tabs remain untouched.") },
            confirmButton = {
                Button(onClick = {
                    viewModel.clearCurrentChannel()
                    showClearConfirm = false
                }) { Text("Clear Tab") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showSundayDialog) {
        SundayReflectionDialog(
            onSubmit = { w, l, h, e, g ->
                viewModel.submitSundayReflection(w, l, h, e, g)
                showSundayDialog = false
            },
            onDismiss = { showSundayDialog = false }
        )
    }

    editingPlanPair?.let { (message, initialTasks) ->
        VisualEditPlanDialog(
            targetDate = message.targetPlanDate.ifBlank { LocalDate.now().toString() },
            categories = state.settings.customCategories,
            initialTasks = initialTasks,
            onApplyEdited = { edited ->
                viewModel.applyPlanFromCard(
                    message = message,
                    tasksToApply = edited,
                    appliedVariant = "EDITED"
                )
                editingPlanPair = null
            },
            onDismiss = { editingPlanPair = null }
        )
    }
}

@Composable
private fun ChannelEmptyPromptCard(channel: CoachChannel, lang: AppLanguage) {
    val (title, body) = when (channel) {
        CoachChannel.PLAN_TOMORROW -> when (lang) {
            AppLanguage.UZ -> "Ertangi kun rejasi (Alohida chat)" to
                "Ertangi rejangizni yozing yoki ovozda ayting (masalan: \"09:00-12:00 Operatsion tizimlar, 14:00-16:30 Android loyiha, 18:00-19:00 Zal\"). AI ortiqcha yuklama, tanaffus va uyqu himoyasini tekshiradi."
            AppLanguage.RU -> "План на завтра (Отдельный чат)" to
                "Опишите задачи на завтра — ИИ проверит реалистичность, буферы отдыха, спорт и защиту сна."
            AppLanguage.EN -> "Tomorrow's Plan (Dedicated Thread)" to
                "Type or speak tomorrow's schedule (e.g. \"09:00-12:00 Study OS, 14:00-16:30 Build Android project, 18:00-19:00 Gym\"). DayLens critiques overbooking, breaks, movement & sleep protection."
        }
        CoachChannel.PLAN_TODAY -> when (lang) {
            AppLanguage.UZ -> "Bugungi kun rejasi (Alohida chat)" to
                "Bugungi vazifalaringizni kiriting va eslatmalarni bir tugma bilan yoqing."
            AppLanguage.RU -> "План на сегодня (Отдельный чат)" to
                "Введите задачи на сегодня, проверьте баланс нагрузки и включите напоминания."
            AppLanguage.EN -> "Today's Plan (Dedicated Thread)" to
                "Write or speak your schedule for today to critique workload realism and schedule timed notifications."
        }
        CoachChannel.EVENING_CHECKIN -> when (lang) {
            AppLanguage.UZ -> "Kechki AI hisobot (Productivity & Health)" to
                "Kun qanday o'tganini va qanday mashq qilganingizni yozing (masalan: \"6 soat o'qidim, 40 daqiqa yurdim, kechki 2 soat telefon\"). AI Productivity va Health ballarini 0-100 baholaydi — qadamlar, uyqu va ekran vaqti ham hisobga olinadi."
            AppLanguage.RU -> "Вечерний ИИ-разбор (Productivity & Health)" to
                "Опишите, как прошёл день и как вы тренировались (например: «учился 6 часов, гулял 40 минут»). ИИ оценит Productivity и Health от 0 до 100 с учётом шагов, сна и экранного времени."
            AppLanguage.EN -> "Evening AI Check-in (Productivity & Health)" to
                "Text how you spent your day and how you exercised (e.g. \"studied 6h, walked 40 min, 2h phone at night\"). AI judges your Productivity and Health scores 0-100, using steps, sleep, and screen time too."
        }
        CoachChannel.FREE_CHAT -> when (lang) {
            AppLanguage.UZ -> "Erkin AI Murabbiy suhbati" to
                "Fokus, odatlar, chalg'ituvchi ilovalarni kamaytirish yoki 100 ballik natijangiz bo'yicha erkin savol bering."
            AppLanguage.RU -> "Свободный чат с ИИ-коучем" to
                "Задавайте любые вопросы о фокусе, привычках, дисциплине и анализе вашего дня."
            AppLanguage.EN -> "Free AI Coach Conversation" to
                "Ask anything about focus habits, beating phone distractions, energy management, or improving your 100-pt score."
        }
        CoachChannel.REPLAN_TODAY -> when (lang) {
            AppLanguage.UZ -> "Kun qolgan qismini qayta rejalashtirish" to
                "Reja buzildimi? Yuqoridagi 'Re-plan Now' tugmasini bosing yoki qolgan vazifalaringizni yozing — hozirgi vaqtdan uyqugacha real jadval tuziladi."
            AppLanguage.RU -> "Перепланирование остатка дня" to
                "График сбился? Нажмите 'Re-plan Now' или напишите, что важно успеть до сна."
            AppLanguage.EN -> "Adaptive Re-plan for Rest of Today" to
                "Schedule broke down? Tap 'Re-plan Now' above or type what matters most tonight—DayLens rebuilds your remaining hours until bedtime."
        }
        CoachChannel.SUNDAY_REFLECTION -> when (lang) {
            AppLanguage.UZ -> "Haftalik Yakshanba tahlili (5 savol)" to
                "'Open 5-Q Form' tugmasi orqali haftaning eng katta yutug'i, vaqt o'g'risi, odatlar, energiya va kelasi hafta 3 ta maqsadini tahlil qiling."
            AppLanguage.RU -> "Воскресная рефлексия (5 вопросов)" to
                "Нажмите 'Open 5-Q Form' для еженедельного разбора побед, потерь времени и 3 целей на следующую неделю."
            AppLanguage.EN -> "Weekly Sunday 5-Question Reflection" to
                "Tap 'Open 5-Q Form' above to review your biggest win, biggest time leak, habit consistency, energy curve, and top 3 goals for next week."
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(text = body, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PlanCritiqueCardWidget(
    message: ChatMessageEntity,
    critique: PlanCritiquePayload,
    onKeepOriginal: () -> Unit,
    onApplySuggested: () -> Unit,
    onEditBeforeApply: () -> Unit,
    onViewInTodayTab: () -> Unit,
    onOpenAiSettings: () -> Unit
) {
    // Automatically show the tab matching whichever variant the user applied
    var showSuggestedTab by remember(critique.appliedVariant) {
        mutableStateOf(critique.appliedVariant != "ORIGINAL")
    }
    val warnings = critique.flags.allWarnings()

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Plan Critique · ${critique.targetDate}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (critique.usedCloudAi) "✨ Cloud AI Critique" else "⚡ Local Offline Planner",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (critique.usedCloudAi) EmeraldPrimary else AmberWarn
                    )
                }
                Surface(
                    color = (if (critique.isPlanRealistic) EmeraldPrimary else AmberWarn).copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = if (critique.isPlanRealistic) "Realistic" else "Needs Revision",
                        color = if (critique.isPlanRealistic) EmeraldPrimary else AmberWarn,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Show clear API error banner if cloud AI failed (e.g. invalid API key)
            critique.cloudAiWarning?.takeIf { it.isNotBlank() }?.let { aiErr ->
                Surface(
                    color = RoseDanger.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = aiErr,
                            style = MaterialTheme.typography.labelSmall,
                            color = RoseDanger
                        )
                        Text(
                            text = "Tap to check / verify API key in Settings →",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = SkyInfo,
                            modifier = Modifier.clickable { onOpenAiSettings() }
                        )
                    }
                }
            }

            if (warnings.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    warnings.forEach { warn ->
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = AmberWarn,
                                modifier = Modifier
                                    .size(16.dp)
                                    .padding(top = 2.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(text = warn, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            val suggestedLabel = if (critique.appliedVariant == "EDITED") {
                "Edited Plan (${critique.suggestedRevisedPlan.size})"
            } else {
                "Suggested Plan (${critique.suggestedRevisedPlan.size})"
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = showSuggestedTab,
                    onClick = { showSuggestedTab = true },
                    label = { Text(suggestedLabel) }
                )
                FilterChip(
                    selected = !showSuggestedTab,
                    onClick = { showSuggestedTab = false },
                    label = { Text("My Original (${critique.parsedOriginalPlan.size})") }
                )
            }

            val tasksToDisplay = if (showSuggestedTab) {
                critique.suggestedRevisedPlan
            } else {
                critique.parsedOriginalPlan
            }

            tasksToDisplay.forEach { task ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "${task.startTime}–${task.endTime} · ${task.title}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    Text(
                        text = "${task.category} (${task.priority})",
                        style = MaterialTheme.typography.labelSmall,
                        color = SkyInfo
                    )
                }
            }

            HorizontalDivider()

            val appliedVariant = critique.appliedVariant
            if (message.planApplied) {
                Surface(
                    color = EmeraldPrimary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = EmeraldPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            val statusText = when (appliedVariant) {
                                "EDITED" -> "Edited plan scheduled (${critique.suggestedRevisedPlan.size} tasks)"
                                "ORIGINAL" -> "Original plan scheduled (${critique.parsedOriginalPlan.size} tasks)"
                                else -> "Suggested plan scheduled (${critique.suggestedRevisedPlan.size} tasks)"
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TextButton(
                            onClick = onViewInTodayTab,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("View on Today", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(3.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }

            val suggestedAlreadyActive = message.planApplied && (appliedVariant == "SUGGESTED" || appliedVariant == "EDITED")
            val originalAlreadyActive = message.planApplied && appliedVariant == "ORIGINAL"

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onApplySuggested,
                    enabled = !suggestedAlreadyActive,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1.25f)
                ) {
                    Text(
                        text = if (suggestedAlreadyActive) "✓ Applied" else "Apply Suggested",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onKeepOriginal,
                    enabled = !originalAlreadyActive,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (originalAlreadyActive) "✓ Kept Mine" else "Keep Mine",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onEditBeforeApply,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Edit", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun VisualEditPlanDialog(
    targetDate: String,
    categories: List<String>,
    initialTasks: List<AiParsedTaskJson>,
    onApplyEdited: (List<AiParsedTaskJson>) -> Unit,
    onDismiss: () -> Unit
) {
    val editableTasks = remember(initialTasks) {
        mutableStateListOf<AiParsedTaskJson>().apply {
            if (initialTasks.isEmpty()) {
                add(
                    AiParsedTaskJson(
                        title = "Focus Block",
                        startTime = "09:00",
                        endTime = "10:30",
                        category = categories.firstOrNull() ?: ActivityCategories.STUDY,
                        priority = PlanPriority.HIGH.name
                    )
                )
            } else {
                addAll(initialTasks)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Plan ($targetDate)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                editableTasks.forEachIndexed { idx, task ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Task #${idx + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                if (editableTasks.size > 1) {
                                    IconButton(
                                        onClick = { editableTasks.removeAt(idx) },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Remove task",
                                            tint = RoseDanger,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = task.title,
                                onValueChange = { newTitle ->
                                    editableTasks[idx] = task.copy(title = newTitle)
                                },
                                label = { Text("Task Title") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = task.startTime,
                                    onValueChange = { newStart ->
                                        editableTasks[idx] = task.copy(startTime = newStart)
                                    },
                                    label = { Text("Start (HH:mm)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = task.endTime,
                                    onValueChange = { newEnd ->
                                        editableTasks[idx] = task.copy(endTime = newEnd)
                                    },
                                    label = { Text("End (HH:mm)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                categories.forEach { cat ->
                                    FilterChip(
                                        selected = task.category.equals(cat, ignoreCase = true),
                                        onClick = { editableTasks[idx] = task.copy(category = cat) },
                                        label = { Text(cat, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PlanPriority.entries.forEach { prio ->
                                    FilterChip(
                                        selected = task.priority.equals(prio.name, ignoreCase = true),
                                        onClick = { editableTasks[idx] = task.copy(priority = prio.name) },
                                        label = { Text(prio.label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        val lastEnd = editableTasks.lastOrNull()?.endTime ?: "18:00"
                        editableTasks.add(
                            AiParsedTaskJson(
                                title = "New Task",
                                startTime = lastEnd,
                                endTime = "20:00",
                                category = categories.firstOrNull() ?: ActivityCategories.STUDY,
                                priority = PlanPriority.MEDIUM.name
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Another Task")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleaned = editableTasks
                        .filter { it.title.isNotBlank() }
                        .map { it.normalized() }
                    if (cleaned.isNotEmpty()) {
                        onApplyEdited(cleaned)
                    }
                },
                enabled = editableTasks.any { it.title.isNotBlank() }
            ) {
                Text("Save & Schedule")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun SundayReflectionDialog(
    onSubmit: (String, String, String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var q1Win by remember { mutableStateOf("") }
    var q2Leak by remember { mutableStateOf("") }
    var q3Habits by remember { mutableStateOf("") }
    var q4Energy by remember { mutableStateOf("") }
    var q5Goals by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Weekly Sunday 5-Question Reflection") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = q1Win, onValueChange = { q1Win = it }, label = { Text("1. Biggest win this week") }, singleLine = true)
                OutlinedTextField(value = q2Leak, onValueChange = { q2Leak = it }, label = { Text("2. Biggest time leak") }, singleLine = true)
                OutlinedTextField(value = q3Habits, onValueChange = { q3Habits = it }, label = { Text("3. Habit consistency status") }, singleLine = true)
                OutlinedTextField(value = q4Energy, onValueChange = { q4Energy = it }, label = { Text("4. Energy pattern observed") }, singleLine = true)
                OutlinedTextField(value = q5Goals, onValueChange = { q5Goals = it }, label = { Text("5. Top 3 goals for next week") }, maxLines = 2)
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(q1Win, q2Leak, q3Habits, q4Energy, q5Goals) },
                enabled = q1Win.isNotBlank() || q5Goals.isNotBlank()
            ) {
                Text("Analyze with AI Coach")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
