package com.reniyas.justonemore

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner

class WidgetSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val manager = AppWidgetManager.getInstance(this)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val provider = manager.getAppWidgetInfo(id)?.provider
        val kind = WidgetKind.entries.firstOrNull { provider?.className == it.provider.name && provider.packageName == packageName }
        if (kind == null) {
            finish()
            return
        }

        val options = TrackingWidgets.options(this, id)
        val metrics = if (BuildConfig.FEED_TRACKING) GroupMetric.entries else listOf(GroupMetric.TIME)
        val scopes: List<Pair<String?, String>> = when (kind) {
            WidgetKind.PERSONAL -> listOf(null to "All apps") + TrackedApp.entries.map { it.name to it.title }
            WidgetKind.GROUP -> listOf(null to "Selected group") + GroupSync.cachedGroups(this).map { it.id to it.name }
        }
        val style = ScreenStyle(this)
        with(style) {
            window.setStatusBarColor(background)
            window.setNavigationBarColor(background)
            val body = vertical().apply {
                setBackgroundColor(style.background)
                setPadding(dp(16), dp(20), dp(16), dp(20))
            }
            val scroll = ScrollView(this@WidgetSettingsActivity).apply {
                isFillViewport = true
                setBackgroundColor(style.background)
                addView(body)
                setOnApplyWindowInsetsListener { view, insets ->
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    }
                    insets
                }
            }
            add(body, text(if (kind == WidgetKind.PERSONAL) "Personal activity widget" else "Group leaderboard widget",
                22f, bold = true).apply { isAccessibilityHeading = true })
            val scope = picker(body, if (kind == WidgetKind.PERSONAL) "Apps" else "Group",
                scopes.map { it.second }, scopes.indexOfFirst { it.first == options.scope })
            val metric = picker(body, "Metric", metrics.map { it.label }, metrics.indexOf(options.metric))
            val period = picker(body, "Period", listOf("Today", "Last 7 days"), if (options.week) 1 else 0)
            add(body, button("Save widget", filled = true) {
                TrackingWidgets.save(this@WidgetSettingsActivity, id,
                    WidgetOptions(metrics[metric.selectedItemPosition], period.selectedItemPosition == 1,
                        scopes[scope.selectedItemPosition].first))
                if (kind == WidgetKind.GROUP) GroupSync.scheduleWidgetRefresh(this@WidgetSettingsActivity)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                finish()
            }, 18)
            setContentView(scroll)
        }
    }

    private fun ScreenStyle.picker(body: LinearLayout, label: String, choices: List<String>, selected: Int): Spinner {
        val picker = Spinner(context).apply {
            id = android.view.View.generateViewId()
            minimumHeight = dp(48)
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, choices).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(selected.coerceAtLeast(0))
        }
        add(body, text(label, 14f, muted).apply { labelFor = picker.id }, 14)
        add(body, picker, 4)
        return picker
    }
}
