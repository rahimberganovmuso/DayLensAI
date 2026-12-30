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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylens.ai.data.ai.AiJsonParser
import com.daylens.ai.data.ai.AiParsedTaskJson
import com.daylens.ai.data.ai.PlanCritiquePayload
import com.daylens.ai.data.collector.PermissionsHelper
import com.daylens.ai.data.collector.VoiceRecognitionHelper
import com.daylens.ai.data.local.ChatMessageEntity
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.ui.theme.AmberWarn
import com.daylens.ai.ui.theme.EmeraldPrimary
import com.daylens.ai.ui.theme.SkyInfo

@Composable
fun CoachScreen(
    viewModel: CoachViewModel
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val voiceHelper = remember { VoiceRecognitionHelper(context) }

    DisposableEffect(Unit) {
        onDispose { voiceHelper.stopListening() }
    }

    var inputText by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var showSundayDialog by remember { mutableStateOf(false) }
    var editingPlanPair by remember { mutableStateOf<Pair<ChatMessageEntity, List<AiParsedTaskJson>>?>(null) }

    LaunchedEffect(state.messages.size) {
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
                inputText = if (inputText.isBlank()) spoken else "$inputText $spoken"
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            isListening = true
            val ok = voiceHelper.startListening(
                localeTag = state.settings.language.speechLocale,
                onPartial = {},
                onFinalResult = {
                    isListening = false
                    inputText = if (inputText.isBlank()) it else "$inputText $it"
                },
                onError = {
                    isListening = false
                    runCatching {
                        fallbackSpeechLauncher.launch(
                            voiceHelper.buildFallbackIntent(
                                state.settings.language.speechLocale,
                                "Speak your plan or question"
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
                            "Speak your plan"
                        )
                    )
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Action & Mode Strip
        Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "DayLens AI Coach (${state.settings.language.displayName})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (state.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.planCritiqueMode && state.targetDay == CoachTargetDay.TOMORROW,
                        onClick = {
                            viewModel.setPlanCritiqueMode(true)
                            viewModel.setTargetDay(CoachTargetDay.TOMORROW)
                        },
                        label = { Text("Plan Tomorrow") }
                    )
                    FilterChip(
                        selected = state.planCritiqueMode && state.targetDay == CoachTargetDay.TODAY,
                        onClick = {
                            viewModel.setPlanCritiqueMode(true)
                            viewModel.setTargetDay(CoachTargetDay.TODAY)
                        },
                        label = { Text("Plan Today") }
                    )
                    FilterChip(
                        selected = !state.planCritiqueMode,
                        onClick = { viewModel.setPlanCritiqueMode(false) },
                        label = { Text("Free Coach Chat") }
                    )
                    AssistChip(
                        onClick = { viewModel.triggerReplanRestOfDay() },
                        label = { Text("Re-plan Rest of Day") },
                        leadingIcon = {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                    AssistChip(
                        onClick = { showSundayDialog = true },
                        label = { Text("Sunday 5-Q Reflection") }
                    )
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

        // Messages List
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
                    CoachWelcomePromptCard(lang = state.settings.language)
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
                                viewModel.applyPlanFromCard(msg, critique.parsedOriginalPlan)
                            },
                            onApplySuggested = {
                                viewModel.applyPlanFromCard(msg, critique.suggestedRevisedPlan)
                            },
                            onEditBeforeApply = {
                                editingPlanPair = msg to critique.suggestedRevisedPlan.ifEmpty { critique.parsedOriginalPlan }
                            }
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
                            isListening = true
                            val ok = voiceHelper.startListening(
                                localeTag = state.settings.language.speechLocale,
                                onPartial = {},
                                onFinalResult = {
                                    isListening = false
                                    inputText = if (inputText.isBlank()) it else "$inputText $it"
                                },
                                onError = {
                                    isListening = false
                                    runCatching {
                                        fallbackSpeechLauncher.launch(
                                            voiceHelper.buildFallbackIntent(
                                                state.settings.language.speechLocale,
                                                "Speak your plan"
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
                                            "Speak your plan"
                                        )
                                    )
                                }
                            }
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
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            if (state.planCritiqueMode) {
                                "Speak/type ${state.targetDay.name.lowercase()}'s plan (e.g. 09:00-12:00 Study OS, 14:00-17:00 Code...)"
                            } else {
                                "Ask DayLens Coach..."
                            }
                        )
                    },
                    maxLines = 4,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = {
                        val toSend = inputText
                        inputText = ""
                        viewModel.sendUserPrompt(toSend)
                    },
                    enabled = inputText.isNotBlank() && !state.isLoading
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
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
        EditPlanTasksDialog(
            targetDate = message.targetPlanDate,
            initialTasks = initialTasks,
            onApplyEdited = { edited ->
                viewModel.applyPlanFromCard(message, edited)
                editingPlanPair = null
            },
            onDismiss = { editingPlanPair = null }
        )
    }
}

@Composable
private fun CoachWelcomePromptCard(lang: AppLanguage) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val (title, body) = when (lang) {
                AppLanguage.UZ -> "Ertangi yoki bugungi rejangizni yozing / gapiring" to
                    "Masalan: \"09:00 dan 12:30 gacha Operatsion tizimlarni o'qiyman, keyin 13:00 dan 17:00 gacha Android loyiha yozaman, 23:30 gacha LeetCode qilaman\". AI rejangizdagi ortiqcha yuklama, tanaffus yetishmasligi, uyqu va sog'liq xatarlarini tekshirib, tuzatilgan rejani bir tugma bilan qo'llaydi."
                AppLanguage.RU -> "Напишите или продиктуйте план на завтра / сегодня" to
                    "ИИ проверит реалистичность времени, наличие перерывов, защиту сна, физическую активность и риски отвлечений, после чего вы сможете применить улучшенный план в одно нажатие."
                AppLanguage.EN -> "Share your plan for Tomorrow or Today" to
                    "Example: \"09:00-12:30 study Operating Systems, 13:00-17:00 build Android app, 22:00-00:30 LeetCode\". DayLens AI parses your tasks, critiques overbooking, missing breaks, sleep risks & movement gaps, and lets you apply the improved plan in one tap."
            }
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
    onEditBeforeApply: () -> Unit
) {
    var showSuggestedTab by remember { mutableStateOf(true) }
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
                Text(
                    text = "Plan Critique · ${critique.targetDate}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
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

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = showSuggestedTab,
                    onClick = { showSuggestedTab = true },
                    label = { Text("Suggested Plan (${critique.suggestedRevisedPlan.size})") }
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
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${task.startTime}–${task.endTime} · ${task.title}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${task.category} (${task.priority})",
                        style = MaterialTheme.typography.labelSmall,
                        color = SkyInfo
                    )
                }
            }

            HorizontalDivider()

            if (message.planApplied) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = EmeraldPrimary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Plan applied & timed reminders scheduled",
                        style = MaterialTheme.typography.labelMedium,
                        color = EmeraldPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onApplySuggested,
                    modifier = Modifier.weight(1.3f)
                ) {
                    Text("Apply Suggested", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = onKeepOriginal,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Keep My Plan", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onEditBeforeApply) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("Edit", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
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

@Composable
private fun EditPlanTasksDialog(
    targetDate: String,
    initialTasks: List<AiParsedTaskJson>,
    onApplyEdited: (List<AiParsedTaskJson>) -> Unit,
    onDismiss: () -> Unit
) {
    var editableLines by remember(initialTasks) {
        mutableStateOf(
            initialTasks.joinToString("\n") {
                "${it.startTime}-${it.endTime} | ${it.title} | ${it.category} | ${it.priority}"
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Plan ($targetDate)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Format per line: HH:mm-HH:mm | Title | Category | Priority",
                    style = MaterialTheme.typography.labelSmall
                )
                OutlinedTextField(
                    value = editableLines,
                    onValueChange = { editableLines = it },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val parsed = editableLines.lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .mapNotNull { line ->
                        val parts = line.split("|").map { it.trim() }
                        val times = parts.getOrNull(0)?.split("-", "–").orEmpty()
                        if (times.size == 2 && parts.size >= 2) {
                            AiParsedTaskJson(
                                title = parts[1],
                                startTime = times[0].trim(),
                                endTime = times[1].trim(),
                                category = parts.getOrNull(2) ?: "Study/University",
                                priority = parts.getOrNull(3) ?: "MEDIUM"
                            ).normalized()
                        } else null
                    }
                if (parsed.isNotEmpty()) {
                    onApplyEdited(parsed)
                }
            }) {
                Text("Save & Schedule")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
