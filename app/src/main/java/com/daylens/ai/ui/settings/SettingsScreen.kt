package com.daylens.ai.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.daylens.ai.ui.theme.RoseDanger
import com.daylens.ai.ui.theme.SkyInfo
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylens.ai.data.collector.HealthConnectCollector
import com.daylens.ai.data.collector.PermissionsHelper
import com.daylens.ai.domain.model.AiProviderType
import com.daylens.ai.domain.model.AppCategory
import com.daylens.ai.domain.model.AppLanguage
import com.daylens.ai.domain.model.RubricWeights
import com.daylens.ai.ui.theme.AmberWarn
import com.daylens.ai.ui.theme.EmeraldPrimary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    driveSectionSlot: (@Composable () -> Unit)? = null,
    backupSectionSlot: (@Composable () -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions(context) }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions(context) }

    val healthPermLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { viewModel.refreshPermissions(context) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(
                text = "Settings & Control Center",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        state.feedbackMessage?.let { msg ->
            item {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setFeedback(null) }
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // 1. Permissions Checklist
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "1. Android Permissions Checklist",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    val perms = state.permissions
                    PermissionChecklistRow(
                        title = "Screen Time (Usage Access)",
                        subtitle = "Required for UsageStatsManager daily screen time & app breakdown",
                        granted = perms?.usageAccessGranted == true,
                        onAction = { context.startActivity(PermissionsHelper.usageAccessIntent(context)) }
                    )
                    val hc = perms?.healthConnectStatus
                    PermissionChecklistRow(
                        title = "Health Connect",
                        subtitle = when {
                            hc?.allGranted == true -> "Steps, Sleep, Workouts, Calories & Heart Rate granted"
                            hc?.anyGranted == true -> "Partially granted (${hc.grantedPermissions.size}/${hc.requiredPermissions.size})"
                            hc?.isAvailable == true -> "Tap to grant read access"
                            else -> "Install or update Health Connect from Play Store"
                        },
                        granted = hc?.anyGranted == true,
                        onAction = {
                            if (hc?.isAvailable == true) {
                                runCatching {
                                    healthPermLauncher.launch(HealthConnectCollector.ALL_READ_PERMISSIONS)
                                }.onFailure {
                                    context.startActivity(PermissionsHelper.healthConnectManageOrInstallIntent(context))
                                }
                            } else {
                                context.startActivity(PermissionsHelper.healthConnectManageOrInstallIntent(context))
                            }
                        }
                    )
                    PermissionChecklistRow(
                        title = "Notifications",
                        subtitle = "Task reminders (Done / Snooze / Skip) & proactive nudges",
                        granted = perms?.notificationsGranted == true,
                        onAction = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                context.startActivity(PermissionsHelper.notificationSettingsIntent(context))
                            }
                        }
                    )
                    PermissionChecklistRow(
                        title = "Exact Alarms",
                        subtitle = "Precise task reminder timing (graceful fallback if disabled)",
                        granted = perms?.exactAlarmGranted == true,
                        onAction = { context.startActivity(PermissionsHelper.exactAlarmIntent(context)) }
                    )
                    PermissionChecklistRow(
                        title = "Microphone (Voice Logging)",
                        subtitle = "Voice check-in & spoken daily planning",
                        granted = perms?.audioGranted == true,
                        onAction = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                    )
                    PermissionChecklistRow(
                        title = "Unrestricted Battery",
                        subtitle = "Prevents OEM killer from skipping nightly reports & Drive sync",
                        granted = perms?.batteryOptimizationIgnored == true,
                        onAction = { context.startActivity(PermissionsHelper.batteryOptimizationIntent(context)) }
                    )
                }
            }
        }

        // 2. Language & AI Provider
        item {
            AiAndLanguageSection(
                state = state,
                onSelectLanguage = { viewModel.setLanguage(it) },
                onSaveAndVerifyAi = { provider, gemModel, oaiUrl, oaiModel, key ->
                    viewModel.saveAndVerifyAiSettings(provider, gemModel, oaiUrl, oaiModel, key)
                },
                onTestKeyNow = { viewModel.testAiConnectionNow() },
                onClearKey = { viewModel.clearApiKey(it) }
            )
        }

        // 3. 100-Point Rubric Weights & Goals/Limits
        item {
            RubricAndGoalsSection(
                state = state,
                onSaveWeights = { viewModel.saveRubricWeights(it) },
                onSaveGoals = { steps, deep, sleep, distLim, totLim, ls, le, rh, rm ->
                    viewModel.saveGoalsAndLimits(steps, deep, sleep, distLim, totLim, ls, le, rh, rm)
                }
            )
        }

        // 4. App Category Classifier & Limits
        item {
            AppCategoryClassifierSection(
                rules = state.appRules,
                onUpdateRule = { rule, cat, limit -> viewModel.updateAppRule(rule, cat, limit) }
            )
        }

        // 5. Custom Activity Categories
        item {
            CustomCategoriesSection(
                categories = state.settings.customCategories,
                onAdd = { viewModel.addCustomCategory(it) },
                onRemove = { viewModel.removeCustomCategory(it) }
            )
        }

        // 6. Google Drive v3 Sync Slot (injected in Phase 4 or status card)
        if (driveSectionSlot != null) {
            item { driveSectionSlot() }
        }

        // 7. PIN / Biometric App Lock
        item {
            AppLockSection(
                pinEnabled = state.settings.pinLockEnabled && state.hasPinConfigured,
                biometricEnabled = state.settings.biometricEnabled,
                onSavePin = { pin, bio -> viewModel.configurePinLock(pin, bio) },
                onToggleBiometric = { viewModel.setBiometricLock(it) },
                onDisable = { viewModel.disableAppLock() }
            )
        }

        // 8. JSON Backup / Restore Slot
        if (backupSectionSlot != null) {
            item { backupSectionSlot() }
        }
    }
}

