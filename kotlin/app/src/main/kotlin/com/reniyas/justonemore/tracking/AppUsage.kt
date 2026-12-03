package com.reniyas.justonemore

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.time.LocalDate
import java.time.ZoneId

internal data class UsageTotal(val milliseconds: Long = 0, val longest: Long = 0)

internal class AppUsage(context: Context) {
    private val appContext = context.applicationContext
    private val usage = appContext.getSystemService(UsageStatsManager::class.java)
    private val ops = appContext.getSystemService(AppOpsManager::class.java)

    fun permitted(): Boolean = ops.unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), appContext.packageName
    ) == AppOpsManager.MODE_ALLOWED

    fun summarize(
        days: List<LocalDate>,
        zone: ZoneId,
        now: Long,
        settings: TrackingSettings
    ): Map<LocalDate, Map<TrackedApp, UsageTotal>>? {
        if (!permitted() || days.isEmpty()) return null
        val start = days.first().atStartOfDay(zone).toInstant().toEpochMilli()
        val events = usage.queryEvents(start - 24 * 60 * 60 * 1000L, now) ?: return null
        val signals = sequence {
            val event = UsageEvents.Event()
            while (events.getNextEvent(event)) {
                val transition = when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> UsageTransition.ENTER
                    UsageEvents.Event.ACTIVITY_PAUSED -> UsageTransition.EXIT
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                    UsageEvents.Event.KEYGUARD_SHOWN -> UsageTransition.SCREEN_OFF
                    else -> continue
                }
                yield(UsageSignal(event.timeStamp, transition, TrackedApp.forPackage(event.packageName), event.className))
            }
        }
        val byApp = UsageTimeline.sessions(signals, now).groupBy { it.app }
        val windows = TrackedApp.entries.associateWith { settings.windows(it, now) }
        return days.associateWith { day ->
            val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val until = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            TrackedApp.entries.filter { app ->
                windows.getValue(app).any { it.start < until && it.end > from }
            }.associateWith { app ->
                val durations = byApp[app].orEmpty().flatMap { session ->
                    UsageTimeline.intersect(session, windows.getValue(app), from, until)
                }.map { it.end - it.start }
                UsageTotal(durations.sum(), durations.maxOrNull() ?: 0L)
            }
        }
    }

    fun isAppInForeground(
        app: TrackedApp,
        sinceMs: Long,
        now: Long = System.currentTimeMillis(),
        treatPauseAsExit: Boolean = true
    ): Boolean? {
        if (!permitted() || now <= 0L) return null
        val start = (sinceMs - 1_000L).coerceAtLeast(0L)
        val events = usage.queryEvents(start, now) ?: return null
        val event = UsageEvents.Event()
        var state: Boolean? = null
        var pausedAt = 0L
        while (events.getNextEvent(event)) {
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val pkg = event.packageName
                    if (pkg == app.packageName) {
                        state = true
                        pausedAt = 0L
                    } else if (pkg != null &&
                        pkg != appContext.packageName &&
                        pkg != "android" &&
                        pkg != "com.android.systemui"
                    ) {
                        state = false
                        pausedAt = 0L
                    }
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.KEYGUARD_SHOWN -> {
                    state = false
                    pausedAt = 0L
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    if (event.packageName == app.packageName) {
                        pausedAt = event.timeStamp
                    }
                }
            }
        }
        if (state != null) return state
        if (treatPauseAsExit && pausedAt > 0L && now - pausedAt >= 700L) return false
        return null
    }
}
