package com.daylens.ai.ui.security

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylens.ai.data.backup.BackupRestoreManager
import com.daylens.ai.data.drive.DriveAuthOutcome
import com.daylens.ai.data.drive.DrivePathBuilder
import com.daylens.ai.data.drive.DriveSyncManager
import com.daylens.ai.data.drive.GoogleDriveAuthManager
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.SettingsRepository
import com.daylens.ai.domain.model.AppSettings
import com.daylens.ai.domain.model.SyncStatus
import com.daylens.ai.security.KeystoreSecretStore
import com.daylens.ai.ui.theme.EmeraldPrimary
import com.daylens.ai.ui.theme.RoseDanger
import kotlinx.coroutines.launch
import java.time.LocalDate

private const val BACKGROUND_RELOCK_TIMEOUT_MS = 60_000L

/**
 * Full-screen Material 3 PIN + Biometric lock gate.
 * Locks on cold start whenever `pinLockEnabled && secretStore.hasPinConfigured()`, and automatically
 * re-locks after the app stays in the background for more than 60 seconds.
 */
@Composable
fun AppLockGate(
    settingsRepository: SettingsRepository,
    secretStore: KeystoreSecretStore,
    content: @Composable () -> Unit
) {
    val settings by settingsRepository.settingsFlow.collectAsStateWithLifecycle(initialValue = null)
    val loadedSettings = settings

    if (loadedSettings == null) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        return
    }

    val pinConfigured = secretStore.hasPinConfigured()
    val lockActive = loadedSettings.pinLockEnabled && pinConfigured

    var isUnlocked by remember { mutableStateOf(!lockActive) }
    var wasLockActive by remember { mutableStateOf(lockActive) }
    var lastBackgroundAtMs by remember { mutableLongStateOf(0L) }

    // Avoid abruptly locking out the user during the session in which they first enable PIN lock.
    LaunchedEffect(lockActive) {
        if (!wasLockActive && lockActive) {
            isUnlocked = true
        } else if (!lockActive) {
            isUnlocked = true
        }
        wasLockActive = lockActive
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, lockActive) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    lastBackgroundAtMs = System.currentTimeMillis()
                }
                Lifecycle.Event.ON_START -> {
                    if (lockActive && lastBackgroundAtMs > 0L) {
                        val elapsed = System.currentTimeMillis() - lastBackgroundAtMs
                        if (elapsed > BACKGROUND_RELOCK_TIMEOUT_MS) {
                            isUnlocked = false
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (!lockActive || isUnlocked) {
        content()
    } else {
        PinLockScreen(
            biometricEnabled = loadedSettings.biometricEnabled,
            onVerifyPin = { pin -> secretStore.verifyPin(pin) },
            onUnlocked = { isUnlocked = true }
        )
    }
}

@Composable
private fun PinLockScreen(
    biometricEnabled: Boolean,
    onVerifyPin: (String) -> Boolean,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val canUseBiometric = remember(context, biometricEnabled, activity) {
        biometricEnabled &&
            activity != null &&
            BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    var enteredPin by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun launchBiometricPrompt() {
        val hostActivity = activity ?: return
        val executor = ContextCompat.getMainExecutor(hostActivity)
        val prompt = BiometricPrompt(
            hostActivity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    errorMessage = null
                    onUnlocked()
                }

                override fun onAuthenticationFailed() {
                    errorMessage = "Biometric not recognized. Try again or enter your PIN."
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        errorMessage = errString.toString()
                    }
                }
            }
        )
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock DayLens AI")
            .setSubtitle("Verify your identity to access your private lifelog")
            .setNegativeButtonText("Use PIN")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            .build()
        prompt.authenticate(promptInfo)
    }

    LaunchedEffect(canUseBiometric) {
        if (canUseBiometric) {
            launchBiometricPrompt()
        }
    }

    fun submitPin() {
        if (enteredPin.length < 4) {
            errorMessage = "Enter at least 4 digits."
            return
        }
        if (onVerifyPin(enteredPin)) {
            enteredPin = ""
            errorMessage = null
            onUnlocked()
        } else {
            enteredPin = ""
            errorMessage = "Incorrect PIN. Please try again."
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "App Locked",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Text(
                    text = "DayLens AI Locked",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Enter your 4–8 digit PIN to unlock your private lifelog.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val indicatorCount = enteredPin.length.coerceAtLeast(4).coerceAtMost(8)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(indicatorCount) { index ->
                        val filled = index < enteredPin.length
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(
                                    if (filled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.background
                                )
                                .border(
                                    width = 2.dp,
                                    color = if (filled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    shape = CircleShape
                                )
                        )
                    }
                }

                Box(modifier = Modifier.height(24.dp), contentAlignment = Alignment.Center) {
                    errorMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = RoseDanger,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val digitRows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9")
                )
                digitRows.forEach { rowDigits ->
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        rowDigits.forEach { digit ->
                            KeypadDigitButton(
                                label = digit,
                                onClick = {
                                    if (enteredPin.length < 8) {
                                        enteredPin += digit
                                        errorMessage = null
                                    }
                                }
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canUseBiometric) {
                        FilledTonalIconButton(
                            onClick = { launchBiometricPrompt() },
                            modifier = Modifier.size(68.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fingerprint,
                                contentDescription = "Unlock with Biometric",
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.size(68.dp))
                    }

                    KeypadDigitButton(
                        label = "0",
                        onClick = {
                            if (enteredPin.length < 8) {
                                enteredPin += "0"
                                errorMessage = null
                            }
                        }
                    )

                    FilledTonalIconButton(
                        onClick = {
                            if (enteredPin.isNotEmpty()) {
                                enteredPin = enteredPin.dropLast(1)
                            }
                        },
                        enabled = enteredPin.isNotEmpty(),
                        modifier = Modifier.size(68.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Backspace,
                            contentDescription = "Backspace"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Button(
                    onClick = { submitPin() },
                    enabled = enteredPin.length >= 4,
                    modifier = Modifier.fillMaxWidth(0.75f)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Unlock")
                }
            }
        }
    }
}

@Composable
private fun KeypadDigitButton(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.size(68.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Settings card for connecting Google Drive (`drive.file` scope), toggling auto-sync,
 * inspecting the offline retry queue, triggering manual sync, and disconnecting.
 */
@Composable
fun DriveSyncSettingsCard(
    authManager: GoogleDriveAuthManager,
    driveSyncManager: DriveSyncManager,
    settingsRepository: SettingsRepository,
    db: DayLensDatabase,
    onFeedback: (String) -> Unit
) {
    val settings by settingsRepository.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())
    val queueItems by db.syncQueueDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var isBusy by remember { mutableStateOf(false) }

    val pendingCount = queueItems.count { it.status == SyncStatus.PENDING.name }
    val failedCount = queueItems.count { it.status == SyncStatus.FAILED.name }
    val lastQueueError = queueItems.firstOrNull { !it.lastError.isNullOrBlank() }?.lastError
    val isConnected = settings.driveConnectedEmail.isNotBlank()

    val consentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        if (activityResult.resultCode != Activity.RESULT_OK && activityResult.data == null) {
            onFeedback("Google Drive authorization canceled.")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            isBusy = true
            try {
                authManager.handleAuthorizationIntent(activityResult.data)
                    .onSuccess { account ->
                        onFeedback("Google Drive connected: $account (drive.file scope).")
                    }
                    .onFailure { err ->
                        onFeedback("Google Drive sign-in failed: ${err.message ?: "Unknown error"}")
                    }
            } finally {
                isBusy = false
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "6. Google Drive Sync (drive.file)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isConnected) EmeraldPrimary.copy(alpha = 0.12f)
                else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (isConnected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = if (isConnected) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isConnected) "Connected: ${settings.driveConnectedEmail}"
                            else "Not connected",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isConnected) EmeraldPrimary else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Queue: $pendingCount pending · $failedCount failed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Text(
                text = "Uses least-privilege drive.file scope. Syncs non-private reports to " +
                    "DayLensAI/Reports/YYYY/{Daily,Weekly,Monthly,Yearly} and backups to DayLensAI/Backups/.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!lastQueueError.isNullOrBlank()) {
                Text(
                    text = "Last sync error: $lastQueueError",
                    style = MaterialTheme.typography.labelSmall,
                    color = RoseDanger
                )
            }

            if (isConnected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-sync reports & backups", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Uploads automatically via WorkManager when online",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.driveAutoSyncEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                settingsRepository.updateDriveAccount(settings.driveConnectedEmail, enabled)
                            }
                        }
                    )
                }

                HorizontalDivider()

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                isBusy = true
                                try {
                                    val synced = driveSyncManager.processPendingQueue()
                                    val remaining = db.syncQueueDao().getPendingItems().size
                                    onFeedback(
                                        when {
                                            synced > 0 && remaining == 0 ->
                                                "Synced $synced file(s) to Google Drive."
                                            synced > 0 ->
                                                "Synced $synced file(s); $remaining item(s) still queued."
                                            remaining == 0 ->
                                                "Google Drive queue is up to date."
                                            else ->
                                                "$remaining item(s) remain pending/failed. Check connection or reconnect."
                                        }
                                    )
                                } catch (e: Exception) {
                                    onFeedback("Sync failed: ${e.message ?: "Unknown error"}")
                                } finally {
                                    isBusy = false
                                }
                            }
                        },
                        enabled = !isBusy
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Now")
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isBusy = true
                                try {
                                    authManager.disconnect()
                                    onFeedback("Google Drive disconnected.")
                                } finally {
                                    isBusy = false
                                }
                            }
                        },
                        enabled = !isBusy
                    ) {
                        Text("Disconnect")
                    }
                }
            } else {
                Button(
                    onClick = {
                        scope.launch {
                            isBusy = true
                            try {
                                when (val outcome = authManager.beginAuthorization()) {
                                    is DriveAuthOutcome.Authorized -> {
                                        onFeedback("Google Drive connected: ${outcome.accountEmail}.")
                                    }
                                    is DriveAuthOutcome.NeedsResolution -> {
                                        val req = IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                                        consentLauncher.launch(req)
                                    }
                                    is DriveAuthOutcome.Error -> {
                                        onFeedback("Google Drive connect failed: ${outcome.message}")
                                    }
                                }
                            } finally {
                                isBusy = false
                            }
                        }
                    },
                    enabled = !isBusy
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Connect Google Drive")
                }
            }
        }
    }
}

