package com.reniyas.justonemore

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView

class WidgetSettingsActivity : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(WidgetTheme.APP.themedContext(base))
    }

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
            var scope = scopes.indexOfFirst { it.first == options.scope }.coerceAtLeast(0)
            val scopeLabel = if (kind == WidgetKind.PERSONAL) "Apps" else "Group"
            val scopePicker = menuButton(scopes[scope].second) { anchor ->
                choiceMenu(anchor, scopes.map { it.second }, scope) {
                    scope = it
                    (anchor as Button).text = scopes[scope].second
                }
            }.apply {
                this.id = android.view.View.generateViewId()
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
            }
            add(body, text(scopeLabel, 14f, muted).apply { labelFor = scopePicker.id }, 14)
            add(body, scopePicker, 6)
            var metric = metrics.indexOf(options.metric).coerceAtLeast(0)
            var week = options.week
            segments(body, "Metric", metrics.map { it.label }, metric) { metric = it }
            segments(body, "Period", listOf("Today", "Last 7 days"), if (week) 1 else 0) { week = it == 1 }
            var theme = options.theme
            segments(body, "Widget theme", WidgetTheme.entries.map { it.label }, theme.ordinal) {
                theme = WidgetTheme.entries[it]
            }
            add(body, button("Save widget", filled = true) {
                TrackingWidgets.save(this@WidgetSettingsActivity, id,
                    WidgetOptions(metrics[metric], week, scopes[scope].first, theme))
                if (kind == WidgetKind.GROUP) GroupSync.scheduleWidgetRefresh(this@WidgetSettingsActivity)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                finish()
            }, 18)
            setContentView(scroll)
        }
    }

    private fun ScreenStyle.segments(
        body: LinearLayout,
        label: String,
        choices: List<String>,
        selected: Int,
        choose: (Int) -> Unit
    ) {
        val row = horizontal().apply {
            background = rounded(panel, 10, edge)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val buttons = choices.map { title -> button(title) {} }
        fun select(index: Int) {
            buttons.forEachIndexed { position, view ->
                val active = position == index
                view.isSelected = active
                view.setTextColor(if (active) accent else muted)
                view.background = ripple(if (active) surface else panel, 7)
            }
        }
        buttons.forEachIndexed { index, view ->
            view.setOnClickListener {
                select(index)
                choose(index)
            }
            row.addView(view, LinearLayout.LayoutParams(0, -2, 1f))
        }
        select(selected)
        add(body, text(label, 14f, muted), 14)
        add(body, row, 6)
    }
}
