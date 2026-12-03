package com.reniyas.justonemore

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.text.NumberFormat

internal object DailySummary {
    const val CHANNEL = "daily_summary"
    const val NOTIFICATION_ID = 5900
    private fun prefs(context: Context) = context.getSharedPreferences("daily_summary", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", true)
    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled).apply()
        if (!enabled) context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        DailySummarySchedule.schedule(context, replace = true)
    }

    fun sent(context: Context, day: LocalDate) =
        prefs(context).getString("sent_day", null)?.let { it >= day.toString() } ?: false

    fun nextDelivery(now: ZonedDateTime, todaySent: Boolean): ZonedDateTime {
        val today = now.toLocalDate().atTime(LocalTime.of(23, 0)).atZone(now.zone)
        return if (todaySent) today.plusDays(1) else if (now.isBefore(today)) today else now
    }

    fun lines(totals: Map<TrackedApp, AppTotal>): List<String> {
        val numbers = NumberFormat.getIntegerInstance()
        return totals.entries.filter { it.value.usage.milliseconds > 0 || it.value.content.seen > 0 || it.value.content.likes > 0 }
            .sortedWith(compareByDescending<Map.Entry<TrackedApp, AppTotal>> { it.value.usage.milliseconds }
                .thenByDescending { it.value.content.seen })
            .take(3).map { (app, total) ->
                val details = mutableListOf<String>()
                if (app.counter != null && total.content.seen > 0) {
                    val unit = when (app.counter) {
                        Counter.REELS -> "Reels viewed"
                        Counter.SHORTS -> "Shorts viewed"
                        else -> "feed scrolls"
                    }
                    details += "${numbers.format(total.content.seen)} $unit"
                }
                if (total.content.likes > 0) details += "${numbers.format(total.content.likes)} ${if (app == TrackedApp.REDDIT) "upvotes" else "likes"}"
                if (total.usage.milliseconds > 0) {
                    val minutes = total.usage.milliseconds / 60_000
                    details += if (minutes == 0L) "under 1 min" else if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
                }
                "${app.title}: ${details.joinToString(" · ")}"
            }
    }

    @Synchronized
    fun deliver(context: Context, day: LocalDate): Boolean {
        if (!enabled(context) || sent(context, day) || !CapNotifier.hasPermission(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Daily summary", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Your top recorded activity at 11 PM local time."
            setSound(null, null)
            enableVibration(false)
        })
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val totals = StatsDatabase.get(context).totals(day, day)
        val details = lines(totals)
        val body = details.joinToString("\n").ifEmpty { "No activity recorded. Open the app to check your tracking permissions." }
        val intent = PendingIntent.getActivity(context, NOTIFICATION_ID,
            Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(NOTIFICATION_ID, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_tally)
            .setContentTitle("Your activity · $day")
            .setContentText(details.firstOrNull() ?: "No activity recorded today")
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build())
        // Mark only after posting; the stable ID also prevents duplicate cards after a crash.
        return prefs(context).edit().putString("sent_day", day.toString()).commit()
    }
}
