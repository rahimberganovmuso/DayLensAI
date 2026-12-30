package com.daylens.ai.ui.reports

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daylens.ai.data.drive.DrivePathBuilder
import com.daylens.ai.data.local.DayLensDatabase
import com.daylens.ai.data.local.ReportRecordEntity
import com.daylens.ai.domain.model.ReportPeriodType
import com.daylens.ai.domain.model.SyncStatus
import com.daylens.ai.domain.report.HierarchicalReportEngine
import com.daylens.ai.ui.theme.AmberWarn
import com.daylens.ai.ui.theme.EmeraldPrimary
import com.daylens.ai.ui.theme.IndigoAccent
import com.daylens.ai.ui.theme.RoseDanger
import com.daylens.ai.ui.theme.SkyInfo
import com.daylens.ai.ui.theme.scoreColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

private enum class ViewerMode(val label: String) {
    PDF("PDF"),
    MARKDOWN("Markdown")
}

private enum class ShareFormat(val label: String, val mimeType: String) {
    PDF("Share PDF", "application/pdf"),
    MARKDOWN("Share Markdown", "text/markdown"),
    JSON("Share JSON", "application/json")
}

@Composable
fun ReportsScreen(
    reportEngine: HierarchicalReportEngine,
    db: DayLensDatabase,
    onTriggerDriveSync: (ReportRecordEntity?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedType by remember { mutableStateOf(ReportPeriodType.DAILY) }
    var periodOffset by remember { mutableIntStateOf(0) } // 0 = current, -1 = previous, etc.
    var isGenerating by remember { mutableStateOf(false) }
    var isRetryingAi by remember { mutableStateOf(false) }
    var viewingReport by remember { mutableStateOf<ReportRecordEntity?>(null) }

    val reportsForType by remember(selectedType) {
        db.reportRecordDao().observeByType(selectedType.name)
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val allReports by remember {
        db.reportRecordDao().observeAll()
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val pendingAiCount = remember(allReports) { allReports.count { it.aiNarrativePending } }

    val targetLabel = remember(selectedType, periodOffset) {
        val today = LocalDate.now()
        when (selectedType) {
            ReportPeriodType.DAILY -> DrivePathBuilder.periodKeyForDaily(today.plusDays(periodOffset.toLong()))
            ReportPeriodType.WEEKLY -> DrivePathBuilder.periodKeyForIsoWeek(today.plusWeeks(periodOffset.toLong()))
            ReportPeriodType.MONTHLY -> DrivePathBuilder.periodKeyForMonthly(YearMonth.now().plusMonths(periodOffset.toLong()))
            ReportPeriodType.YEARLY -> DrivePathBuilder.periodKeyForYearly(today.year + periodOffset)
        }
    }

    fun generateSelectedPeriod() {
        if (isGenerating) return
        isGenerating = true
        scope.launch {
            val today = LocalDate.now()
            val result = runCatching {
                when (selectedType) {
                    ReportPeriodType.DAILY -> reportEngine.generateDailyReport(today.plusDays(periodOffset.toLong()))
                    ReportPeriodType.WEEKLY -> reportEngine.generateWeeklyReport(today.plusWeeks(periodOffset.toLong()))
                    ReportPeriodType.MONTHLY -> reportEngine.generateMonthlyReport(YearMonth.now().plusMonths(periodOffset.toLong()))
                    ReportPeriodType.YEARLY -> reportEngine.generateYearlyReport(today.year + periodOffset)
                }
            }
            isGenerating = false
            result.onSuccess { record ->
                val note = if (record.aiNarrativePending) " (AI pending — offline fallback saved)" else ""
                snackbarHostState.showSnackbar("Saved ${record.periodKey} · Score ${record.totalScore}/100$note")
            }.onFailure { err ->
                snackbarHostState.showSnackbar("Report error: ${err.message ?: "unknown error"}")
            }
        }
    }

    fun retryPendingAi() {
        if (isRetryingAi || pendingAiCount == 0) return
        isRetryingAi = true
        scope.launch {
            val result = runCatching { reportEngine.regeneratePendingNarratives() }
            isRetryingAi = false
            result.onSuccess { updated ->
                if (updated > 0) {
                    snackbarHostState.showSnackbar("Updated $updated report(s) with AI narrative")
                } else {
                    snackbarHostState.showSnackbar("AI still unavailable — deterministic reports retained")
                }
            }.onFailure { err ->
                snackbarHostState.showSnackbar("Retry failed: ${err.message ?: "unknown error"}")
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Reports",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Hierarchical Daily → Weekly → Monthly → Yearly",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            onTriggerDriveSync(null)
                            scope.launch { snackbarHostState.showSnackbar("Drive sync triggered") }
                        }
                    ) {
                        Icon(
                            Icons.Default.Sync,
                            contentDescription = "Sync Drive",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Drive")
                    }
                }
            }

            // Period type segmented switcher
            item {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ReportPeriodType.entries.forEachIndexed { index, type ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = ReportPeriodType.entries.size
                            ),
                            onClick = {
                                selectedType = type
                                periodOffset = 0
                            },
                            selected = selectedType == type
                        ) {
                            Text(
                                text = type.displayLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Generator control card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { periodOffset-- }) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "Previous period")
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = targetLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (periodOffset == 0) "Current ${selectedType.displayLabel}" else "${selectedType.displayLabel} ($periodOffset)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { if (periodOffset < 0) periodOffset++ },
                                enabled = periodOffset < 0
                            ) {
                                Icon(Icons.Default.ChevronRight, contentDescription = "Next period")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { generateSelectedPeriod() },
                                enabled = !isGenerating,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (isGenerating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Generating...")
                                } else {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (periodOffset == 0) "Generate / Update Current" else "Generate / Update $targetLabel",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (pendingAiCount > 0) {
                            OutlinedButton(
                                onClick = { retryPendingAi() },
                                enabled = !isRetryingAi,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isRetryingAi) {
                                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Retrying pending AI narratives...")
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = AmberWarn)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry Pending AI ($pendingAiCount)", color = AmberWarn)
                                }
                            }
                        }
                    }
                }
            }

            // Section label
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${selectedType.displayLabel} History",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${reportsForType.size} saved",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (reportsForType.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "No ${selectedType.displayLabel.lowercase()} reports yet",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Tap Generate / Update above to build a full .pdf, .md, and .json report locally.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(reportsForType, key = { it.id }) { report ->
                    ReportHistoryCard(
                        report = report,
                        onView = { viewingReport = report },
                        onSync = {
                            onTriggerDriveSync(report)
                            scope.launch { snackbarHostState.showSnackbar("Queued ${report.periodKey} for Drive sync") }
                        },
                        onShare = { format ->
                            val msg = shareReportFile(context, report, format)
                            if (msg != null) {
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        }
                    )
                }
            }
        }
    }

    viewingReport?.let { activeReport ->
        ReportViewerDialog(
            report = activeReport,
            onDismiss = { viewingReport = null },
            onSync = {
                onTriggerDriveSync(activeReport)
                scope.launch { snackbarHostState.showSnackbar("Queued ${activeReport.periodKey} for Drive sync") }
            },
            onShare = { format ->
                val msg = shareReportFile(context, activeReport, format)
                if (msg != null) {
                    scope.launch { snackbarHostState.showSnackbar(msg) }
                }
            },
            onCopied = {
                scope.launch { snackbarHostState.showSnackbar("Markdown copied to clipboard") }
            }
        )
    }
}

