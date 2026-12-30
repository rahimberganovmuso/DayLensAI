package com.daylens.ai.notifications

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.daylens.ai.DayLensApp
import com.daylens.ai.domain.model.PlanStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PlanReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val planId = intent?.getLongExtra(NotificationHelper.EXTRA_PLAN_ID, -1L) ?: -1L
        if (planId <= 0L) return

        val pendingResult = goAsync()
        val app = context.applicationContext as? DayLensApp
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val item = app?.container?.database?.planItemDao()?.getById(planId)
                if (item != null) {
                    val st = PlanStatus.fromString(item.status)
                    if (st == PlanStatus.PENDING || st == PlanStatus.SNOOZED) {
                        NotificationHelper.showPlanReminderNotification(context, item)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_TRIGGER_PLAN_REMINDER = "com.daylens.ai.ACTION_TRIGGER_PLAN_REMINDER"
    }
}

class PlanActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? DayLensApp ?: return
        val container = app.container
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    Intent.ACTION_BOOT_COMPLETED,
                    AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                        container.reminderScheduler.syncAllUpcomingReminders()
                    }
                    ACTION_MARK_DONE -> {
                        val planId = intent.getLongExtra(NotificationHelper.EXTRA_PLAN_ID, -1L)
                        if (planId > 0L) {
                            container.dayTrackingRepository.updatePlanStatus(planId, PlanStatus.DONE)
                            container.reminderScheduler.cancelForPlanItem(planId)
                            NotificationHelper.cancelPlanNotification(context, planId)
                        }
                    }
                    ACTION_SNOOZE_30M -> {
                        val planId = intent.getLongExtra(NotificationHelper.EXTRA_PLAN_ID, -1L)
                        if (planId > 0L) {
                            container.dayTrackingRepository.updatePlanStatus(
                                itemId = planId,
                                newStatus = PlanStatus.SNOOZED,
                                snoozeMinutes = 30
                            )
                            container.database.planItemDao().getById(planId)?.let {
                                container.reminderScheduler.scheduleForPlanItem(it)
                            }
                            NotificationHelper.cancelPlanNotification(context, planId)
                        }
                    }
                    ACTION_SKIP_WITH_REASON -> {
                        val planId = intent.getLongExtra(NotificationHelper.EXTRA_PLAN_ID, -1L)
                        if (planId > 0L) {
                            val remoteBundle = RemoteInput.getResultsFromIntent(intent)
                            val reason = remoteBundle
                                ?.getCharSequence(NotificationHelper.KEY_SKIP_REASON_INPUT)
                                ?.toString()
                                ?.trim()
                                .takeUnless { it.isNullOrBlank() }
                                ?: "Skipped via reminder"

                            container.dayTrackingRepository.updatePlanStatus(
                                itemId = planId,
                                newStatus = PlanStatus.SKIPPED,
                                skipReason = reason
                            )
                            container.reminderScheduler.cancelForPlanItem(planId)
                            NotificationHelper.cancelPlanNotification(context, planId)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_MARK_DONE = "com.daylens.ai.ACTION_MARK_DONE"
        const val ACTION_SNOOZE_30M = "com.daylens.ai.ACTION_SNOOZE_30M"
        const val ACTION_SKIP_WITH_REASON = "com.daylens.ai.ACTION_SKIP_WITH_REASON"
    }
}