/**
 * Settings card for full schema-versioned JSON backup/restore via Storage Access Framework
 * and direct backup queuing to `DayLensAI/Backups/` on Google Drive.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupRestoreSettingsCard(
    backupManager: BackupRestoreManager,
    driveSyncManager: DriveSyncManager,
    onFeedback: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var isBusy by remember { mutableStateOf(false) }

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            try {
                backupManager.exportToUri(uri)
                    .onSuccess { count ->
                        onFeedback("Exported JSON backup ($count records; secrets excluded).")
                    }
                    .onFailure { err ->
                        onFeedback("Backup export failed: ${err.message ?: "Unknown error"}")
                    }
            } finally {
                isBusy = false
            }
        }
    }

    val importDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            try {
                backupManager.importFromUri(uri)
                    .onSuccess { count ->
                        onFeedback("Restored/imported $count records from JSON backup.")
                    }
                    .onFailure { err ->
                        onFeedback("Backup import failed: ${err.message ?: "Invalid JSON archive"}")
                    }
            } finally {
                isBusy = false
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "8. JSON Backup & Restore",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }

            Text(
                text = "Exports all logs, plans, usage, health, chat, and report records as a schema-versioned " +
                    "JSON archive (excludes API keys, OAuth tokens, and PIN hashes). Also imports external lifelog JSON items.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        exportDocLauncher.launch(DrivePathBuilder.backupRemoteFileName(LocalDate.now()))
                    },
                    enabled = !isBusy
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export JSON Backup")
                }

                OutlinedButton(
                    onClick = {
                        importDocLauncher.launch(arrayOf("application/json", "text/plain"))
                    },
                    enabled = !isBusy
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Restore / Import JSON")
                }
            }

            TextButton(
                onClick = {
                    scope.launch {
                        isBusy = true
                        try {
                            val backupFile = backupManager.writeBackupToFile(LocalDate.now())
                            driveSyncManager.enqueueBackupFileForSync(backupFile)
                            val synced = driveSyncManager.processPendingQueue()
                            if (synced > 0) {
                                onFeedback("Backed up ${backupFile.name} to Google Drive (DayLensAI/Backups/).")
                            } else {
                                onFeedback("Saved ${backupFile.name} locally & queued for DayLensAI/Backups/.")
                            }
                        } catch (e: Exception) {
                            onFeedback("Drive backup failed: ${e.message ?: "Unknown error"}")
                        } finally {
                            isBusy = false
                        }
                    }
                },
                enabled = !isBusy
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Backup JSON to Google Drive (DayLensAI/Backups/)")
            }
        }
    }
}

private fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return null
}
