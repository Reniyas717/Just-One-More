package com.reniyas.justonemore

import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.NumberFormat
import java.time.LocalDate

internal class Dashboard(private val style: ScreenStyle) {
    private val featured = listOf(TrackedApp.X, TrackedApp.YOUTUBE, TrackedApp.INSTAGRAM, TrackedApp.FACEBOOK)
    private val reports = featured + TrackedApp.REDDIT
    private val numbers = NumberFormat.getIntegerInstance()

    fun show(
        body: LinearLayout,
        totals: Map<TrackedApp, AppTotal>?,
        hasUsageAccess: Boolean,
        tracking: Boolean,
        contentAvailable: Boolean,
        showCaps: Boolean = true,
        open: (TrackedApp) -> Unit
    ) = with(style) {
        val settings = TrackingSettings(context)
        val today = LocalDate.now()
        val report = totals.orEmpty()
        val totalTime = report.values.sumOf { it.usage.milliseconds }
        val summary = vertical().apply {
            background = rounded(panel, 20, edge)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val activeApps = report.values.count { it.usage.milliseconds > 0 }
        val title = if (activeApps > 1) "Time across $activeApps apps" else "Recorded app time"
        add(summary, text(title, 15f, panelMuted))
        add(summary, text(if (totals == null) "—" else duration(totalTime), 40f, panelInk, mono = true), 6)
        if (totalTime > 0L) {
            val chart = vertical()
            add(summary, chart)
            addShare(chart, report)
        }
        add(body, summary, 20)

        val message = when {
            !hasUsageAccess -> "Grant Usage access to see time in selected apps."
            totals == null -> "Loading activity…"
            !tracking -> "Tracking is paused."
            totalTime == 0L -> "Open a tracked app to start your report."
            else -> null
        }
        if (message != null) add(body, text(message, 15f, muted), 12)

        add(body, text("By app", 22f, bold = true).heading(), 22)
        val other = (report.keys - reports.toSet()).filter { report[it] != AppTotal() }
            .sortedByDescending { report[it]?.usage?.milliseconds ?: 0 }
        for (app in reports + other) {
            val total = report[app] ?: AppTotal()
            val policy = if (showCaps) settings.capPolicy(app, today) else CapPolicy()
            add(body, appRow(app, total, contentAvailable, policy) { open(app) }.apply {
                if (app == TrackedApp.INSTAGRAM) tag = TutorialTarget.INSTAGRAM
            })
            divide(body)
        }
    }

    fun showApp(
        body: LinearLayout,
        app: TrackedApp,
        total: AppTotal?,
        days: List<DayUsage>?,
        contentAvailable: Boolean,
        likesAvailable: Boolean,
        onEditCaps: (() -> Unit)? = null
    ) = with(style) {
        val counter = app.counter
        val value = total ?: AppTotal()
        val hasCounts = counter != null && (contentAvailable || value.content != ContentTotal())
        val group = vertical().apply {
            background = rounded(surface, 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val metrics = horizontal()
        val time = if (total == null) "—" else duration(value.usage.milliseconds)
        if (hasCounts) {
            metrics.addView(
                statistic(counter.itemsLabel, if (total == null) "—" else numbers.format(value.content.seen)),
                LinearLayout.LayoutParams(0, -2, 1f)
            )
        }
        val timePanel = statistic("App time", time, inverted = true).apply {
            background = rounded(panel, 12, edge)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        metrics.addView(timePanel, LinearLayout.LayoutParams(0, -2, 1f).apply {
            if (hasCounts) marginStart = dp(10)
        })
        add(group, metrics)
        add(body, group, 20)
        if (total == null) return@with

        if (hasCounts) {
            if (!counter.isVideo) {
                add(body, text("A burst of scrolling counts once.", 15f, muted), 14)
            } else {
                addMetric(body, "Stayed 3+ sec", numbers.format(value.content.stayed))
                addMetric(body, "${counter.surfaceLabel} viewer time", duration(value.content.milliseconds))
            }
        } else if (counter != null) {
            val explanation = if (BuildConfig.FEED_TRACKING) "Enable activity counts in Settings."
            else "This edition tracks app time. Feed counts are available in the full edition."
            add(body, text(explanation, 15f, muted), 14)
        }
        if (app == TrackedApp.REDDIT && (BuildConfig.FEED_TRACKING || value.content.posts > 0)) {
            addMetric(body, "Posts seen", numbers.format(value.content.posts))
        }
        if (counter != null && (BuildConfig.FEED_TRACKING || value.content.likes > 0)) {
            val label = if (app == TrackedApp.REDDIT) "Upvotes added" else "Likes added"
            addMetric(body, label, numbers.format(value.content.likes))
            if (!likesAvailable) add(body, text("Enable Count likes and upvotes in Settings to record new reactions.", 14f, muted), 6)
        }
        if (value.usage.longest > 0) {
            addMetric(body, "Longest session", duration(value.usage.longest))
        }
        if (onEditCaps != null) {
            addLimitsSection(body, app, value, contentAvailable, onEditCaps)
        }

        add(body, text("App time by day", 22f, bold = true).heading().apply { tag = TutorialTarget.DAILY_CHART }, 26)
        add(body, text("Last 7 days • Tap any bar for details", 14f, muted), 4)
        if (days == null) {
            add(body, text("Loading daily totals…", 15f, muted), 12)
        } else if (days.any { it.milliseconds != null || it.seen > 0L || it.posts > 0L }) {
            val chartDays = days.map { d ->
                if (app == TrackedApp.REDDIT && d.posts > 0L) d.copy(seen = d.posts) else d
            }
            val unit = if (contentAvailable || chartDays.any { it.seen > 0L }) app.capItemUnit() else null
            add(body, WeekChart(style, chartDays, unit), 12)
            if (days.any { it.milliseconds == null }) {
                add(body, text("Blank days have no recorded time.", 13f, muted), 4)
            }
        } else {
            add(body, text("Daily totals appear here after tracking starts.", 15f, muted), 12)
        }
    }

    private fun addShare(summary: LinearLayout, report: Map<TrackedApp, AppTotal>): Unit = with(style) {
        val apps = orderedShareApps(report)
        val amounts = apps.map { report.getValue(it).usage.milliseconds }
        val settings = TrackingSettings(context)
        val colors = apps.map(settings::chartColor)
        val selected = text("Tap a segment to see app time", 14f, panelMuted)
        val strip = ShareStrip(style, amounts, colors) { index ->
            selected.text = "${apps[index].title}  ${duration(amounts[index])}"
        }
        add(summary, strip, 13)
        add(summary, selected, 8)
        val legend = vertical().apply { visibility = View.GONE }
        val expand = button("Apps and colors") {
            legend.visibility = if (legend.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        add(summary, expand.apply { tag = TutorialTarget.APP_COLORS }, 8)
        add(summary, legend)
        apps.forEachIndexed { index, app ->
            val row = horizontal().apply { minimumHeight = dp(48) }
            row.addView(View(context).apply { background = rounded(colors[index], 3) },
                LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(8) })
            row.addView(text(app.title, 14f, panelInk), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(duration(amounts[index]), 14f, panelMuted))
            row.contentDescription = "${app.title}, ${duration(amounts[index])}. Change chart color"
            row.isFocusable = true
            row.setOnClickListener {
                android.app.AlertDialog.Builder(context).setTitle("${app.title} color")
                    .setItems(TrackingSettings.colorNames.toTypedArray()) { _, choice ->
                        settings.setChartColor(app, TrackingSettings.chartColors[choice])
                        summary.removeAllViews()
                        addShare(summary, report)
                    }.show()
            }
            add(legend, row)
        }
    }

    private fun addLimitsSection(
        body: LinearLayout,
        app: TrackedApp,
        value: AppTotal,
        contentAvailable: Boolean,
        onEditCaps: () -> Unit
    ) = with(style) {
        val settings = TrackingSettings(context)
        val today = LocalDate.now()
        val policy = settings.capPolicy(app, today)
        add(body, text("Daily limits", 22f, bold = true).heading(), 26)
        if (!policy.hasAnyLimit) {
            add(body, text("No daily limit set for ${app.title}.", 15f, muted), 6)
        } else {
            val unit = app.capItemUnit()
            if (policy.itemLimit > 0L && unit != null) {
                val extra = if (policy.itemBonusToday > 0L) " (+${numbers.format(policy.itemBonusToday)} today)" else ""
                val used = numbers.format(app.capItemCount(value.content))
                val limit = numbers.format(policy.itemLimit)
                addMetric(body, "$unit limit", "$limit / day$extra ($used in range)")
            }
            if (policy.timeLimitMinutes > 0L) {
                val extra = if (policy.timeBonusMinutesToday > 0L) " (+${policy.timeBonusMinutesToday}m today)" else ""
                addMetric(body, "Time limit", "${AppCaps.formatMinutes(policy.timeLimitMinutes)} / day$extra")
            }
            if (app.hasSurfaceOnlyOption() && policy.itemLimit > 0L && BuildConfig.FEED_TRACKING) {
                val behavior = if (policy.scope == CapBlockScope.SURFACE_ONLY) {
                    app.surfaceOnlySummary()
                } else {
                    "Block whole ${app.title}"
                }
                addMetric(body, "When limit reached", behavior)
            }
            if (policy.unlockedToday) {
                add(body, text("Unlocked for the rest of today.", 14f, muted), 6)
            }
            if (!BuildConfig.FEED_TRACKING) {
                add(body, text("This edition sends limit notifications on refresh. Automatic blocking and item caps require the Full edition.", 14f, muted), 6)
            } else if (!contentAvailable) {
                add(body, text("Allow Accessibility access in Settings to enforce limits inside ${app.title}.", 14f, muted), 6)
            }
        }
        add(body, button(if (policy.hasAnyLimit) "Edit daily limits" else "Set daily limits") { onEditCaps() }
            .apply { tag = TutorialTarget.LIMITS }, 10)
    }

    private fun appRow(
        app: TrackedApp,
        result: AppTotal,
        contentAvailable: Boolean,
        policy: CapPolicy = CapPolicy(),
        action: () -> Unit
    ) =
        with(style) {
            horizontal().apply {
                minimumHeight = dp(64)
                setPadding(dp(4), dp(10), dp(2), dp(10))
                background = ripple(Color.TRANSPARENT, 12)
                isFocusable = true
                isScreenReaderFocusable = true
                setOnClickListener { action() }
                app.iconResource?.let { addView(icon(it, 22).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
                }) }
                val info = vertical()
                add(info, text(app.reportTitle, 17f, bold = true))
                val subtitle = rowSubtitle(app, result, contentAvailable, policy)
                if (subtitle != null) {
                    add(info, text(subtitle, 13f, muted), 3)
                }
                addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                addView(text(duration(result.usage.milliseconds), 14f, mono = true))
                addView(icon(R.drawable.ic_chevron_right, 19, muted).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
                })
            }
        }

    private fun rowSubtitle(
        app: TrackedApp,
        result: AppTotal,
        contentAvailable: Boolean,
        policy: CapPolicy
    ): String? {
        val counter = app.counter
        val showCount = counter != null && (contentAvailable || result.content != ContentTotal())
        val itemCap = policy.effectiveItemLimit(app)
        val timeCap = policy.effectiveTimeLimitMillis()
        if (policy.unlockedToday && policy.hasAnyLimit) {
            val base = if (showCount) "${counter.itemsLabel}  ${numbers.format(result.content.seen)}" else ""
            return if (base.isNotEmpty()) "$base • Unlocked today" else "Unlocked today"
        }
        if (showCount) {
            val baseCount = when {
                itemCap != null && app.capItemCount(result.content) == result.content.seen ->
                    "${counter.itemsLabel}  ${numbers.format(result.content.seen)} / ${numbers.format(itemCap)}"
                itemCap != null ->
                    "${counter.itemsLabel}  ${numbers.format(result.content.seen)} • ${app.capItemUnit()} ${numbers.format(app.capItemCount(result.content))}/${numbers.format(itemCap)}"
                else -> "${counter.itemsLabel}  ${numbers.format(result.content.seen)}"
            }
            val withLikes = if (result.content.likes > 0L) "$baseCount • Likes ${numbers.format(result.content.likes)}" else baseCount
            return if (timeCap != null) "$withLikes • Limit ${AppCaps.formatMinutes(timeCap / 60_000L)}" else withLikes
        }
        return timeCap?.let { "Limit ${AppCaps.formatMinutes(it / 60_000L)} / day" }
    }

    private fun statistic(label: String, value: String, inverted: Boolean = false) = with(style) {
        vertical().apply {
            add(this, text(label, 14f, if (inverted) panelMuted else muted))
            add(this, text(value, if (inverted) 23f else 36f, if (inverted) panelAccent else ink, mono = true), 6)
        }
    }

    private fun addMetric(body: LinearLayout, label: String, value: String) = with(style) {
        val row = horizontal().apply { minimumHeight = dp(44) }
        row.addView(text(label, 15f, muted), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text(value, 15f, mono = true))
        add(body, row)
        divide(body)
    }

    private fun TextView.heading() = apply { isAccessibilityHeading = true }
}

internal fun orderedShareApps(report: Map<TrackedApp, AppTotal>): List<TrackedApp> =
    TrackedApp.entries
        .filter { (report[it]?.usage?.milliseconds ?: 0L) > 0 }
        .sortedByDescending { report.getValue(it).usage.milliseconds }

internal val TrackedApp.reportTitle: String
    get() = when (this) {
        TrackedApp.INSTAGRAM -> "Instagram Reels"
        TrackedApp.YOUTUBE -> "YouTube Shorts"
        else -> title
    }

internal val TrackedApp.iconResource: Int?
    get() = when (this) {
        TrackedApp.REDDIT -> R.drawable.ic_reddit
        TrackedApp.X -> R.drawable.ic_x
        TrackedApp.YOUTUBE -> R.drawable.ic_youtubeshorts
        TrackedApp.INSTAGRAM -> R.drawable.ic_instagram
        TrackedApp.SNAPCHAT -> R.drawable.ic_snapchat
        TrackedApp.TIKTOK -> R.drawable.ic_tiktok
        TrackedApp.FACEBOOK -> R.drawable.ic_facebook
        TrackedApp.THREADS -> R.drawable.ic_threads
    }