@Composable
private fun ReportHistoryCard(
    report: ReportRecordEntity,
    onView: () -> Unit,
    onSync: () -> Unit,
    onShare: (ShareFormat) -> Unit
) {
    var shareMenuExpanded by remember { mutableStateOf(false) }
    val scoreCol = scoreColor(report.totalScore)
    val syncStatus = SyncStatus.fromString(report.syncStatus)

    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onView,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Score circle
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(scoreCol.copy(alpha = 0.14f))
                        .border(2.dp, scoreCol, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${report.totalScore}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = scoreCol
                    )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = report.periodKey,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        DeltaChip(report.scoreDelta)
                    }
                    Text(
                        text = if (report.startDate == report.endDate) report.startDate else "${report.startDate} – ${report.endDate}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                SyncStatusBadge(syncStatus)
            }

            if (report.aiNarrative.isNotBlank()) {
                Text(
                    text = report.aiNarrative,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (report.aiNarrativePending) {
                        Surface(
                            color = AmberWarn.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(12.dp), tint = AmberWarn)
                                Text("AI Pending", style = MaterialTheme.typography.labelSmall, color = AmberWarn, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    if (!report.lastSyncError.isNullOrBlank() && syncStatus == SyncStatus.FAILED) {
                        Text(
                            text = report.lastSyncError.take(28),
                            style = MaterialTheme.typography.labelSmall,
                            color = RoseDanger,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onView, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("View")
                    }
                    if (syncStatus != SyncStatus.SKIPPED_PRIVATE) {
                        IconButton(onClick = onSync, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.CloudUpload, contentDescription = "Sync to Drive", modifier = Modifier.size(18.dp), tint = SkyInfo)
                        }
                    }
                    Box {
                        IconButton(onClick = { shareMenuExpanded = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Share, contentDescription = "Share report", modifier = Modifier.size(18.dp))
                        }
                        ShareDropdownMenu(
                            expanded = shareMenuExpanded,
                            onDismiss = { shareMenuExpanded = false },
                            onSelect = { format ->
                                shareMenuExpanded = false
                                onShare(format)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeltaChip(delta: Int) {
    val (bg, fg, label) = when {
        delta > 0 -> Triple(EmeraldPrimary.copy(alpha = 0.14f), EmeraldPrimary, "+$delta")
        delta < 0 -> Triple(RoseDanger.copy(alpha = 0.14f), RoseDanger, "$delta")
        else -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, "±0")
    }
    Surface(color = bg, shape = RoundedCornerShape(6.dp)) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg
        )
    }
}

@Composable
private fun SyncStatusBadge(status: SyncStatus) {
    val (bg, fg, icon, text) = when (status) {
        SyncStatus.SYNCED -> Quad(EmeraldPrimary.copy(alpha = 0.14f), EmeraldPrimary, Icons.Default.CloudDone, "SYNCED")
        SyncStatus.PENDING -> Quad(AmberWarn.copy(alpha = 0.14f), AmberWarn, Icons.Default.Schedule, "PENDING")
        SyncStatus.FAILED -> Quad(RoseDanger.copy(alpha = 0.14f), RoseDanger, Icons.Default.CloudOff, "FAILED")
        SyncStatus.SKIPPED_PRIVATE -> Quad(IndigoAccent.copy(alpha = 0.14f), IndigoAccent, Icons.Default.Lock, "PRIVATE")
    }
    Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(12.dp), tint = fg)
            Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = fg)
        }
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
private fun ShareDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onSelect: (ShareFormat) -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(ShareFormat.PDF.label) },
            leadingIcon = { Icon(Icons.Default.PictureAsPdf, contentDescription = null, tint = RoseDanger) },
            onClick = { onSelect(ShareFormat.PDF) }
        )
        DropdownMenuItem(
            text = { Text(ShareFormat.MARKDOWN.label) },
            leadingIcon = { Icon(Icons.Default.Description, contentDescription = null, tint = SkyInfo) },
            onClick = { onSelect(ShareFormat.MARKDOWN) }
        )
        DropdownMenuItem(
            text = { Text(ShareFormat.JSON.label) },
            leadingIcon = { Icon(Icons.Default.Code, contentDescription = null, tint = EmeraldPrimary) },
            onClick = { onSelect(ShareFormat.JSON) }
        )
    }
}

