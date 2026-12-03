package com.reniyas.justonemore

internal enum class UsageTransition { ENTER, EXIT, SCREEN_OFF }

internal data class UsageSignal(
    val at: Long,
    val transition: UsageTransition,
    val app: TrackedApp? = null,
    val activity: String? = null
)

internal data class UsageSession(val app: TrackedApp, val start: Long, val end: Long)

internal object UsageTimeline {
    fun sessions(signals: Sequence<UsageSignal>, end: Long): List<UsageSession> = buildList {
        var app: TrackedApp? = null
        var start = 0L
        var activity: String? = null
        fun finish(at: Long) {
            val current = app ?: return
            if (at > start) add(UsageSession(current, start, at))
            app = null
            activity = null
        }

        for (signal in signals) {
            if (signal.at > end) break
            when (signal.transition) {
                UsageTransition.ENTER -> {
                    if (signal.app != app) {
                        finish(signal.at)
                        app = signal.app
                        start = signal.at
                    }
                    activity = signal.activity
                }
                UsageTransition.EXIT -> if (signal.app == app &&
                    (signal.activity == null || activity == null || signal.activity == activity)
                ) finish(signal.at)
                UsageTransition.SCREEN_OFF -> finish(signal.at)
            }
        }
        finish(end)
    }

    fun intersect(
        session: UsageSession,
        windows: List<TrackingWindow>,
        from: Long,
        until: Long
    ): List<UsageSession> = buildList {
        val clipped = windows.mapNotNull { window ->
            val start = maxOf(session.start, window.start, from)
            val end = minOf(session.end, window.end, until)
            if (start < end) UsageSession(session.app, start, end) else null
        }.sortedBy { it.start }
        for (interval in clipped) {
            val previous = lastOrNull()
            if (previous != null && interval.start <= previous.end) {
                set(lastIndex, previous.copy(end = maxOf(previous.end, interval.end)))
            } else add(interval)
        }
    }
}