@Composable
private fun PermissionChecklistRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            Surface(
                color = EmeraldPrimary.copy(alpha = 0.15f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "Granted",
                    color = EmeraldPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        } else {
            OutlinedButton(onClick = onAction) {
                Text("Grant", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiAndLanguageSection(
    state: SettingsUiState,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSaveAndVerifyAi: (AiProviderType, String, String, String, String) -> Unit,
    onTestKeyNow: () -> Unit,
    onClearKey: (AiProviderType) -> Unit
) {
    var provider by remember(state.settings.aiProviderType) { mutableStateOf(state.settings.aiProviderType) }
    var geminiModel by remember(state.settings.geminiModel) { mutableStateOf(state.settings.geminiModel) }
    var openAiUrl by remember(state.settings.openAiBaseUrl) { mutableStateOf(state.settings.openAiBaseUrl) }
    var openAiModel by remember(state.settings.openAiModel) { mutableStateOf(state.settings.openAiModel) }
    var apiKeyInput by remember { mutableStateOf("") }
    var showKeyPlaintext by remember { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "2. Coaching Language & AI Provider",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Text("Report & AI Coach Language (Default: Uzbek)", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = state.settings.language == lang,
                        onClick = { onSelectLanguage(lang) },
                        label = { Text(lang.displayName) }
                    )
                }
            }

            HorizontalDivider()

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiProviderType.entries.forEach { p ->
                    FilterChip(
                        selected = provider == p,
                        onClick = {
                            provider = p
                            if (p == AiProviderType.OPENAI_COMPATIBLE) {
                                if (openAiUrl.isBlank()) openAiUrl = "https://api.openai.com/v1"
                                if (openAiModel.isBlank()) openAiModel = "gpt-5.4-mini"
                            }
                        },
                        label = { Text(p.displayName) }
                    )
                }
            }

            if (provider == AiProviderType.GEMINI) {
                Text("Select or type Gemini model:", style = MaterialTheme.typography.labelSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("gemini-3.5-flash-lite", "gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash").forEach { preset ->
                        FilterChip(
                            selected = geminiModel == preset,
                            onClick = { geminiModel = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                OutlinedTextField(
                    value = geminiModel,
                    onValueChange = { geminiModel = it },
                    label = { Text("Gemini Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text("Select or type OpenAI model:", style = MaterialTheme.typography.labelSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "gpt-5.4-mini", "gpt-5.5", "gpt-5.5-pro", "gpt-4o-mini",
                        "gemini-3.5-flash-lite"
                    ).forEach { preset ->
                        FilterChip(
                            selected = openAiModel == preset,
                            onClick = { openAiModel = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Text("Endpoint preset:", style = MaterialTheme.typography.labelSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "https://api.openai.com/v1" to "OpenAI",
                        "https://generativelanguage.googleapis.com/v1beta/openai" to "Gemini (OpenAI-compat)"
                    ).forEach { (url, label) ->
                        FilterChip(
                            selected = openAiUrl.trim().trimEnd('/') == url,
                            onClick = {
                                openAiUrl = url
                                if (url.contains("generativelanguage.googleapis.com") &&
                                    !openAiModel.startsWith("gemini", ignoreCase = true)
                                ) {
                                    openAiModel = "gemini-3.5-flash-lite"
                                } else if (url.contains("api.openai.com") &&
                                    !openAiModel.startsWith("gpt", ignoreCase = true)
                                ) {
                                    openAiModel = "gpt-5.4-mini"
                                }
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                OutlinedTextField(
                    value = openAiUrl,
                    onValueChange = { openAiUrl = it },
                    label = { Text("OpenAI-Compatible Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = openAiModel,
                    onValueChange = { openAiModel = it },
                    label = { Text("Model Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            val keySaved = if (provider == AiProviderType.GEMINI) state.hasGeminiKey else state.hasOpenAiKey
            val verify = state.apiVerify
            val statusColor = when (verify.status) {
                ApiKeyVerifyStatus.VERIFIED -> EmeraldPrimary
                ApiKeyVerifyStatus.INVALID -> RoseDanger
                ApiKeyVerifyStatus.CHECKING -> SkyInfo
                ApiKeyVerifyStatus.NOT_SET -> AmberWarn
            }

            Surface(
                color = statusColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (verify.status) {
                        ApiKeyVerifyStatus.CHECKING -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        ApiKeyVerifyStatus.VERIFIED -> Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = EmeraldPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        ApiKeyVerifyStatus.INVALID -> Icon(
                            Icons.Default.Error,
                            contentDescription = null,
                            tint = RoseDanger,
                            modifier = Modifier.size(20.dp)
                        )
                        ApiKeyVerifyStatus.NOT_SET -> Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = AmberWarn,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (verify.status) {
                                ApiKeyVerifyStatus.VERIFIED -> "API Key Verified & Active"
                                ApiKeyVerifyStatus.INVALID -> "API Key Failed Verification"
                                ApiKeyVerifyStatus.CHECKING -> "Verifying API Key..."
                                ApiKeyVerifyStatus.NOT_SET -> "API Key Not Verified"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = statusColor
                        )
                        Text(
                            text = verify.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { typed ->
                    apiKeyInput = typed
                    val k = typed.trim()
                    // Live auto-switch provider based on pasted key format
                    if (k.startsWith("sk-", ignoreCase = true)) {
                        provider = AiProviderType.OPENAI_COMPATIBLE
                        if (openAiUrl.isBlank()) openAiUrl = "https://api.openai.com/v1"
                        if (openAiModel.isBlank()) openAiModel = "gpt-5.4-mini"
                    } else if (k.startsWith("AIza", ignoreCase = true)) {
                        // Keep OpenAI-Compatible provider when the Gemini OpenAI-compat endpoint is selected
                        if (!(provider == AiProviderType.OPENAI_COMPATIBLE &&
                                openAiUrl.contains("generativelanguage.googleapis.com"))
                        ) {
                            provider = AiProviderType.GEMINI
                        }
                    }
                },
                label = {
                    Text(
                        if (keySaved) "Paste new API Key to replace saved key"
                        else if (provider == AiProviderType.GEMINI) "Paste Gemini API Key (starts with AIza...)"
                        else "Paste OpenAI-Compatible API Key (sk-...)"
                    )
                },
                visualTransformation = if (showKeyPlaintext) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKeyPlaintext = !showKeyPlaintext }) {
                        Icon(
                            imageVector = if (showKeyPlaintext) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle key visibility"
                        )
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Button(
                    onClick = {
                        onSaveAndVerifyAi(provider, geminiModel, openAiUrl, openAiModel, apiKeyInput)
                        apiKeyInput = ""
                    },
                    enabled = verify.status != ApiKeyVerifyStatus.CHECKING
                ) {
                    Text("Save & Verify Key")
                }
                if (keySaved) {
                    OutlinedButton(
                        onClick = onTestKeyNow,
                        enabled = verify.status != ApiKeyVerifyStatus.CHECKING
                    ) {
                        Text("Test Key")
                    }
                    TextButton(
                        onClick = { onClearKey(provider) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("Clear", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun RubricAndGoalsSection(
    state: SettingsUiState,
    onSaveWeights: (RubricWeights) -> Unit,
    onSaveGoals: (Int, Int, Int, Int, Int, Int, Int, Int, Int) -> Unit
) {
    val s = state.settings
    var wPlan by remember(s.rubricWeights) { mutableStateOf(s.rubricWeights.planCompletionPts.toString()) }
    var wDeep by remember(s.rubricWeights) { mutableStateOf(s.rubricWeights.deepWorkPts.toString()) }
    var wDig by remember(s.rubricWeights) { mutableStateOf(s.rubricWeights.digitalDisciplinePts.toString()) }
    var wHealth by remember(s.rubricWeights) { mutableStateOf(s.rubricWeights.healthPts.toString()) }
    var wCons by remember(s.rubricWeights) { mutableStateOf(s.rubricWeights.consistencyPts.toString()) }

    var steps by remember(s.dailyStepGoal) { mutableStateOf(s.dailyStepGoal.toString()) }
    var deepMin by remember(s.dailyDeepWorkGoalMinutes) { mutableStateOf(s.dailyDeepWorkGoalMinutes.toString()) }
    var sleepMin by remember(s.dailySleepGoalMinutes) { mutableStateOf(s.dailySleepGoalMinutes.toString()) }
    var distLim by remember(s.distractingLimitMinutes) { mutableStateOf(s.distractingLimitMinutes.toString()) }
    var totLim by remember(s.totalScreenLimitMinutes) { mutableStateOf(s.totalScreenLimitMinutes.toString()) }
    var lateStart by remember(s.lateNightStartHour) { mutableStateOf(s.lateNightStartHour.toString()) }
    var lateEnd by remember(s.lateNightEndHour) { mutableStateOf(s.lateNightEndHour.toString()) }
    var repHour by remember(s.dailyReportHour) { mutableStateOf(s.dailyReportHour.toString()) }
    var repMin by remember(s.dailyReportMinute) { mutableStateOf(s.dailyReportMinute.toString()) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "3. 100-Pt Rubric Weights & Daily Targets",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumField("Plan", wPlan, { wPlan = it }, Modifier.weight(1f))
                NumField("Deep", wDeep, { wDeep = it }, Modifier.weight(1f))
                NumField("Digital", wDig, { wDig = it }, Modifier.weight(1f))
                NumField("Health", wHealth, { wHealth = it }, Modifier.weight(1f))
                NumField("Log", wCons, { wCons = it }, Modifier.weight(1f))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    onSaveWeights(
                        RubricWeights(
                            planCompletionPts = wPlan.toIntOrNull() ?: 30,
                            deepWorkPts = wDeep.toIntOrNull() ?: 25,
                            digitalDisciplinePts = wDig.toIntOrNull() ?: 15,
                            healthPts = wHealth.toIntOrNull() ?: 15,
                            consistencyPts = wCons.toIntOrNull() ?: 15
                        )
                    )
                }) { Text("Save Weights (Normalized to 100)") }

                TextButton(onClick = { onSaveWeights(RubricWeights()) }) {
                    Text("Reset 30/25/15/15/15")
                }
            }

            HorizontalDivider()

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Step Goal", steps, { steps = it }, Modifier.weight(1f))
                NumField("Deep Work (m)", deepMin, { deepMin = it }, Modifier.weight(1f))
                NumField("Sleep (m)", sleepMin, { sleepMin = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Distract Lim (m)", distLim, { distLim = it }, Modifier.weight(1f))
                NumField("Screen Lim (m)", totLim, { totLim = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Late Start Hr", lateStart, { lateStart = it }, Modifier.weight(1f))
                NumField("Late End Hr", lateEnd, { lateEnd = it }, Modifier.weight(1f))
                NumField("Report Hr", repHour, { repHour = it }, Modifier.weight(1f))
                NumField("Report Min", repMin, { repMin = it }, Modifier.weight(1f))
            }

            Button(onClick = {
                onSaveGoals(
                    steps.toIntOrNull() ?: 8000,
                    deepMin.toIntOrNull() ?: 240,
                    sleepMin.toIntOrNull() ?: 450,
                    distLim.toIntOrNull() ?: 90,
                    totLim.toIntOrNull() ?: 300,
                    lateStart.toIntOrNull() ?: 23,
                    lateEnd.toIntOrNull() ?: 6,
                    repHour.toIntOrNull() ?: 22,
                    repMin.toIntOrNull() ?: 30
                )
            }) {
                Text("Save Targets & Report Schedule")
            }
        }
    }
}

@Composable
private fun NumField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { ch -> ch.isDigit() }) },
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier
    )
}

@Composable
private fun AppCategoryClassifierSection(
    rules: List<com.daylens.ai.data.local.AppCategoryRuleEntity>,
    onUpdateRule: (com.daylens.ai.data.local.AppCategoryRuleEntity, AppCategory, Int) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }

    val filtered = remember(rules, searchQuery) {
        if (searchQuery.isBlank()) rules
        else rules.filter {
            it.appLabel.contains(searchQuery, ignoreCase = true) ||
                it.packageName.contains(searchQuery, ignoreCase = true)
        }
    }
    val visible = if (expanded) filtered.take(60) else filtered.take(8)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "4. App Classifier (${rules.size} apps)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Collapse" else "Show More")
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search installed apps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            visible.forEach { rule ->
                val currentCat = AppCategory.fromString(rule.category)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = rule.appLabel,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AppCategory.entries.forEach { cat ->
                                FilterChip(
                                    selected = currentCat == cat,
                                    onClick = { onUpdateRule(rule, cat, rule.dailyLimitMinutes) },
                                    label = { Text(cat.label.take(4), style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                    if (currentCat == AppCategory.DISTRACTING) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("App daily limit:", style = MaterialTheme.typography.labelSmall)
                            listOf(0, 15, 30, 60).forEach { lim ->
                                FilterChip(
                                    selected = rule.dailyLimitMinutes == lim,
                                    onClick = { onUpdateRule(rule, currentCat, lim) },
                                    label = { Text(if (lim == 0) "Global" else "${lim}m", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomCategoriesSection(
    categories: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit
) {
    var newCat by remember { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "5. Activity Categories",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = true,
                        onClick = { onRemove(cat) },
                        label = { Text("$cat ×") }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newCat,
                    onValueChange = { newCat = it },
                    label = { Text("New category") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        onAdd(newCat)
                        newCat = ""
                    },
                    enabled = newCat.isNotBlank()
                ) {
                    Text("Add")
                }
            }
        }
    }
}

@Composable
private fun AppLockSection(
    pinEnabled: Boolean,
    biometricEnabled: Boolean,
    onSavePin: (String, Boolean) -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onDisable: () -> Unit
) {
    var pinInput by remember { mutableStateOf("") }
    var useBiometric by remember(biometricEnabled) { mutableStateOf(biometricEnabled) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "7. Privacy App Lock (PIN & Biometric)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (pinEnabled) "PIN Lock is ACTIVE" else "Protect DayLens AI with a 4–8 digit PIN & fingerprint/face unlock.",
                style = MaterialTheme.typography.bodySmall,
                color = if (pinEnabled) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Allow Biometric Unlock", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = useBiometric,
                    onCheckedChange = {
                        useBiometric = it
                        if (pinEnabled) onToggleBiometric(it)
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it.filter { ch -> ch.isDigit() }.take(8) },
                    label = { Text(if (pinEnabled) "New PIN (4-8 digits)" else "Set PIN (4-8 digits)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        onSavePin(pinInput, useBiometric)
                        pinInput = ""
                    },
                    enabled = pinInput.length in 4..8
                ) {
                    Text(if (pinEnabled) "Update" else "Enable")
                }
            }
            if (pinEnabled) {
                TextButton(onClick = onDisable) {
                    Text("Disable App Lock")
                }
            }
        }
    }
}
