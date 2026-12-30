package com.daylens.ai.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.daylens.ai.MainActivity
import com.daylens.ai.R
import com.daylens.ai.data.collector.PermissionsHelper
import com.daylens.ai.data.local.PlanItemEntity
import com.daylens.ai.util.Formatters

object NotificationHelper {

    const val CHANNEL_REMINDERS = "daylens_task_reminders"
    const val CHANNEL_NUDGES = "daylens_proactive_nudges"
    const val CHANNEL_REPORTS = "daylens_reports"

    const val KEY_SKIP_REASON_INPUT = "key_skip_reason_input"
    const val EXTRA_PLAN_ID = "extra_plan_id"
    const val EXTRA_OPEN_SKIP_PLAN_ID = "extra_open_skip_plan_id"

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val remindersChannel = NotificationChannel(
            CHANNEL_REMINDERS,
            "Planned Task Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Timed alerts for planned tasks with Done, Snooze 30m, and Skip actions"
        }

        val nudgesChannel = NotificationChannel(
            CHANNEL_NUDGES,
            "Coaching & Discipline Nudges",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Proactive alerts for distracting screen limits, late-night usage, and evening steps"
        }

        val reportsChannel = NotificationChannel(
            CHANNEL_REPORTS,
            "Automated Reports & Sync",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Daily, Weekly, Monthly, and Yearly report completion notifications"
        }

        nm.createNotificationChannels(listOf(remindersChannel, nudgesChannel, reportsChannel))
    }

    fun showPlanReminderNotification(context: Context, item: PlanItemEntity) {
        if (!PermissionsHelper.hasNotificationPermission(context)) return
        ensureChannels(context)

        val notifId = reminderNotificationId(item.id)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 1. Done action
        val doneIntent = Intent(context, PlanActionReceiver::class.java).apply {
            action = PlanActionReceiver.ACTION_MARK_DONE
            putExtra(EXTRA_PLAN_ID, item.id)
        }
        val donePending = PendingIntent.getBroadcast(
            context,
            notifId + 1,
            doneIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 2. Snooze 30m action
        val snoozeIntent = Intent(context, PlanActionReceiver::class.java).apply {
            action = PlanActionReceiver.ACTION_SNOOZE_30M
            putExtra(EXTRA_PLAN_ID, item.id)
        }
        val snoozePending = PendingIntent.getBroadcast(
            context,
            notifId + 2,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 3. Skip action with quick reason chips + inline note saved to Room DB
        val remoteInput = RemoteInput.Builder(KEY_SKIP_REASON_INPUT)
            .setLabel("Reason for skipping...")
            .setChoices(
                arrayOf(
                    "Overbooked",
                    "Low energy",
                    "Urgent task",
                    "Distracted"
                )
            )
            .build()

        val skipIntent = Intent(context, PlanActionReceiver::class.java).apply {
            action = PlanActionReceiver.ACTION_SKIP_WITH_REASON
            putExtra(EXTRA_PLAN_ID, item.id)
        }
        // RemoteInput requires FLAG_MUTABLE so Android system can populate the Bundle
        val skipPending = PendingIntent.getBroadcast(
            context,
            notifId + 3,
            skipIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val skipAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_media_next,
            "Skip",
            skipPending
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .build()

        val window = "${Formatters.formatEpochTime(item.startTimeMs)}–${Formatters.formatEpochTime(item.endTimeMs)}"
        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Task Time: ${item.title}")
            .setContentText("$window · ${item.category} (${item.priority})")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPending)
            .addAction(android.R.drawable.checkbox_on_background, "Done", donePending)
            .addAction(android.R.drawable.ic_popup_reminder, "Snooze 30m", snoozePending)
            .addAction(skipAction)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notifId, notification)
        }
    }

    fun showProactiveNudge(context: Context, nudgeId: Int, title: String, message: String) {
        if (!PermissionsHelper.hasNotificationPermission(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            context,
            nudgeId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_NUDGES)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(contentPending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(nudgeId, notif)
        }
    }

    fun showReportGeneratedNotification(context: Context, title: String, subtitle: String) {
        if (!PermissionsHelper.hasNotificationPermission(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            context,
            88_001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_REPORTS)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setAutoCancel(true)
            .setContentIntent(contentPending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(88_001, notif)
        }
    }

    fun cancelPlanNotification(context: Context, planId: Long) {
        NotificationManagerCompat.from(context).cancel(reminderNotificationId(planId))
    }

    fun reminderNotificationId(planId: Long): Int = (10_000 + (planId % 70_000) * 10).toInt()
}
