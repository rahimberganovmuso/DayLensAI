package com.daylens.ai.ui.today

import android.Manifest
import android.app.Activity
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylens.ai.data.collector.PermissionsHelper
import com.daylens.ai.data.collector.VoiceRecognitionHelper
import com.daylens.ai.data.local.DailySummaryEntity
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.logging.ParsedActivityDraft
import com.daylens.ai.domain.model.ActivityCategories
import com.daylens.ai.domain.model.AppCategory
import com.daylens.ai.domain.model.PlanPriority
import com.daylens.ai.domain.model.PlanStatus
import com.daylens.ai.domain.model.RubricWeights
import com.daylens.ai.ui.theme.AmberWarn
import com.daylens.ai.ui.theme.EmeraldPrimary
import com.daylens.ai.ui.theme.RoseDanger
import com.daylens.ai.ui.theme.SkyInfo
import com.daylens.ai.ui.theme.scoreColor
import com.daylens.ai.util.Formatters
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    onNavigateToSettings: () -> Unit,
    onNavigateToCoach: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var showCheckInSheet by remember { mutableStateOf(false) }
    var showAddPlanDialog by remember { mutableStateOf(false) }
    var skipDialogPlan by remember { mutableStateOf<PlanItemEntity?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCheckInSheet = true },
                icon = { Icon(Icons.Default.Mic, contentDescription = "Check-In") },
                text = { Text("Check-In / Voice") }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                TodayTopHeader(
                    selectedDate = state.selectedDate,
                    isPrivateDay = state.summary?.isPrivateDay == true,
                    isSyncing = state.isSyncing,
                    onPrevDay = { viewModel.shiftDate(-1) },
                    onNextDay = { viewModel.shiftDate(1) },
                    onTogglePrivate = { viewModel.togglePrivateDay(it) },
                    onRefresh = { viewModel.refreshNow() }
                )
            }

            state.statusBanner?.let { msg ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.clearBanner() }
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            val hcAnyGranted = state.healthConnectStatus?.anyGranted == true
            if (!state.settings.onboardingDismissed && (!state.usagePermissionGranted || !hcAnyGranted)) {
                item {
                    PermissionsOnboardingBanner(
                        usageGranted = state.usagePermissionGranted,
                        healthGranted = hcAnyGranted,
                        onOpenSettings = onNavigateToSettings,
                        onDismiss = { viewModel.dismissOnboardingBanner() }
                    )
                }
            }

            item {
                ScoreRingCard(
                    summary = state.summary,
                    weights = state.settings.rubricWeights.normalized()
                )
            }

            item {
                ScreenTimeSummaryCard(
                    summary = state.summary,
                    usageGranted = state.usagePermissionGranted,
                    distractingLimitMin = state.settings.distractingLimitMinutes,
                    lateStart = state.settings.lateNightStartHour,
                    lateEnd = state.settings.lateNightEndHour,
                    topApps = state.appUsage.take(4),
                    onGrantUsageAccess = {
                        context.startActivity(PermissionsHelper.usageAccessIntent(context))
                    }
                )
            }

            item {
                HealthSummaryCard(
                    health = state.health,
                    hcStatus = state.healthConnectStatus,
                    stepGoal = state.settings.dailyStepGoal,
                    sleepGoalMin = state.settings.dailySleepGoalMinutes,
                    effectiveWorkoutMin = state.summary?.workoutMinutes ?: 0,
                    onConfigureHealth = onNavigateToSettings
                )
            }

            item {
                PlanVsActualSectionHeader(
                    completedCount = state.planItems.count { PlanStatus.fromString(it.status) == PlanStatus.DONE },
                    totalCount = state.planItems.size,
                    onAddPlan = { showAddPlanDialog = true },
                    onPlanWithAi = onNavigateToCoach
                )
            }

            if (state.planItems.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "No plan set for this day yet",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Chat with Coach AI to critique & build your plan, or add tasks manually.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onNavigateToCoach) { Text("Plan with AI Coach") }
                                OutlinedButton(onClick = { showAddPlanDialog = true }) { Text("+ Manual Task") }
                            }
                        }
                    }
                }
            } else {
                items(state.planItems, key = { "plan_${it.id}" }) { item ->
                    PlanTimelineItemCard(
                        item = item,
                        onMarkDone = { viewModel.markPlanDone(item.id) },
                        onSnooze = { viewModel.snoozePlan(item.id, 30) },
                        onSkip = { skipDialogPlan = item }
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Logged Activities (${state.activityLogs.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = { showCheckInSheet = true }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Log Activity")
                    }
                }
            }

            if (state.activityLogs.isEmpty()) {
                item {
                    Text(
                        text = "Tap 'Check-In / Voice' to speak or type what you worked on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(state.activityLogs, key = { "log_${it.id}" }) { log ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${Formatters.formatEpochTime(log.startTimeMs)}–${Formatters.formatEpochTime(log.endTimeMs)} · ${log.title}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${log.category} · ${Formatters.formatMinutes(log.durationMinutes)} · Energy ${log.energy}/5 · Mood ${log.mood}/5",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (log.notes.isNotBlank()) {
                                    Text(
                                        text = log.notes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(onClick = { viewModel.deleteActivityLog(log) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCheckInSheet) {
        QuickCheckInBottomSheet(
            categories = state.settings.customCategories,
            speechLocale = state.settings.language.speechLocale,
            onParseNaturalText = { raw, cb -> viewModel.parseNaturalLanguageLog(raw, cb) },
            onSaveDrafts = { drafts, src ->
                viewModel.saveParsedDrafts(drafts, src)
                showCheckInSheet = false
            },
            onDismiss = { showCheckInSheet = false }
        )
    }

    if (showAddPlanDialog) {
        AddManualPlanDialog(
            categories = state.settings.customCategories,
            onSave = { title, start, end, cat, prio ->
                viewModel.addManualPlanItem(title, start, end, cat, prio)
                showAddPlanDialog = false
            },
            onDismiss = { showAddPlanDialog = false }
        )
    }

    skipDialogPlan?.let { planItem ->
        SkipReasonDialog(
            planTitle = planItem.title,
            onConfirm = { reason ->
                viewModel.skipPlan(planItem.id, reason)
                skipDialogPlan = null
            },
            onDismiss = { skipDialogPlan = null }
        )
    }
}

@Composable
private fun TodayTopHeader(
    selectedDate: LocalDate,
    isPrivateDay: Boolean,
    isSyncing: Boolean,
    onPrevDay: () -> Unit,
    onNextDay: () -> Unit,
    onTogglePrivate: (Boolean) -> Unit,
    onRefresh: () -> Unit
) {
    val label = when (selectedDate) {
        LocalDate.now() -> "Today · ${selectedDate.format(DateTimeFormatter.ofPattern("MMM d"))}"
        LocalDate.now().minusDays(1) -> "Yesterday · ${selectedDate.format(DateTimeFormatter.ofPattern("MMM d"))}"
        LocalDate.now().plusDays(1) -> "Tomorrow · ${selectedDate.format(DateTimeFormatter.ofPattern("MMM d"))}"
        else -> selectedDate.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy"))
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrevDay) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous day")
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = onNextDay,
                    enabled = !selectedDate.isAfter(LocalDate.now())
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Next day")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = isPrivateDay,
                    onClick = { onTogglePrivate(!isPrivateDay) },
                    label = { Text(if (isPrivateDay) "Private" else "Standard") },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isPrivateDay) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
                IconButton(onClick = onRefresh, enabled = !isSyncing) {
                    if (isSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Sync now")
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsOnboardingBanner(
    usageGranted: Boolean,
    healthGranted: Boolean,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Finish Phone Permissions Setup",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            val missing = buildList {
                if (!usageGranted) add("Screen Time (Usage Access)")
                if (!healthGranted) add("Health Connect (Steps & Sleep)")
            }.joinToString(" & ")
            Text(
                text = "Enable $missing in Settings for automatic daily tracking & accurate 100-pt scores.",
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpenSettings) { Text("Open Checklist") }
                TextButton(onClick = onDismiss) { Text("Hide") }
            }
        }
    }
}

@Composable
private fun ScoreRingCard(
    summary: DailySummaryEntity?,
    weights: RubricWeights
) {
    val totalScore = summary?.totalScore ?: 0
    val animatedProgress by animateFloatAsState(
        targetValue = (totalScore / 100f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 700),
        label = "scoreRing"
    )
    val ringColor = scoreColor(totalScore)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(116.dp)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(
                        color = trackColor,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = stroke
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedProgress,
                        useCenter = false,
                        style = stroke
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$totalScore",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = ringColor
                    )
                    Text(
                        text = "/ 100 pts",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SubScoreBar("Productivity (AI)", summary?.planScore ?: 0f, weights.productivityPts)
                SubScoreBar("Health (AI)", summary?.healthScore ?: 0f, weights.healthPts)
                Text(
                    text = if (summary?.eveningCheckInDone == true) {
                        "Evening check-in done · AI judged"
                    } else {
                        "No evening check-in yet — text AI in Coach → Evening Check-in"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SubScoreBar(label: String, earned: Float, maxPts: Int) {
    val ratio = if (maxPts > 0) (earned / maxPts).coerceIn(0f, 1f) else 0f
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall)
            Text(
                text = "${"%.1f".format(earned)}/$maxPts",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
        LinearProgressIndicator(
            progress = { ratio },
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
        )
    }
}

@Composable
private fun ScreenTimeSummaryCard(
    summary: DailySummaryEntity?,
    usageGranted: Boolean,
    distractingLimitMin: Int,
    lateStart: Int,
    lateEnd: Int,
    topApps: List<com.daylens.ai.data.local.AppUsageSnapshotEntity>,
    onGrantUsageAccess: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = SkyInfo)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Screen Time & App Usage",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (usageGranted) {
                    Text(
                        text = Formatters.formatDurationMs(summary?.totalScreenTimeMs ?: 0L),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!usageGranted) {
                Text(
                    text = "Grant Android Usage Access to automatically track screen time, distracting apps, late-night usage, and unlocks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onGrantUsageAccess) {
                    Text("Enable Usage Access")
                }
            } else {
                val prodMin = ((summary?.productiveScreenMs ?: 0L) / 60_000L).toInt()
                val distMin = ((summary?.distractingScreenMs ?: 0L) / 60_000L).toInt()
                val lateMin = ((summary?.lateNightScreenMs ?: 0L) / 60_000L).toInt()
                val unlocks = summary?.unlockCount ?: 0
                val peakHr = summary?.peakDistractingHour ?: -1

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricPill("Productive", Formatters.formatMinutes(prodMin), EmeraldPrimary)
                    MetricPill(
                        "Distracting",
                        "${Formatters.formatMinutes(distMin)} / ${distractingLimitMin}m",
                        if (distMin > distractingLimitMin) RoseDanger else AmberWarn
                    )
                    MetricPill(
                        "Late (${"%02d".format(lateStart)}–${"%02d".format(lateEnd)})",
                        Formatters.formatMinutes(lateMin),
                        if (lateMin > 15) RoseDanger else SkyInfo
                    )
                }

                Text(
                    text = "Sessions/Unlocks: $unlocks" +
                        if (peakHr >= 0) " · Peak distracting hour: ${"%02d:00".format(peakHr)}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (topApps.isNotEmpty()) {
                    HorizontalDivider()
                    topApps.forEach { app ->
                        val cat = AppCategory.fromString(app.category)
                        val badgeColor = when (cat) {
                            AppCategory.PRODUCTIVE -> EmeraldPrimary
                            AppCategory.DISTRACTING -> RoseDanger
                            AppCategory.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${app.appLabel} (${cat.label})",
                                style = MaterialTheme.typography.bodySmall,
                                color = badgeColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = Formatters.formatDurationMs(app.totalForegroundMs),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthSummaryCard(
    health: com.daylens.ai.data.local.HealthSnapshotEntity?,
    hcStatus: com.daylens.ai.data.collector.HealthConnectStatus?,
    stepGoal: Int,
    sleepGoalMin: Int,
    effectiveWorkoutMin: Int,
    onConfigureHealth: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.DirectionsWalk, contentDescription = null, tint = EmeraldPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Health Connect Summary",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (hcStatus?.anyGranted != true) {
                    TextButton(onClick = onConfigureHealth) { Text("Connect") }
                }
            }

            val steps = health?.steps ?: 0
            val sleepMin = health?.sleepMinutes ?: 0
            val cals = health?.activeCalories ?: 0
            val hr = health?.avgHeartRate ?: 0

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricPill("Steps", "$steps / $stepGoal", EmeraldPrimary)
                MetricPill(
                    "Sleep",
                    "${Formatters.formatMinutes(sleepMin)} / ${Formatters.formatMinutes(sleepGoalMin)}",
                    SkyInfo
                )
                MetricPill("Workout", Formatters.formatMinutes(effectiveWorkoutMin), AmberWarn)
            }

            val extra = buildList {
                if (cals > 0) add("$cals active kcal")
                if (hr > 0) add("Avg HR $hr bpm")
                if (hcStatus?.isAvailable == false) add("Health Connect app not installed/enabled")
                else if (hcStatus?.anyGranted == false) add("Grant Health Connect read permissions in Settings")
            }.joinToString(" · ")

            if (extra.isNotBlank()) {
                Text(
                    text = extra,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MetricPill(title: String, value: String, accent: androidx.compose.ui.graphics.Color) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = accent
        )
    }
}

@Composable
private fun PlanVsActualSectionHeader(
    completedCount: Int,
    totalCount: Int,
    onAddPlan: () -> Unit,
    onPlanWithAi: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "Plan Timeline ($completedCount/$totalCount done)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        Row {
            TextButton(onClick = onPlanWithAi) { Text("AI Critique") }
            TextButton(onClick = onAddPlan) { Text("+ Add") }
        }
    }
}

@Composable
private fun PlanTimelineItemCard(
    item: PlanItemEntity,
    onMarkDone: () -> Unit,
    onSnooze: () -> Unit,
    onSkip: () -> Unit
) {
    val status = PlanStatus.fromString(item.status)
    val badgeColor = when (status) {
        PlanStatus.DONE -> EmeraldPrimary
        PlanStatus.SKIPPED -> RoseDanger
        PlanStatus.SNOOZED -> AmberWarn
        PlanStatus.PENDING -> SkyInfo
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${Formatters.formatEpochTime(item.startTimeMs)}–${Formatters.formatEpochTime(item.endTimeMs)} · ${item.title}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${item.category} · ${item.priority} · ${Formatters.formatMinutes(item.durationMinutes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = badgeColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = status.label,
                        color = badgeColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (item.skipReason.isNotBlank()) {
                Text(
                    text = "Skip reason: ${item.skipReason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = RoseDanger
                )
            }

            if (status == PlanStatus.PENDING || status == PlanStatus.SNOOZED) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = onMarkDone,
                        label = { Text("Done") },
                        leadingIcon = {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                    AssistChip(
                        onClick = onSnooze,
                        label = { Text("Snooze 30m") },
                        leadingIcon = {
                            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                    AssistChip(
                        onClick = onSkip,
                        label = { Text("Skip") },
                        leadingIcon = {
                            Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun QuickCheckInBottomSheet(
    categories: List<String>,
    speechLocale: String,
    onParseNaturalText: (String, (List<ParsedActivityDraft>) -> Unit) -> Unit,
    onSaveDrafts: (List<ParsedActivityDraft>, String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val voiceHelper = remember { VoiceRecognitionHelper(context) }
    DisposableEffect(Unit) {
        onDispose { voiceHelper.stopListening() }
    }

    var useVoiceOrNlTab by remember { mutableStateOf(true) }
    var nlInput by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf<String?>(null) }
    var parsedDrafts by remember { mutableStateOf<List<ParsedActivityDraft>>(emptyList()) }
    var usedVoice by remember { mutableStateOf(false) }

    // Manual single-entry fields
    var manualTitle by remember { mutableStateOf("") }
    var manualStart by remember { mutableStateOf("14:00") }
    var manualEnd by remember { mutableStateOf("15:00") }
    var manualCategory by remember { mutableStateOf(categories.firstOrNull() ?: ActivityCategories.STUDY) }
    var manualEnergy by remember { mutableFloatStateOf(4f) }
    var manualMood by remember { mutableFloatStateOf(4f) }
    var manualNotes by remember { mutableStateOf("") }

    val fallbackSpeechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        isListening = false
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            if (spoken.isNotBlank()) {
                usedVoice = true
                nlInput = if (nlInput.isBlank()) spoken else "$nlInput, $spoken"
                onParseNaturalText(nlInput) { parsedDrafts = it }
            }
        }
    }

    fun triggerVoiceCapture() {
        isListening = true
        voiceStatus = "Listening..."
        val started = voiceHelper.startListening(
            localeTag = speechLocale,
            onPartial = { voiceStatus = it },
            onFinalResult = { text ->
                isListening = false
                voiceStatus = null
                usedVoice = true
                nlInput = if (nlInput.isBlank()) text else "$nlInput, $text"
                onParseNaturalText(nlInput) { parsedDrafts = it }
            },
            onError = {
                isListening = false
                voiceStatus = null
                runCatching {
                    fallbackSpeechLauncher.launch(
                        voiceHelper.buildFallbackIntent(
                            localeTag = speechLocale,
                            prompt = "Speak your activity (e.g. From 14:00 to 16:00 I studied OS)"
                        )
                    )
                }.onFailure { err ->
                    voiceStatus = "Speech recognizer unavailable: ${err.message}"
                }
            }
        )
        if (!started) {
            runCatching {
                fallbackSpeechLauncher.launch(
                    voiceHelper.buildFallbackIntent(
                        localeTag = speechLocale,
                        prompt = "Speak your activity"
                    )
                )
            }.onFailure {
                isListening = false
                voiceStatus = "Voice input not available on this device."
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) triggerVoiceCapture()
        else voiceStatus = "Microphone permission denied."
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Log Activity Check-In",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = useVoiceOrNlTab,
                    onClick = { useVoiceOrNlTab = true },
                    label = { Text("Voice / Natural Text") }
                )
                FilterChip(
                    selected = !useVoiceOrNlTab,
                    onClick = { useVoiceOrNlTab = false },
                    label = { Text("Manual Form") }
                )
            }

            if (useVoiceOrNlTab) {
                OutlinedTextField(
                    value = nlInput,
                    onValueChange = { nlInput = it },
                    label = { Text("Describe what you did") },
                    placeholder = {
                        Text("From 14:00 to 16:00 I studied Operating Systems, then worked out 1 hour at the gym")
                    },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                voiceStatus?.let {
                    Text(text = it, style = MaterialTheme.typography.labelSmall, color = SkyInfo)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (isListening) {
                                voiceHelper.stopListening()
                                isListening = false
                                voiceStatus = null
                            } else if (PermissionsHelper.hasAudioPermission(context)) {
                                triggerVoiceCapture()
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isListening) "Stop Mic" else "Speak")
                    }

                    Button(
                        onClick = { onParseNaturalText(nlInput) { parsedDrafts = it } },
                        enabled = nlInput.isNotBlank()
                    ) {
                        Text("Parse Activities")
                    }
                }

                if (parsedDrafts.isNotEmpty()) {
                    Text(
                        text = "Parsed Preview (${parsedDrafts.size}):",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    parsedDrafts.forEachIndexed { idx, draft ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${draft.startTime}–${draft.endTime} · ${draft.title} (${draft.category})",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("Energy ${draft.energy}", style = MaterialTheme.typography.labelSmall)
                                    Slider(
                                        value = draft.energy.toFloat(),
                                        onValueChange = { v ->
                                            parsedDrafts = parsedDrafts.toMutableList().also {
                                                it[idx] = draft.copy(energy = v.toInt())
                                            }
                                        },
                                        valueRange = 1f..5f,
                                        steps = 3,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("Mood ${draft.mood}", style = MaterialTheme.typography.labelSmall)
                                    Slider(
                                        value = draft.mood.toFloat(),
                                        onValueChange = { v ->
                                            parsedDrafts = parsedDrafts.toMutableList().also {
                                                it[idx] = draft.copy(mood = v.toInt())
                                            }
                                        },
                                        valueRange = 1f..5f,
                                        steps = 3,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = { onSaveDrafts(parsedDrafts, if (usedVoice) "VOICE" else "MANUAL") },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save ${parsedDrafts.size} Check-In(s)")
                    }
                }
            } else {
                OutlinedTextField(
                    value = manualTitle,
                    onValueChange = { manualTitle = it },
                    label = { Text("Activity Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = manualStart,
                        onValueChange = { manualStart = it },
                        label = { Text("Start (HH:mm)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = manualEnd,
                        onValueChange = { manualEnd = it },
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
                            selected = manualCategory == cat,
                            onClick = { manualCategory = cat },
                            label = { Text(cat) }
                        )
                    }
                }
                Text("Energy: ${manualEnergy.toInt()}/5 · Mood: ${manualMood.toInt()}/5", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Slider(
                        value = manualEnergy,
                        onValueChange = { manualEnergy = it },
                        valueRange = 1f..5f,
                        steps = 3,
                        modifier = Modifier.weight(1f)
                    )
                    Slider(
                        value = manualMood,
                        onValueChange = { manualMood = it },
                        valueRange = 1f..5f,
                        steps = 3,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = manualNotes,
                    onValueChange = { manualNotes = it },
                    label = { Text("Notes (optional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onSaveDrafts(
                            listOf(
                                ParsedActivityDraft(
                                    title = manualTitle,
                                    startTime = manualStart,
                                    endTime = manualEnd,
                                    category = manualCategory,
                                    energy = manualEnergy.toInt(),
                                    mood = manualMood.toInt(),
                                    notes = manualNotes
                                )
                            ),
                            "MANUAL"
                        )
                    },
                    enabled = manualTitle.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Activity")
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun AddManualPlanDialog(
    categories: List<String>,
    onSave: (String, String, String, String, PlanPriority) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("09:00") }
    var end by remember { mutableStateOf("10:30") }
    var category by remember { mutableStateOf(categories.firstOrNull() ?: ActivityCategories.STUDY) }
    var priority by remember { mutableStateOf(PlanPriority.HIGH) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Planned Task") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task title") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = start,
                        onValueChange = { start = it },
                        label = { Text("Start HH:mm") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = end,
                        onValueChange = { end = it },
                        label = { Text("End HH:mm") },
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
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlanPriority.entries.forEach { p ->
                        FilterChip(
                            selected = priority == p,
                            onClick = { priority = p },
                            label = { Text(p.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, start, end, category, priority) },
                enabled = title.isNotBlank()
            ) {
                Text("Add Task")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkipReasonDialog(
    planTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val presets = listOf(
        "Overbooked schedule",
        "Low energy / fatigue",
        "Urgent unexpected task",
        "Distracted / procrastinated",
        "Needed rest"
    )
    var reason by remember { mutableStateOf(presets.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Skip: $planTitle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Select or type why this task was skipped (saved for your Daily Report critique):",
                    style = MaterialTheme.typography.bodySmall
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    presets.forEach { chip ->
                        FilterChip(
                            selected = reason == chip,
                            onClick = { reason = chip },
                            label = { Text(chip) }
                        )
                    }
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Reason note") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(reason.ifBlank { "Skipped" }) }) {
                Text("Save Skip")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