@Composable
private fun ReportViewerDialog(
    report: ReportRecordEntity,
    onDismiss: () -> Unit,
    onSync: () -> Unit,
    onShare: (ShareFormat) -> Unit,
    onCopied: () -> Unit
) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(ViewerMode.PDF) }
    var shareMenuOpen by remember { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Default.Close, contentDescription = "Close viewer")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${report.periodType} · ${report.periodKey}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Score ${report.totalScore}/100",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scoreColor(report.totalScore)
                                )
                            }
                            if (SyncStatus.fromString(report.syncStatus) != SyncStatus.SKIPPED_PRIVATE) {
                                IconButton(onClick = onSync) {
                                    Icon(Icons.Default.CloudUpload, contentDescription = "Sync Drive", tint = SkyInfo)
                                }
                            }
                            Box {
                                IconButton(onClick = { shareMenuOpen = true }) {
                                    Icon(Icons.Default.Share, contentDescription = "Share")
                                }
                                ShareDropdownMenu(
                                    expanded = shareMenuOpen,
                                    onDismiss = { shareMenuOpen = false },
                                    onSelect = {
                                        shareMenuOpen = false
                                        onShare(it)
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                                ViewerMode.entries.forEachIndexed { idx, m ->
                                    SegmentedButton(
                                        shape = SegmentedButtonDefaults.itemShape(idx, ViewerMode.entries.size),
                                        selected = mode == m,
                                        onClick = { mode = m }
                                    ) {
                                        Text(m.label)
                                    }
                                }
                            }

                            if (mode == ViewerMode.PDF) {
                                OutlinedButton(
                                    onClick = { zoomScale = if (zoomScale < 1.3f) 1.55f else 1f },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        if (zoomScale < 1.3f) Icons.Default.ZoomIn else Icons.Default.ZoomOut,
                                        contentDescription = "Toggle zoom",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("${(zoomScale * 100).roundToInt()}%")
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                when (mode) {
                    ViewerMode.PDF -> PdfRendererPagesView(
                        pdfPath = report.pdfPath,
                        zoomScale = zoomScale,
                        modifier = Modifier.weight(1f)
                    )
                    ViewerMode.MARKDOWN -> MarkdownContentView(
                        markdownPath = report.markdownPath,
                        modifier = Modifier.weight(1f),
                        onCopy = { text ->
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("DayLens Report", text))
                            onCopied()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfRendererPagesView(
    pdfPath: String,
    zoomScale: Float,
    modifier: Modifier = Modifier
) {
    var pages by remember(pdfPath) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var errorMsg by remember(pdfPath) { mutableStateOf<String?>(null) }
    var isLoading by remember(pdfPath) { mutableStateOf(true) }

    LaunchedEffect(pdfPath) {
        isLoading = true
        errorMsg = null
        val loaded = withContext(Dispatchers.IO) {
            renderPdfBitmaps(pdfPath)
        }
        loaded.onSuccess {
            pages = it
        }.onFailure {
            errorMsg = it.message ?: "Unable to render PDF"
        }
        isLoading = false
    }

    DisposableEffect(pdfPath) {
        onDispose {
            val snapshot = pages
            pages = emptyList()
            snapshot.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
    ) {
        when {
            isLoading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator()
                    Text("Rendering PDF pages...", style = MaterialTheme.typography.bodySmall)
                }
            }
            errorMsg != null -> {
                Text(
                    text = errorMsg ?: "PDF error",
                    color = RoseDanger,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            }
            pages.isEmpty() -> {
                Text(
                    text = "PDF has no pages.",
                    modifier = Modifier.align(Alignment.Center)
                )
            }
            else -> {
                val hScroll = rememberScrollState()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (zoomScale > 1.05f) Modifier.horizontalScroll(hScroll) else Modifier),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(pages) { index, bitmap ->
                        val ratio = if (bitmap.height > 0) bitmap.width.toFloat() / bitmap.height.toFloat() else (595f / 842f)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = if (zoomScale > 1.05f) {
                                Modifier.width((360 * zoomScale).dp)
                            } else {
                                Modifier.fillMaxWidth()
                            }
                        ) {
                            Surface(
                                shadowElevation = 4.dp,
                                shape = RoundedCornerShape(6.dp),
                                color = Color.White,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(ratio)
                            ) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = "PDF page ${index + 1}",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Text(
                                text = "Page ${index + 1} / ${pages.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownContentView(
    markdownPath: String,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit
) {
    var content by remember(markdownPath) { mutableStateOf("") }
    var isLoading by remember(markdownPath) { mutableStateOf(true) }

    LaunchedEffect(markdownPath) {
        isLoading = true
        content = withContext(Dispatchers.IO) {
            val file = File(markdownPath)
            if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrElse { "Error reading Markdown: ${it.message}" }
            else "Markdown file not found at $markdownPath"
        }
        isLoading = false
    }

    Box(modifier = modifier.fillMaxWidth()) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = File(markdownPath).name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { onCopy(content) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy")
                    }
                }
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = content,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun renderPdfBitmaps(pdfPath: String): Result<List<Bitmap>> = runCatching {
    val file = File(pdfPath)
    require(file.exists() && file.length() > 0L) { "PDF file not found" }

    val bitmaps = mutableListOf<Bitmap>()
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            val maxPages = renderer.pageCount.coerceAtMost(24)
            for (i in 0 until maxPages) {
                renderer.openPage(i).use { page ->
                    val targetWidth = 1190 // ~2x A4 595pt width for crisp readability
                    val scale = targetWidth.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                    val targetHeight = (page.height * scale).roundToInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(AndroidColor.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmaps += bitmap
                }
            }
        }
    }
    bitmaps
}

private fun shareReportFile(context: Context, report: ReportRecordEntity, format: ShareFormat): String? {
    val path = when (format) {
        ShareFormat.PDF -> report.pdfPath
        ShareFormat.MARKDOWN -> report.markdownPath
        ShareFormat.JSON -> report.jsonPath
    }
    val file = File(path)
    if (!file.exists()) {
        return "File missing — regenerate ${report.periodKey} first"
    }
    return runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "DayLens AI ${report.periodType} Report (${report.periodKey})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share ${file.name}")
        context.startActivity(chooser)
        null
    }.getOrElse { err ->
        "Share failed: ${err.message ?: "unknown error"}"
    }
}
