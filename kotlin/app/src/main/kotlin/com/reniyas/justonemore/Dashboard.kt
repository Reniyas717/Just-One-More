package com.reniyas.justonemore

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal class Dashboard(private val style: ScreenStyle) {
    fun show(
        body: LinearLayout,
        from: LocalDate,
        today: LocalDate,
        totals: Map<TrackedApp, AppTotal>,
        ready: Boolean,
        hasUsageAccess: Boolean,
        tracking: Boolean,
        contentAvailable: Boolean
    ) = with(style) {
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        val period = if (from == today) today.format(formatter)
        else "${from.format(formatter)} – ${today.format(formatter)}"
        val totalTime = totals.values.sumOf { it.usage.milliseconds }
        val longest = totals.values.maxOfOrNull { it.usage.longest } ?: 0L
        val summary = vertical().apply {
            background = rounded(surface, 16, edge)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        add(summary, text("App time", 20f, bold = true).heading())
        add(summary, text(period, 14f, muted), 7)
        add(summary, text(if (ready) duration(totalTime) else "—", 42f, bold = true), 14)
        if (longest > 0) add(summary, text("Longest session · ${duration(longest)}", 14f, muted), 10)
        add(body, summary, 18)

        val message = when {
            !hasUsageAccess -> "Turn on Usage access in Settings to measure time in apps."
            !ready -> "Loading activity…"
            !tracking -> "Tracking is paused. Your saved activity is still here."
            totalTime == 0L && totals.values.none { it.content.seen > 0 } ->
                "Use a tracked app, then come back to see your activity."
            else -> null
        }
        if (message != null) add(body, text(message, 15f, muted), 16)

        val rows = totals.entries.filter { (_, total) ->
            total.usage.milliseconds > 0 || total.content != ContentTotal()
        }.sortedByDescending { it.value.usage.milliseconds }

        if (rows.isEmpty()) return@with
        add(body, text("By app", 22f, bold = true).heading(), 26)
        for ((app, total) in rows) {
            divide(body, 12)
            val row = horizontal()
            val name = text(app.title, 17f, bold = true).heading()
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            val time = text(duration(total.usage.milliseconds), 17f).apply { gravity = Gravity.END }
            row.addView(time, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
            add(body, row, 14)
            val counter = app.counter ?: continue
            if (!contentAvailable && total.content == ContentTotal()) continue
            val content = total.content
            val number = NumberFormat.getIntegerInstance()
            add(body, text("${counter.itemsLabel} · ${number.format(content.seen)}", 15f, muted), 9)
            if (counter != Counter.FEED) {
                add(body, text("Stayed 3+ sec · ${number.format(content.stayed)}", 15f, muted), 6)
                if (content.milliseconds > 0) {
                    add(body, text("${counter.surfaceLabel} time · ${duration(content.milliseconds)}", 15f, muted), 6)
                }
            }
        }
    }

    private fun duration(milliseconds: Long): String {
        val seconds = milliseconds / 1_000
        val minutes = seconds / 60
        return when {
            minutes >= 60 -> "${minutes / 60}h ${minutes % 60}m"
            minutes > 0 -> "${minutes}m ${seconds % 60}s"
            else -> "${seconds}s"
        }
    }

    private fun View.heading(): android.widget.TextView =
        (this as android.widget.TextView).apply { isAccessibilityHeading = true }
}
