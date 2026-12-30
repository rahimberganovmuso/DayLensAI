package com.daylens.ai

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.daylens.ai.ui.analytics.AnalyticsScreen
import com.daylens.ai.ui.coach.CoachScreen
import com.daylens.ai.ui.coach.CoachViewModel
import com.daylens.ai.ui.reports.ReportsScreen
import com.daylens.ai.ui.security.AppLockGate
import com.daylens.ai.ui.security.BackupRestoreSettingsCard
import com.daylens.ai.ui.security.DriveSyncSettingsCard
import com.daylens.ai.ui.settings.SettingsScreen
import com.daylens.ai.ui.settings.SettingsViewModel
import com.daylens.ai.ui.theme.DayLensTheme
import com.daylens.ai.ui.today.TodayScreen
import com.daylens.ai.ui.today.TodayViewModel
import com.daylens.ai.workers.WorkScheduler
import kotlinx.coroutines.launch

enum class BottomTab(val route: String, val title: String, val icon: ImageVector) {
    TODAY("today", "Today", Icons.Default.Today),
    COACH("coach", "Coach", Icons.Default.Psychology),
    REPORTS("reports", "Reports", Icons.Default.Description),
    ANALYTICS("analytics", "Analytics", Icons.Default.Analytics),
    SETTINGS("settings", "Settings", Icons.Default.Settings)
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DayLensApp).container
        setContent {
            DayLensTheme {
                AppLockGate(
                    settingsRepository = container.settingsRepository,
                    secretStore = container.secretStore
                ) {
                    DayLensMainShell(container = container)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DayLensMainShell(container: AppContainer) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: BottomTab.TODAY.route
    val scope = rememberCoroutineScope()
    val isImeVisible = WindowInsets.isImeVisible

    val todayVm: TodayViewModel = viewModel(factory = TodayViewModel.factory(container))

    fun navigateTab(tab: BottomTab) {
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        bottomBar = {
            if (!isImeVisible) {
                NavigationBar {
                    BottomTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = { navigateTab(tab) },
                            icon = { Icon(tab.icon, contentDescription = tab.title) },
                            label = { Text(tab.title) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = BottomTab.TODAY.route,
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
        ) {
            composable(BottomTab.TODAY.route) {
                TodayScreen(
                    viewModel = todayVm,
                    onNavigateToSettings = { navigateTab(BottomTab.SETTINGS) },
                    onNavigateToCoach = { navigateTab(BottomTab.COACH) }
                )
            }
            composable(BottomTab.COACH.route) {
                val vm: CoachViewModel = viewModel(factory = CoachViewModel.factory(container))
                CoachScreen(
                    viewModel = vm,
                    onOpenScheduleOnTodayTab = { targetDate ->
                        todayVm.selectDate(targetDate)
                        navigateTab(BottomTab.TODAY)
                    },
                    onOpenAiSettings = {
                        navigateTab(BottomTab.SETTINGS)
                    }
                )
            }
            composable(BottomTab.REPORTS.route) {
                ReportsScreen(
                    reportEngine = container.reportEngine,
                    db = container.database,
                    onTriggerDriveSync = { record ->
                        scope.launch {
                            if (record != null) {
                                container.driveSyncManager.enqueueReportForSync(record)
                            }
                            container.driveSyncManager.processPendingQueue()
                            WorkScheduler.enqueueDriveSyncNow(container.appContext)
                        }
                    }
                )
            }
            composable(BottomTab.ANALYTICS.route) {
                AnalyticsScreen(
                    db = container.database,
                    settingsRepository = container.settingsRepository
                )
            }
            composable(BottomTab.SETTINGS.route) {
                val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(container))
                SettingsScreen(
                    viewModel = vm,
                    driveSectionSlot = {
                        DriveSyncSettingsCard(
                            authManager = container.driveAuthManager,
                            driveSyncManager = container.driveSyncManager,
                            settingsRepository = container.settingsRepository,
                            db = container.database,
                            onFeedback = { vm.setFeedback(it) }
                        )
                    },
                    backupSectionSlot = {
                        BackupRestoreSettingsCard(
                            backupManager = container.backupRestoreManager,
                            driveSyncManager = container.driveSyncManager,
                            onFeedback = { vm.setFeedback(it) }
                        )
                    }
                )
            }
        }
    }
}
