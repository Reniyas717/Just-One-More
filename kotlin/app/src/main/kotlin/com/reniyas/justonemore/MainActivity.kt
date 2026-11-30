package com.reniyas.justonemore

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val reader = Executors.newSingleThreadExecutor()
    private lateinit var tracking: TrackingSettings
    private lateinit var usage: AppUsage
    private lateinit var style: ScreenStyle
    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var intro: TallyIntro
    private var brandIcon: ImageView? = null
    private var introPending = false
    private var foreground = false
    private var settingsOpen = false
    private var detail: TrackedApp? = null
    private var week = false
    private var requestId = 0
    private var totals: Map<TrackedApp, AppTotal>? = null
    private var daily: List<DayUsage>? = null
    private var reportDate = LocalDate.now()
    private var loadError = false
    private var askingForUsage = false
    private val hasBackDestination get() = settingsOpen || detail != null
    private val backToActivity by lazy { android.window.OnBackInvokedCallback { showHome() } }

    override fun attachBaseContext(base: Context) {
        val mode = when (TrackingSettings(base).theme) {
            AppTheme.SYSTEM -> null
            AppTheme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            AppTheme.DARK -> Configuration.UI_MODE_NIGHT_YES
        }
        val context = if (mode == null) base else {
            base.createConfigurationContext(Configuration().apply {
                uiMode = (base.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            })
        }
        super.attachBaseContext(context)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tracking = TrackingSettings(this)
        usage = AppUsage(this)
        style = ScreenStyle(this)
        settingsOpen = savedInstanceState?.getBoolean("settings") ?: false
        detail = TrackedApp.entries.firstOrNull { it.name == savedInstanceState?.getString("detail") }
        week = savedInstanceState?.getBoolean("week") ?: false
        askingForUsage = savedInstanceState?.getBoolean("requestingUsage") ?: false
        configureSystemBars()
        root = FrameLayout(this)
        intro = TallyIntro(style, root)
        introPending = savedInstanceState == null
        if (introPending) intro.prepareSound()
        setContentView(root)
        if (hasBackDestination) updateBackCallback(true)
        render()
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            val light = if (style.dark) 0 else
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or light
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (askingForUsage && usage.permitted()) tracking.setActive(true)
        askingForUsage = false
        if (usage.permitted()) UsageRefresh.schedule(this)
        render(keepScroll = true)
        refresh()
        if (introPending) {
            introPending = false
            root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    root.viewTreeObserver.removeOnPreDrawListener(this)
                    val target = brandIcon ?: return true
                    if (foreground) {
                        intro.play(target) { brandIcon?.alpha = 1f }
                        if (intro.running) target.alpha = 0f
                    }
                    return true
                }
            })
        }
    }

    override fun onPause() {
        foreground = false
        intro.cancel()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("settings", settingsOpen)
        outState.putString("detail", detail?.name)
        outState.putBoolean("week", week)
        outState.putBoolean("requestingUsage", askingForUsage)
        super.onSaveInstanceState(outState)
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (hasBackDestination) showHome() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (hasBackDestination) updateBackCallback(false)
        reader.shutdownNow()
        super.onDestroy()
    }

    private fun refresh() {
        val revision = ++requestId
        val today = LocalDate.now()
        val from = if (week) today.minusDays(6) else today
        val app = detail
        reader.execute {
            try {
                UsageRefresh.run(applicationContext)
                val db = StatsDatabase.get(applicationContext)
                val result = db.totals(from, today)
                val series = app?.let { db.week(it, today) }.orEmpty()
                runOnUiThread {
                    if (!isDestroyed && revision == requestId) {
                        totals = result
                        daily = series
                        reportDate = today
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
        val previousScroll = if (keepScroll && ::scroll.isInitialized) scroll.scrollY else 0
        if (::scroll.isInitialized) root.removeView(scroll)
        val viewport = ScrollView(this@MainActivity).apply {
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
        scroll = viewport
        val container = FrameLayout(this@MainActivity)
        val body = vertical().apply { setPadding(dp(22), dp(16), dp(22), dp(30)) }
        val width = minOf(dp(resources.configuration.screenWidthDp), dp(600))
        container.addView(body, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        viewport.addView(container)
        root.addView(viewport, 0, FrameLayout.LayoutParams(-1, -1))
        viewport.requestApplyInsets()
        if (previousScroll > 0) viewport.post { viewport.scrollTo(0, previousScroll) }

        brandIcon = null
        val app = detail
        add(body, header(app))
        if (settingsOpen) {
            settingsPanel(body)
            return@with
        }

        val title = horizontal()
        app?.iconResource?.let {
            title.addView(icon(it, 24).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10)
            })
        }
        title.addView(text(app?.reportTitle ?: "Activity", if (app == null) 39f else 30f, bold = true).apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (app == null) title.addView(rangeButton(), LinearLayout.LayoutParams(-2, -2))
        add(body, title, 18)
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        val date = if (week) "${reportDate.minusDays(6).format(format)} – ${reportDate.format(format)}"
        else reportDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
        add(body, text(date, 15f, muted), 5)

        if (loadError) {
            add(body, text("The activity report couldn't load.", 16f, muted), 18)
            add(body, button("Try again") { refresh() }, 10)
            return@with
        }

        val contentAvailable = tracking.contentEnabled && serviceEnabled()
        val dashboard = Dashboard(style)
        if (app == null) {
            dashboard.show(body, totals, usage.permitted(), tracking.active, contentAvailable, ::showApp)
            if (!usage.permitted()) add(body, button("Set up tracking", filled = true) { showSettings() }, 14)
        } else {
            dashboard.showApp(
                body, app, totals?.get(app) ?: totals?.let { AppTotal() }, daily,
                contentAvailable, contentAvailable && tracking.likesEnabled
            )
        }
    }

    private fun header(app: TrackedApp?) = with(style) {
        horizontal().apply {
            if (hasBackDestination) {
                addView(iconButton(R.drawable.ic_arrow_left, "Back to Activity", ::showHome))
            } else {
                brandIcon = ImageView(activity).apply {
                    setImageResource(R.drawable.ic_tally)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    if (intro.running) alpha = 0f
                }
                addView(brandIcon, LinearLayout.LayoutParams(dp(32), dp(32)))
            }
            val label = when {
                settingsOpen -> "Settings"
                app != null -> "Activity"
                else -> getString(R.string.app_name)
            }
            addView(text(label, 17f, bold = true), LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(10)
            })
            when {
                settingsOpen -> Unit
                app != null -> addView(rangeButton())
                else -> addView(iconButton(R.drawable.ic_settings_2, "Settings", ::showSettings))
            }
        }
    }

    private fun rangeButton() = with(style) {
        button(if (week) "Last 7 days" else "Today", filled = true) {}.apply {
            val arrow = getDrawable(R.drawable.ic_chevron_down)?.mutate()
            arrow?.setTint(accentInk)
            arrow?.setBounds(0, 0, dp(16), dp(16))
            setCompoundDrawablesRelative(null, null, arrow, null)
            compoundDrawablePadding = dp(6)
            contentDescription = if (week) "Date range: Last 7 days" else "Date range: Today"
            setOnClickListener { anchor ->
                PopupMenu(activity, anchor).apply {
                    menu.add("Today").setOnMenuItemClickListener { changeRange(false); true }
                    menu.add("Last 7 days").setOnMenuItemClickListener { changeRange(true); true }
                    show()
                }
            }
        }
    }

    private fun settingsPanel(body: LinearLayout) = with(style) {
        val usageAllowed = usage.permitted()
        add(body, button("${tracking.theme.label} theme", action = ::showThemePicker), 18)
        add(body, text("Tracking", 23f, bold = true).apply { isAccessibilityHeading = true }, 24)
        add(body, text("Activity is saved on this phone.", 16f, muted), 8)
        if (!usageAllowed) {
            add(body, text("Usage access measures how long selected apps are in the foreground.", 15f, muted), 12)
            add(body, button("Open Usage access", filled = true) {
                askingForUsage = true
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }, 10)
        }
        if (usageAllowed || tracking.active) {
            add(body, toggle("Track app activity", tracking.active) { tracking.setActive(it) }, 10)
        }
        if (BuildConfig.FEED_TRACKING) contentSettings(body)
        divide(body, 18)
        add(body, text("Apps to track", 20f, bold = true).apply { isAccessibilityHeading = true }, 16)
        for (app in TrackedApp.entries) {
            add(body, toggle(app.title, tracking.isSelected(app)) { tracking.select(app, it) }, 5)
        }
    }

    private fun showThemePicker() {
        val themes = AppTheme.entries
        AlertDialog.Builder(this)
            .setTitle("Theme")
            .setSingleChoiceItems(themes.map { it.label }.toTypedArray(), tracking.theme.ordinal) { dialog, index ->
                dialog.dismiss()
                val chosen = themes[index]
                if (chosen != tracking.theme) {
                    tracking.theme = chosen
                    recreate()
                }
            }
            .show()
    }

    private fun contentSettings(body: LinearLayout) = with(style) {
        divide(body, 18)
        add(body, text("Feed activity", 20f, bold = true).apply { isAccessibilityHeading = true }, 16)
        add(body, text(
            "Optional. Just One More uses Accessibility access to read screen structure and scroll events " +
                "in selected apps. If you enable likes, it also reads the state of like and upvote buttons you tap. " +
                "It saves only counts and time totals on this phone.",
            15f, muted
        ), 8)
        if (serviceEnabled()) {
            add(body, toggle("Count items and scrolls", tracking.contentEnabled) { tracking.setContentEnabled(it) }, 10)
            add(body, toggle("Count likes and upvotes", tracking.likesEnabled) {
                tracking.setLikesEnabled(it)
            }.apply { isEnabled = tracking.contentEnabled }, 4)
        } else {
            add(body, button("Allow in Accessibility settings") {
                tracking.setContentEnabled(true)
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }, 10)
        }
    }

    private fun toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) =
        android.widget.Switch(this).apply {
            text = label
            textSize = 16f
            minHeight = style.dp(48)
            setTextColor(style.ink)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(style.accent, style.muted)
            )
            setPadding(0, style.dp(8), 0, style.dp(8))
            isChecked = checked
            setOnCheckedChangeListener { _, enabled ->
                onChange(enabled)
                refresh()
            }
        }

    private fun serviceEnabled(): Boolean {
        if (!BuildConfig.FEED_TRACKING) return false
        val service = ComponentName(this, "$packageName.ContentTrackingService")
        val manager = getSystemService(AccessibilityManager::class.java)
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            val info = it.resolveInfo.serviceInfo
            ComponentName(info.packageName, info.name) == service
        }
    }

    private fun showHome() = navigate(null, false)
    private fun showSettings() = navigate(null, true)
    private fun showApp(app: TrackedApp) = navigate(app, false)

    private fun navigate(app: TrackedApp?, settings: Boolean) {
        intro.cancel()
        val hadBackDestination = hasBackDestination
        detail = app
        settingsOpen = settings
        if (hadBackDestination != hasBackDestination) updateBackCallback(hasBackDestination)
        daily = null
        loadError = false
        render()
        if (!settingsOpen) refresh()
    }

    private fun updateBackCallback(register: Boolean) {
        if (Build.VERSION.SDK_INT < 33) return
        if (register) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backToActivity
            )
        } else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backToActivity)
    }

    private fun changeRange(showWeek: Boolean) {
        if (week == showWeek) return
        week = showWeek
        totals = null
        daily = null
        loadError = false
        render()
        refresh()
    }
}
