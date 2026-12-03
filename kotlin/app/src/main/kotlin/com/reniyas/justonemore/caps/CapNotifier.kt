package com.reniyas.justonemore

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.text.NumberFormat
import java.time.LocalDate

internal object CapNotifier {
    private const val WARNING_CHANNEL = "cap_warnings"
    private const val REACHED_CHANNEL = "cap_reached"
    private const val PAUSED_CHANNEL = "service_paused"
    private const val PAUSED_NOTIFICATION_ID = 4900
    const val EXTRA_APP = "cap_app"

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(WARNING_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    WARNING_CHANNEL,
                    "Limit heads-up",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when an app approaches its daily limit."
                }
            )
        }
        if (manager.getNotificationChannel(REACHED_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    REACHED_CHANNEL,
                    "Limit reached",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifies when a daily app or Reels/Shorts limit is reached."
                }
            )
        }
        if (manager.getNotificationChannel(PAUSED_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    PAUSED_CHANNEL,
                    "Payment pause reminder",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Provides a shortcut to re-enable activity counts after a payment."
                }
            )
        }
    }

    fun notifyPausedForPayment(context: Context) {
        if (!hasPermission(context)) return
        ensureChannels(context)
        val settingsPending = PendingIntent.getActivity(
            context,
            PAUSED_NOTIFICATION_ID,
            accessibilitySettingsIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, PAUSED_CHANNEL)
            .setSmallIcon(R.drawable.ic_tally)
            .setContentTitle("Activity counts paused for payment")
            .setContentText("Tap to turn Just One More back on in Accessibility settings.")
            .setContentIntent(settingsPending)
            .addAction(Notification.Action.Builder(null, "Re-enable", settingsPending).build())
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(PAUSED_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission may have been revoked between check and post.
        }
    }

    fun cancelPausedForPayment(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(PAUSED_NOTIFICATION_ID)
    }

    fun notifyIfNeeded(
        context: Context,
        settings: TrackingSettings,
        app: TrackedApp,
        evaluation: CapEvaluation,
        today: LocalDate
    ) {
        if (!hasPermission(context)) return
        ensureChannels(context)
        evaluation.itemProgress?.let { progress ->
            maybePost(context, settings, app, progress, today)
        }
        evaluation.timeProgress?.let { progress ->
            maybePost(context, settings, app, progress, today)
        }
    }

    fun notifyUsageCaps(context: Context, totals: Map<TrackedApp, AppTotal>?, today: LocalDate) {
        if (totals.isNullOrEmpty() || !hasPermission(context)) return
        val settings = TrackingSettings(context)
        for ((app, total) in totals) {
            val policy = settings.capPolicy(app, today)
            if (!policy.hasAnyLimit) continue
            val usedItems = app.capItemCount(total.content)
            val evaluation = AppCaps.evaluate(app, policy, usedItems, total.usage.milliseconds, onSurface = false)
            notifyIfNeeded(context, settings, app, evaluation, today)
        }
    }

    fun cancel(context: Context, app: TrackedApp, kind: CapKind? = null) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (kind != null) {
            manager.cancel(notificationId(app, kind))
        } else {
            CapKind.entries.forEach { manager.cancel(notificationId(app, it)) }
        }
    }

    private fun maybePost(
        context: Context,
        settings: TrackingSettings,
        app: TrackedApp,
        progress: CapProgress,
        today: LocalDate
    ) {
        val tier = when {
            progress.reached -> "100"
            progress.nearLimit -> "80"
            else -> return
        }
        val stamp = "$today:$tier:${progress.limit}"
        if (settings.wasCapEventNotified(app, progress.kind, stamp)) return
        settings.markCapEventNotified(app, progress.kind, stamp)

        val numbers = NumberFormat.getIntegerInstance()
        val unit = app.capItemUnit()
        val (title, body) = when (progress.kind) {
            CapKind.ITEMS -> {
                val label = unit ?: "scrolls"
                val usedText = numbers.format(progress.used)
                val limitText = numbers.format(progress.limit)
                if (progress.reached) {
                    "${app.title} $label limit reached" to "$usedText of $limitText $label today."
                } else {
                    val left = (progress.limit - progress.used).coerceAtLeast(1L)
                    "${app.title}: ${numbers.format(left)} $label left" to "$usedText of $limitText $label used today."
                }
            }
            CapKind.TIME -> {
                val limitMinutes = progress.limit / 60_000L
                val usedText = formatDurationShort(progress.used)
                val limitText = AppCaps.formatMinutes(limitMinutes)
                if (progress.reached) {
                    "${app.title} time limit reached" to "$usedText of $limitText used today."
                } else {
                    "${app.title} nearing daily limit" to "$usedText of $limitText used today."
                }
            }
        }

        val id = notificationId(app, progress.kind)
        val openIntent = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_APP, app.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = Notification.Builder(context, if (progress.reached) REACHED_CHANNEL else WARNING_CHANNEL)
            .setSmallIcon(R.drawable.ic_tally)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setAutoCancel(true)

        if (progress.reached) {
            val extendLabel = when (progress.kind) {
                CapKind.ITEMS -> "+${AppCaps.ITEM_EXTENSION_STEP} ${unit ?: "scrolls"}"
                CapKind.TIME -> "+${AppCaps.TIME_EXTENSION_MINUTES} min"
            }
            val extendIntent = PendingIntent.getBroadcast(
                context,
                id * 10 + 1,
                Intent(context, CapActionReceiver::class.java)
                    .setAction(CapActionReceiver.ACTION_EXTEND)
                    .putExtra(CapActionReceiver.EXTRA_APP, app.name)
                    .putExtra(CapActionReceiver.EXTRA_KIND, progress.kind.name),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, extendLabel, extendIntent).build())
        }

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(id, builder.build())
        } catch (_: SecurityException) {
            // Permission may have been revoked between check and post.
        }
    }

    private fun notificationId(app: TrackedApp, kind: CapKind): Int =
        4000 + app.ordinal * 2 + kind.ordinal

    private fun formatDurationShort(milliseconds: Long): String {
        val totalSeconds = milliseconds / 1000L
        val minutes = totalSeconds / 60L
        val hours = minutes / 60L
        return when {
            hours > 0L -> "${hours}h ${minutes % 60L}m"
            minutes > 0L -> "${minutes}m"
            else -> "${totalSeconds}s"
        }
    }
}
