package com.reniyas.justonemore

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val reader = Executors.newSingleThreadExecutor()
    private lateinit var tracking: TrackingSettings
    private lateinit var usage: AppUsage
    private lateinit var style: ScreenStyle
    private lateinit var scroll: ScrollView
    private var settingsOpen = false
    private var week = false
    private var requestId = 0
    private var totals: Map<TrackedApp, AppTotal>? = null
    private var loadError = false
    private var askingForUsage = false
    private val backFromSettings by lazy { android.window.OnBackInvokedCallback { openSettings(false) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tracking = TrackingSettings(this)
        usage = AppUsage(this)
        style = ScreenStyle(this)
        settingsOpen = savedInstanceState?.getBoolean("settings") ?: false
        week = savedInstanceState?.getBoolean("week") ?: false
        askingForUsage = savedInstanceState?.getBoolean("requestingUsage") ?: false
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        configureSystemBars(night)
        if (settingsOpen) updateBackCallback(true)
        render()
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars(night: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(
                if (night) 0 else lightBars, lightBars
            )
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                if (night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    override fun onResume() {
        super.onResume()
        if (askingForUsage && usage.permitted()) tracking.setActive(true)
        askingForUsage = false
        if (usage.permitted()) UsageRefresh.schedule(this)
        render()
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("settings", settingsOpen)
        outState.putBoolean("week", week)
        outState.putBoolean("requestingUsage", askingForUsage)
        super.onSaveInstanceState(outState)
    }

    // Android 13 and later dispatch Back through updateBackCallback.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (settingsOpen) openSettings(false) else super.onBackPressed()
    }

    override fun onDestroy() {
        if (settingsOpen) updateBackCallback(false)
        reader.shutdownNow()
        super.onDestroy()
    }

    private fun refresh() {
        val revision = ++requestId
        val today = LocalDate.now()
        val from = if (week) today.minusDays(6) else today
        reader.execute {
            try {
                UsageRefresh.run(applicationContext)
                val result = StatsDatabase.get(applicationContext).totals(from, today)
                runOnUiThread {
                    if (!isDestroyed && revision == requestId) {
                        totals = result
                        loadError = false
                        if (!settingsOpen) render(keepScroll = true)
                    }
                }
            } catch (failure: android.database.SQLException) {
                android.util.Log.w("Dashboard", "Could not load activity", failure)
                runOnUiThread {
                    if (!isDestroyed && revision == requestId) {
                        loadError = true
                        if (!settingsOpen) render(keepScroll = true)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun render(keepScroll: Boolean = false) = with(style) {
        val previousScroll = if (keepScroll) scroll.scrollY else 0
        scroll = ScrollView(this@MainActivity).apply {
            isFillViewport = true
            setBackgroundColor(style.background)
            clipToPadding = false
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                } else {
                    view.setPadding(
                        insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                    )
                }
                insets
            }
        }
        val container = FrameLayout(this@MainActivity)
        val body = vertical().apply { setPadding(dp(22), dp(18), dp(22), dp(28)) }
        val width = minOf(dp(resources.configuration.screenWidthDp), dp(620))
        container.addView(body, FrameLayout.LayoutParams(width, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL))
        scroll.addView(container)
        setContentView(scroll)
        scroll.requestApplyInsets()
        if (previousScroll > 0) scroll.post { scroll.scrollTo(0, previousScroll) }

        val header = horizontal()
        val title = text(if (settingsOpen) "Settings" else getString(R.string.app_name), 26f, bold = true)
        title.isAccessibilityHeading = true
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val navigate = button(if (settingsOpen) "Done" else "Settings") { openSettings(!settingsOpen) }
        header.addView(navigate, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        add(body, header)

        if (settingsOpen) {
            settingsPanel(body)
            return@with
        }
        val tabs = horizontal()
        balanced(
            tabs,
            button("Today", checked = !week) { changeRange(false) },
            button("Last 7 days", checked = week) { changeRange(true) }
        )
        add(body, tabs, 18)

        if (loadError) {
            add(body, text("The activity report couldn’t load.", 16f, muted), 18)
            add(body, button("Try again") { refresh() }, 10)
            return@with
        }
        val today = LocalDate.now()
        Dashboard(style).show(
            body, if (week) today.minusDays(6) else today, today, totals.orEmpty(),
            totals != null, usage.permitted(), tracking.active, tracking.contentEnabled && serviceEnabled()
        )
        if (!usage.permitted()) {
            add(body, button("Set up tracking", filled = true) { openSettings(true) }, 14)
        }
    }

    private fun settingsPanel(body: LinearLayout) = with(style) {
        val usageAllowed = usage.permitted()
        add(body, text("Tracking", 21f, bold = true).apply { isAccessibilityHeading = true }, 22)
        add(body, text("Activity is saved on this phone. Open this app whenever you want to see it.", 16f, muted), 8)
        if (!usageAllowed) {
            add(body, text("Usage access measures how long selected apps are in the foreground.", 15f, muted), 16)
            add(body, button("Open Usage access", filled = true) {
                askingForUsage = true
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }, 10)
        }
        if (usageAllowed || tracking.active) {
            add(body, toggle("Track app activity", tracking.active) { tracking.setActive(it) }, 10)
        }

        divide(body, 18)
        add(body, text("Reels, Shorts and scrolls", 20f, bold = true).apply { isAccessibilityHeading = true }, 16)
        add(body, text(
            "Optional. With Accessibility access, Just One More reads screen structure and scroll events in selected supported apps. It saves counts and time totals. Counts are estimates.",
            15f, muted
        ), 8)
        if (serviceEnabled()) {
            add(body, toggle("Count items and scrolls", tracking.contentEnabled) { tracking.setContentEnabled(it) }, 10)
        } else {
            add(body, button("Allow in Accessibility settings") {
                tracking.setContentEnabled(true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }, 10)
        }

        divide(body, 18)
        add(body, text("Apps to track", 20f, bold = true).apply { isAccessibilityHeading = true }, 16)
        for (app in TrackedApp.entries) {
            add(body, toggle(app.title, tracking.isSelected(app)) { tracking.select(app, it) }, 5)
        }
    }

    private fun toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) =
        android.widget.Switch(this).apply {
            text = label
            textSize = 16f
            minHeight = style.dp(48)
            setTextColor(style.ink)
            setPadding(0, style.dp(8), 0, style.dp(8))
            isChecked = checked
            setOnCheckedChangeListener { _, enabled -> onChange(enabled); refresh() }
        }

    private fun serviceEnabled(): Boolean {
        val service = ComponentName(this, ContentTrackingService::class.java)
        val manager = getSystemService(AccessibilityManager::class.java)
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            val info = it.resolveInfo.serviceInfo
            ComponentName(info.packageName, info.name) == service
        }
    }

    private fun openSettings(open: Boolean) {
        updateBackCallback(open)
        settingsOpen = open
        render()
        if (!open) refresh()
    }

    private fun updateBackCallback(register: Boolean) {
        if (Build.VERSION.SDK_INT < 33) return
        if (register) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backFromSettings
            )
        } else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backFromSettings)
    }

    private fun changeRange(showWeek: Boolean) {
        if (week == showWeek) return
        week = showWeek
        totals = null
        loadError = false
        render()
        refresh()
    }

}
