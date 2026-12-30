package com.daylens.ai.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.daylens.ai.data.local.PlanItemDao
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.domain.model.PlanStatus

/**
 * Schedules timed reminders for PlanItemEntity rows via AlarmManager, safely checking
 * Android 12+ exact-alarm permission and gracefully falling back to setAndAllowWhileIdle.
 */
class ReminderScheduler(
    private val context: Context,
    private val planItemDao: PlanItemDao
) {

    fun scheduleForPlanItem(item: PlanItemEntity) {
        if (!item.reminderEnabled) {
            cancelForPlanItem(item.id)
            return
        }
        val status = PlanStatus.fromString(item.status)
        if (status != PlanStatus.PENDING && status != PlanStatus.SNOOZED) {
            cancelForPlanItem(item.id)
            return
        }

        val triggerAt = item.snoozedUntilMs ?: item.startTimeMs
        val now = System.currentTimeMillis()
        if (triggerAt < now - 60_000L) return

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildTriggerPendingIntent(item.id)

        val canUseExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        if (canUseExact) {
            runCatching {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt.coerceAtLeast(now + 1_500L),
                    pendingIntent
                )
            }.onFailure {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt.coerceAtLeast(now + 1_500L),
                    pendingIntent
                )
            }
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt.coerceAtLeast(now + 1_500L),
                pendingIntent
            )
        }
    }

    fun cancelForPlanItem(planId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(buildTriggerPendingIntent(planId))
    }

    suspend fun syncAllUpcomingReminders() {
        val now = System.currentTimeMillis()
        val upcoming = planItemDao.getUpcomingReminders(now - 30_000L)
        for (item in upcoming) {
            scheduleForPlanItem(item)
        }
    }

    private fun buildTriggerPendingIntent(planId: Long): PendingIntent {
        val intent = Intent(context, PlanReminderReceiver::class.java).apply {
            action = PlanReminderReceiver.ACTION_TRIGGER_PLAN_REMINDER
            putExtra(NotificationHelper.EXTRA_PLAN_ID, planId)
        }
        return PendingIntent.getBroadcast(
            context,
            (200_000 + (planId % 100_000)).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
