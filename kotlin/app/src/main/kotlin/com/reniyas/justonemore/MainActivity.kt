package com.reniyas.justonemore

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.Executors
import java.util.concurrent.Future

class MainActivity : Activity() {
    private val reader = Executors.newSingleThreadExecutor()
    private val updater = Executors.newSingleThreadExecutor()
    private lateinit var tracking: TrackingSettings
    private lateinit var usage: AppUsage
    private lateinit var style: ScreenStyle
    private lateinit var root: FrameLayout
    private lateinit var shell: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var bottomNav: BottomNavBar
    private lateinit var groupsController: GroupsViewController
    private lateinit var intro: TallyIntro
    private var brandIcon: ImageView? = null
    private var introPending = false
    private var awaitingIntroFrame = false
    private var foreground = false
    private var activeTab = MainTab.ACTIVITY
    private val settingsOpen get() = activeTab == MainTab.SETTINGS
    private val groupsOpen get() = activeTab == MainTab.GROUPS
    private var detail: TrackedApp? = null
    private var week = false
    private var requestId = 0
    private var activityRefreshing = false
    private var activityRead: Future<*>? = null
    private var lastUsageRead = -1L
    private var totals: Map<TrackedApp, AppTotal>? = null
    private var daily: List<DayUsage>? = null
    private var reportDate = LocalDate.now()
    private var loadError = false
    private var askingForUsage = false
    private val tutorialPreferences by lazy { getSharedPreferences("setup_tutorial", MODE_PRIVATE) }
    private var tutorialStep: TutorialStep? = null
    private var tutorialOverlay: TutorialSpotlight? = null
    private val tutorialBack by lazy { android.window.OnBackInvokedCallback { previousTutorialStep() } }
    private val updateTutorial = Runnable { showTutorialStep() }
    private var availableUpdate: ReleaseInfo? = null
    private var updateChecking = false
    private var updateDownloading = false
    private var updateProgress: String? = null
    private var updateStatusMessage: String? = null
    private var pendingInstallAfterPermission: ReleaseInfo? = null
    private var updateDialog: AlertDialog? = null
    private var progressDialog: AlertDialog? = null
    private var paymentTileStatus: String? = null
    private val hasBackDestination get() = settingsOpen || groupsOpen || detail != null
    private val backToActivity by lazy {
        android.window.OnBackInvokedCallback {
            if (!(groupsOpen && groupsController.closeDetail())) showHome()
        }
    }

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
        groupsController = GroupsViewController(this, style) { keep ->
            if (groupsOpen && !isDestroyed) render(keepScroll = keep)
        }
        val launchedApp = TrackedApp.entries.firstOrNull { it.name == intent?.getStringExtra(CapNotifier.EXTRA_APP) }
        val widgetTab = widgetDestination(intent).takeIf { savedInstanceState == null }
        val savedTab = MainTab.entries.firstOrNull { it.name == savedInstanceState?.getString("tab") }
        activeTab = when {
            launchedApp != null -> MainTab.ACTIVITY
            widgetTab != null -> widgetTab
            savedTab != null -> savedTab
            savedInstanceState?.getBoolean("settings") == true -> MainTab.SETTINGS
            else -> MainTab.ACTIVITY
        }
        detail = launchedApp ?: TrackedApp.entries.firstOrNull { it.name == savedInstanceState?.getString("detail") }
        week = savedInstanceState?.getBoolean("week") ?: false
        askingForUsage = savedInstanceState?.getBoolean("requestingUsage") ?: false
        if (widgetTab != null) {
            val scope = intent.getStringExtra("widget_scope")
            week = intent.getBooleanExtra("widget_week", false)
            if (widgetTab == MainTab.GROUPS) groupsController.selectWidgetGroup(scope, week, GroupMetric.fromRaw(intent.getStringExtra("widget_metric")))
            else detail = TrackedApp.entries.firstOrNull { it.name == scope }
        }
        if (launchedApp == null && widgetTab == null) {
            tutorialStep = savedInstanceState?.getString("tutorialStep")?.let(TutorialStep::valueOf)
            if (savedInstanceState == null && !usage.permitted() && !tracking.active &&
                !tutorialPreferences.getBoolean("dismissed", false)
            ) tutorialStep = TutorialStep.START
        }
        availableUpdate = AppUpdater.cachedAvailable(this)
        configureSystemBars()
        root = FrameLayout(this)
        intro = TallyIntro(style, root)
        introPending = savedInstanceState == null && widgetTab == null
        if (introPending) intro.prepareSound()
        initShell()
        setContentView(root)
        if (hasBackDestination) updateBackCallback(true)
        render()
    }

    @Suppress("DEPRECATION")
    private fun initShell() = with(style) {
        shell = vertical().apply { setBackgroundColor(style.background) }
        scroll = ScrollView(this@MainActivity).apply {
            isFillViewport = true
            setBackgroundColor(style.background)
            clipToPadding = false
        }
        val container = FrameLayout(this@MainActivity)
        body = vertical().apply { setPadding(dp(16), dp(10), dp(16), dp(20)) }
        val width = minOf(dp(resources.configuration.screenWidthDp), dp(600))
        container.addView(body, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        scroll.addView(container)
        bottomNav = BottomNavBar(style, ::onTabSelected)
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        shell.addView(bottomNav, LinearLayout.LayoutParams(-1, -2))
        shell.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                scroll.setPadding(safe.left, safe.top, safe.right, 0)
                bottomNav.applySafeBottomInset(safe.left, safe.right, safe.bottom)
            } else {
                scroll.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, 0)
                bottomNav.applySafeBottomInset(insets.systemWindowInsetLeft, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        root.addView(shell, 0, FrameLayout.LayoutParams(-1, -1))
        shell.requestApplyInsets()
    }

    private fun onTabSelected(tab: MainTab) {
        when (tab) {
            MainTab.ACTIVITY -> showHome()
            MainTab.GROUPS -> {
                groupsController.closeDetail()
                navigate(null, MainTab.GROUPS)
            }
            MainTab.SETTINGS -> showSettings()
        }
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

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (widgetDestination(intent)) {
            MainTab.ACTIVITY -> {
                week = intent?.getBooleanExtra("widget_week", false) == true
                navigate(TrackedApp.entries.firstOrNull { it.name == intent?.getStringExtra("widget_scope") }, MainTab.ACTIVITY)
            }
            MainTab.GROUPS -> {
                groupsController.selectWidgetGroup(intent?.getStringExtra("widget_scope"),
                    intent?.getBooleanExtra("widget_week", false) == true,
                    GroupMetric.fromRaw(intent?.getStringExtra("widget_metric")))
                navigate(null, MainTab.GROUPS)
            }
            else -> {
                val targetApp = TrackedApp.entries.firstOrNull { it.name == intent?.getStringExtra(CapNotifier.EXTRA_APP) }
                if (targetApp != null) showApp(targetApp)
            }
        }
    }

    private fun widgetDestination(intent: Intent?): MainTab? =
        if (intent?.action == ACTION_WIDGET_OPEN) {
            MainTab.entries.firstOrNull { it.name == intent.getStringExtra("widget_tab") }
        } else null

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS && !isDestroyed) {
            render(keepScroll = true)
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        AppUpdater.registerInstallListeners(::launchUpdateConfirm, ::showUpdateInstallError)
        if (askingForUsage && usage.permitted()) tracking.setActive(true)
        askingForUsage = false
        if (usage.permitted()) UsageRefresh.schedule(this)
        GroupSync.scheduleBackgroundSync(this)
        if (groupsOpen) groupsController.start()
        if (BuildConfig.FEED_TRACKING && serviceEnabled()) {
            if (tracking.pausedForPayment) tracking.setPausedForPayment(false)
            CapNotifier.cancelPausedForPayment(this)
            FeedServiceControl.refreshPaymentTile(this)
        }
        render(keepScroll = true)
        refresh(forceUsage = true)
        AppUpdater.consumePendingConfirmIntent()?.let(::launchUpdateConfirm)
        val pendingInstall = pendingInstallAfterPermission
        if (pendingInstall != null && packageManager.canRequestPackageInstalls()) {
            pendingInstallAfterPermission = null
            startUpdateDownload(pendingInstall)
        } else if (AppUpdater.shouldAutoCheck(this)) {
            checkForUpdates(manual = false)
        }
        if (introPending) {
            introPending = false
            awaitingIntroFrame = true
            root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    root.viewTreeObserver.removeOnPreDrawListener(this)
                    awaitingIntroFrame = false
                    val target = brandIcon
                    if (target == null) {
                        root.post(updateTutorial)
                        return true
                    }
                    if (foreground) {
                        intro.play(target) {
                            brandIcon?.alpha = 1f
                            root.post(updateTutorial)
                        }
                        if (intro.running) target.alpha = 0f
                        else root.post(updateTutorial)
                    }
                    return true
                }
            })
        }
    }

    override fun onPause() {
        foreground = false
        hideTutorial()
        AppUpdater.unregisterInstallListeners()
        intro.cancel()
        groupsController.stop()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("tab", activeTab.name)
        outState.putBoolean("settings", settingsOpen)
        outState.putString("detail", detail?.name)
        outState.putBoolean("week", week)
        outState.putBoolean("requestingUsage", askingForUsage)
        outState.putString("tutorialStep", tutorialStep?.name)
        super.onSaveInstanceState(outState)
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (tutorialStep != null) {
            previousTutorialStep()
            return
        }
        if (groupsOpen && groupsController.closeDetail()) return
        if (hasBackDestination) showHome() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (hasBackDestination) updateBackCallback(false)
        updateDialog?.dismiss()
        progressDialog?.dismiss()
        groupsController.destroy()
        reader.shutdownNow()
        updater.shutdownNow()
        super.onDestroy()
    }

    private fun refresh(forceUsage: Boolean = false) {
        val revision = ++requestId
        activityRefreshing = true
        val today = LocalDate.now()
        val from = if (week) today.minusDays(6) else today
        val app = detail
        activityRead?.cancel(false)
        activityRead = reader.submit {
            try {
                val started = android.os.SystemClock.elapsedRealtime()
                if (forceUsage || lastUsageRead < 0L || started - lastUsageRead >= 4_000L) {
                    UsageRefresh.run(applicationContext)
                    lastUsageRead = started
                }
                val db = StatsDatabase.get(applicationContext)
                val result = db.totals(from, today)
                val series = app?.let { db.week(it, today) }.orEmpty()
                runOnUiThread {
                    if (!isDestroyed && revision == requestId) {
                        activityRefreshing = false
                        totals = result
                        daily = series
                        reportDate = today
                        loadError = false
                        if (activeTab == MainTab.ACTIVITY) render(keepScroll = true)
                    }
                }
            } catch (failure: android.database.SQLException) {
                android.util.Log.w("Dashboard", "Could not load activity", failure)
                runOnUiThread {
                    if (!isDestroyed && revision == requestId) {
                        activityRefreshing = false
                        loadError = true
                        if (activeTab == MainTab.ACTIVITY) render(keepScroll = true)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun render(keepScroll: Boolean = false): Unit = with(style) {
        val previousScroll = if (keepScroll) scroll.scrollY else 0
        body.removeAllViews()
        bottomNav.setSelectedTab(activeTab)
        if (keepScroll && previousScroll > 0) scroll.post { scroll.scrollTo(0, previousScroll) }
        else if (!keepScroll) scroll.scrollTo(0, 0)
        root.removeCallbacks(updateTutorial)
        root.post(updateTutorial)

        brandIcon = null
        val app = detail
        add(body, header(app))
        if (groupsOpen) {
            groupsController.renderInto(body, showTitleHeading = !groupsController.hasOpenDetail)
            return@with
        }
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
        title.addView(text(app?.reportTitle ?: "Activity", 30f, bold = true).apply {
            isAccessibilityHeading = true
            if (app == TrackedApp.INSTAGRAM) tag = TutorialTarget.REPORT_HEADING
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (app == null) title.addView(rangeButton().apply { tag = TutorialTarget.DATE_RANGE }, LinearLayout.LayoutParams(-2, -2))
        add(body, title, 14)
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        val date = if (week) "${reportDate.minusDays(6).format(format)} – ${reportDate.format(format)}"
        else reportDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
        add(body, text(date, 15f, muted), 5)

        if (loadError) {
            add(body, text("The activity report couldn't load.", 16f, muted), 18)
            add(body, button("Try again") { refresh(forceUsage = true) }, 10)
            return@with
        }

        val contentAvailable = tracking.contentEnabled && serviceEnabled()
        val dashboard = Dashboard(style)
        if (app == null) {
            dashboard.show(body, totals, usage.permitted(), tracking.active, contentAvailable, showCaps = !week, ::showApp)
            if (!usage.permitted()) add(body, button("Set up tracking", filled = true) { showSettings() }, 14)
            val activeGroup = GroupSync.cachedGroups(this@MainActivity).let { list ->
                list.firstOrNull { it.id == GroupSync.selectedGroupId(this@MainActivity) } ?: list.firstOrNull()
            }
            if (activeGroup != null) {
                val quick = horizontal().apply {
                    background = rounded(panel, 16, edge)
                    setPadding(dp(14), dp(12), dp(12), dp(12))
                }
                val info = vertical()
                add(info, text(activeGroup.name, 16f, panelInk, bold = true))
                add(info, text("Leaderboard auto-synced", 12f, panelMuted), 2)
                quick.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                quick.addView(button("Open Groups") { onTabSelected(MainTab.GROUPS) }.apply {
                    minHeight = dp(38)
                    minimumHeight = dp(38)
                    textSize = 13f
                })
                add(body, quick, 16)
            }
        } else {
            dashboard.showApp(
                body, app, totals?.get(app) ?: totals?.let { AppTotal() }, daily,
                contentAvailable, contentAvailable && tracking.likesEnabled,
                onEditCaps = { showLimitsDialog(app) }
            )
        }
    }

    private fun header(app: TrackedApp?) = with(style) {
        horizontal().apply {
            if (detail != null) {
                addView(iconButton(R.drawable.ic_arrow_left, "Back to Activity", ::showHome))
            } else {
                brandIcon = ImageView(this@MainActivity).apply {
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
            if (app != null && activeTab == MainTab.ACTIVITY) {
                addView(rangeButton())
            }
            val refreshing = when (activeTab) {
                MainTab.ACTIVITY -> activityRefreshing
                MainTab.GROUPS -> groupsController.refreshing
                MainTab.SETTINGS -> false
            }
            addView(iconButton(R.drawable.ic_refresh, if (refreshing) "Refreshing" else "Refresh page") {
                when (activeTab) {
                    MainTab.ACTIVITY -> {
                        refresh(forceUsage = true)
                        render(keepScroll = true)
                    }
                    MainTab.GROUPS -> groupsController.refreshVisiblePage()
                    MainTab.SETTINGS -> {
                        render(keepScroll = true)
                        android.widget.Toast.makeText(this@MainActivity, "Settings refreshed", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }.apply {
                tooltipText = contentDescription
                isEnabled = !refreshing
                alpha = if (refreshing) .5f else 1f
                (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8)
            })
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
                PopupMenu(this@MainActivity, anchor).apply {
                    menu.add("Today").setOnMenuItemClickListener { changeRange(false); true }
                    menu.add("Last 7 days").setOnMenuItemClickListener { changeRange(true); true }
                    show()
                }
            }
        }
    }

    private fun settingsPanel(body: LinearLayout) = with(style) {
        val usageAllowed = usage.permitted()
        add(body, text("Settings", 30f, bold = true).apply { isAccessibilityHeading = true }, 14)
        add(body, text("Tracking", 20f, bold = true).apply { isAccessibilityHeading = true }, 20)
        add(body, text("Activity is saved on this phone.", 16f, muted), 8)
        if (!usageAllowed) {
            add(body, text("Usage access measures how long selected apps are in the foreground.", 15f, muted), 12)
            add(body, button("Open Usage access", filled = true) {
                askingForUsage = true
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }.apply { tag = TutorialTarget.USAGE }, 10)
        }
        if (usageAllowed || tracking.active) {
            add(body, toggle("Track app activity", tracking.active) { tracking.setActive(it) }
                .apply { tag = TutorialTarget.TRACKING }, 10)
        }
        if (BuildConfig.FEED_TRACKING) contentSettings(body)
        divide(body, 18)
        add(body, text("Apps to track", 20f, bold = true).apply {
            isAccessibilityHeading = true
            tag = TutorialTarget.PREFERENCES
        }, 16)
        for (app in TrackedApp.entries) {
            add(body, toggle(app.title, tracking.isSelected(app)) { tracking.select(app, it) }, 5)
        }
        divide(body, 18)
        add(body, text("Groups", 20f, bold = true).apply { isAccessibilityHeading = true }, 16)
        add(body, toggle("Share missing tracking permissions", tracking.shareTrackingPermissions) { share ->
            tracking.shareTrackingPermissions = share
            GroupSync.updatePermissionSharing(this@MainActivity)
        }, 8)
        add(body, text("Only members of your groups can see which tracking permissions you’re missing.", 13f, muted), 4)
        limitNotificationSettings(body)
        divide(body, 18)
        add(body, text("Appearance and help", 20f, bold = true).apply { isAccessibilityHeading = true }, 16)
        add(body, button("${tracking.theme.label} theme", outlined = true, action = ::showThemePicker), 10)
        add(body, button("Setup tutorial", outlined = true) { navigateTutorial(TutorialStep.START) }, 8)
        updateSettings(body)
    }

    private fun updateSettings(body: LinearLayout) = with(style) {
        divide(body, 18)
        val edition = if (BuildConfig.FEED_TRACKING) "Full" else "Usage"
        add(body, text("Updates", 20f, bold = true).apply {
            isAccessibilityHeading = true
            tag = TutorialTarget.UPDATES
        }, 16)
        add(body, text("Version ${BuildConfig.VERSION_NAME} ($edition)", 15f, muted), 6)
        val update = availableUpdate
        val status = when {
            updateDownloading -> updateProgress ?: "Downloading update…"
            !updateStatusMessage.isNullOrBlank() -> updateStatusMessage
            update != null -> "Version ${update.version} is available."
            else -> null
        }
        if (status != null) add(body, text(status, 14f, muted), 6)
        if (update != null) {
            add(body, button(
                if (updateDownloading) "Downloading…" else "Update to ${update.version}",
                filled = true
            ) { if (!updateDownloading) startUpdateDownload(update) }.apply {
                isEnabled = !updateDownloading
            }, 10)
        }
        add(body, button(if (updateChecking) "Checking…" else "Check for updates") {
            if (!updateChecking && !updateDownloading) checkForUpdates(manual = true)
        }.apply { isEnabled = !updateChecking && !updateDownloading }, 8)
    }

    private fun checkForUpdates(manual: Boolean) {
        if (updateChecking || updateDownloading) return
        updateChecking = true
        if (manual) {
            updateStatusMessage = "Checking for updates…"
            if (settingsOpen) render(keepScroll = true)
        }
        updater.execute {
            val result = AppUpdater.checkLatest(applicationContext)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                updateChecking = false
                when (result) {
                    is UpdateCheckResult.Available -> {
                        availableUpdate = result.release
                        updateStatusMessage = "Version ${result.release.version} is available."
                        if (settingsOpen) render(keepScroll = true)
                        if (manual || (!AppUpdater.isDismissed(this, result.release.tag) && !settingsOpen && foreground)) {
                            showUpdatePrompt(result.release)
                        }
                    }
                    UpdateCheckResult.UpToDate -> {
                        availableUpdate = null
                        updateStatusMessage = if (manual) "You're on the latest version (${BuildConfig.VERSION_NAME})." else null
                        if (settingsOpen) render(keepScroll = true)
                    }
                    is UpdateCheckResult.Error -> {
                        if (manual) {
                            updateStatusMessage = result.message
                            if (settingsOpen) render(keepScroll = true)
                        }
                    }
                }
            }
        }
    }

    private fun showUpdatePrompt(release: ReleaseInfo) {
        if (!foreground || isDestroyed || updateDialog?.isShowing == true) return
        val notes = release.notes.takeIf(String::isNotBlank)?.let { "\n\n$it" }.orEmpty()
        updateDialog = AlertDialog.Builder(this)
            .setTitle("Update available (${release.version})")
            .setMessage("A new version of Just One More is available. Current: ${BuildConfig.VERSION_NAME}.$notes")
            .setPositiveButton("Update now") { _, _ -> startUpdateDownload(release) }
            .setNegativeButton("Later") { _, _ -> AppUpdater.dismiss(this, release.tag) }
            .setOnDismissListener { updateDialog = null }
            .show()
    }

    private fun startUpdateDownload(release: ReleaseInfo) {
        if (updateDownloading) return
        if (!packageManager.canRequestPackageInstalls()) {
            pendingInstallAfterPermission = release
            AlertDialog.Builder(this)
                .setTitle("Allow app installs")
                .setMessage("Allow Just One More to install updates in Android Settings to continue.")
                .setPositiveButton("Open Settings") { _, _ ->
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                    )
                }
                .setNegativeButton("Cancel") { _, _ -> pendingInstallAfterPermission = null }
                .show()
            return
        }
        updateDownloading = true
        updateProgress = "Downloading ${release.version}…"
        updateStatusMessage = null
        if (settingsOpen) render(keepScroll = true)
        progressDialog?.dismiss()
        progressDialog = AlertDialog.Builder(this)
            .setTitle("Updating to ${release.version}")
            .setMessage("Downloading update…")
            .setCancelable(false)
            .show()

        updater.execute {
            val error = AppUpdater.downloadAndInstall(applicationContext, release) { downloaded, total ->
                val text = if (total > 0L) {
                    val percent = ((downloaded * 100L) / total).coerceIn(0L, 100L)
                    "Downloading update… $percent%"
                } else {
                    "Downloading update…"
                }
                runOnUiThread {
                    if (!isDestroyed && updateDownloading) {
                        updateProgress = text
                        progressDialog?.setMessage(text)
                    }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (error != null) showUpdateInstallError(error)
                else {
                    updateProgress = "Starting installer…"
                    progressDialog?.setMessage("Starting installer…")
                }
            }
        }
    }

    private fun launchUpdateConfirm(intent: Intent) {
        updateDownloading = false
        updateProgress = null
        progressDialog?.dismiss()
        progressDialog = null
        if (settingsOpen) render(keepScroll = true)
        if (!isDestroyed) startActivity(intent)
    }

    private fun showUpdateInstallError(message: String) {
        updateDownloading = false
        updateProgress = null
        progressDialog?.dismiss()
        progressDialog = null
        updateStatusMessage = message
        if (settingsOpen) render(keepScroll = true)
        if (foreground && !isDestroyed) {
            AlertDialog.Builder(this)
                .setTitle("Update unavailable")
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show()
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
        add(body, text("Feed activity", 20f, bold = true).apply {
            isAccessibilityHeading = true
            tag = TutorialTarget.FEED_HEADING
        }, 16)
        add(body, text(
            "Optional. Just One More uses Accessibility access to read screen structure and scroll events " +
                "in selected apps. If you enable likes, it also reads the state of like and upvote buttons you tap. " +
                "It saves only counts and time totals on this phone.",
            15f, muted
        ), 8)
        if (serviceEnabled()) {
            add(body, toggle("Count scrolls", tracking.contentEnabled) { tracking.setContentEnabled(it) }
                .apply { tag = TutorialTarget.ITEMS }, 10)
            add(body, toggle("Count likes and upvotes", tracking.likesEnabled) {
                tracking.setLikesEnabled(it)
            }.apply {
                tag = TutorialTarget.LIKES
                isEnabled = tracking.contentEnabled
            }, 4)
            add(
                body,
                text(
                    "Some payment apps (such as Google Pay) require Accessibility services to be paused before checkout.",
                    14f,
                    muted
                ),
                12
            )
            add(body, button("Pause for payment") {
                if (FeedServiceControl.pauseForPayment(this@MainActivity)) {
                    paymentTileStatus = "Accessibility paused for payment. Use the notification or Quick Settings tile to re-enable after paying."
                    render(keepScroll = true)
                } else {
                    startActivity(accessibilitySettingsIntent(this@MainActivity))
                }
            }.apply { tag = TutorialTarget.PAYMENT }, 8)
            addQuickSettingsTileControl(body)
        } else {
            if (tracking.pausedForPayment) {
                add(
                    body,
                    text(
                        "Accessibility is paused for payment. Turn Just One More activity counts back on when you're done.",
                        15f,
                        muted
                    ),
                    10
                )
            }
            add(
                body,
                button(
                    if (tracking.pausedForPayment) "Re-enable in Accessibility settings"
                    else "Allow in Accessibility settings",
                    filled = tracking.pausedForPayment
                ) {
                    tracking.setContentEnabled(true)
                    startActivity(accessibilitySettingsIntent(this@MainActivity))
                }.apply { tag = TutorialTarget.ACCESSIBILITY },
                10
            )
            if (tracking.pausedForPayment) {
                addQuickSettingsTileControl(body)
            }
        }
    }

    private fun addQuickSettingsTileControl(body: LinearLayout) = with(style) {
        if (Build.VERSION.SDK_INT < 33) {
            add(
                body,
                text(
                    "Tip: Add the Pause for pay tile from Quick Settings Edit to pause and re-enable from any app.",
                    14f,
                    muted
                ),
                8
            )
            return@with
        }
        add(body, button("Add Quick Settings tile") {
            FeedServiceControl.requestAddPaymentTile(this@MainActivity) { message ->
                paymentTileStatus = message
                if (settingsOpen && !isDestroyed) render(keepScroll = true)
            }
        }, 8)
        val helper = paymentTileStatus ?: "Pin Pause for pay to Quick Settings (usually added on the last page) to pause in one swipe without opening this app."
        add(body, text(helper, 14f, muted), 6)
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
                refresh(forceUsage = true)
            }
        }

    private fun serviceEnabled(): Boolean = FeedServiceControl.isEnabled(this)

    private val tutorialSteps = TutorialStep.entries.filter {
        BuildConfig.FEED_TRACKING || it !in setOf(
            TutorialStep.FEED, TutorialStep.ITEMS, TutorialStep.LIKES, TutorialStep.PAYMENT
        )
    }

    private fun previousTutorialStep() {
        val index = tutorialSteps.indexOf(tutorialStep)
        if (index > 0) navigateTutorial(tutorialSteps[index - 1])
        else finishTutorial()
    }

    private fun navigateTutorial(step: TutorialStep) {
        if (tutorialStep == step) return
        hideTutorial()
        tutorialStep = step
        when (step) {
            TutorialStep.START, TutorialStep.REPORT, TutorialStep.OVERVIEW -> {
                if (activeTab == MainTab.ACTIVITY && detail == null) root.post(updateTutorial)
                else showHome()
            }
            TutorialStep.DAILY_CHART, TutorialStep.LIMITS -> {
                if (activeTab == MainTab.ACTIVITY && detail == TrackedApp.INSTAGRAM && !week) {
                    root.post(updateTutorial)
                } else {
                    week = false
                    showApp(TrackedApp.INSTAGRAM)
                }
            }
            TutorialStep.GROUPS, TutorialStep.GROUP_CREATE, TutorialStep.GROUP_JOIN,
            TutorialStep.GROUP_INVITE, TutorialStep.GROUP_LEADERBOARD -> {
                if (groupsOpen && !groupsController.hasOpenDetail) root.post(updateTutorial)
                else {
                    groupsController.closeDetail()
                    navigate(null, MainTab.GROUPS)
                }
            }
            else -> if (settingsOpen) root.post(updateTutorial) else showSettings()
        }
    }

    private fun showTutorialStep() {
        val step = tutorialStep ?: return
        if (!foreground || awaitingIntroFrame || intro.running) return

        val usageAllowed = usage.permitted()
        val feedAllowed = BuildConfig.FEED_TRACKING && serviceEnabled()
        val target: TutorialTarget
        val title: String
        val message: String
        val actionable: Boolean
        when (step) {
            TutorialStep.START -> {
                target = TutorialTarget.SETTINGS
                title = "Set up Just One More"
                message = if (BuildConfig.FEED_TRACKING) {
                    "Learn how screen time, Reel counts, and likes are recorded. Tap Settings or Next to begin."
                } else "Learn how to record and see your screen time. Tap Settings or Next to begin."
                actionable = true
            }
            TutorialStep.SCREEN_TIME -> {
                target = if (usageAllowed) TutorialTarget.TRACKING else TutorialTarget.USAGE
                title = "Screen time"
                message = when {
                    !usageAllowed -> "Open Usage access, select Just One More, and turn on Permit usage access. Then return here."
                    tracking.active -> "Usage access is granted and Track app activity is on. Your screen time can now be recorded."
                    else -> "Usage access is granted. Turn on Track app activity to start recording."
                }
                actionable = !usageAllowed || !tracking.active
            }
            TutorialStep.FEED -> {
                target = if (feedAllowed) TutorialTarget.FEED_HEADING else TutorialTarget.ACCESSIBILITY
                title = "Accessibility"
                message = if (feedAllowed) "Just One More activity counts is already enabled."
                    else "Open Accessibility settings. Under Installed or Downloaded apps, turn on Just One More activity counts and return here."
                actionable = !feedAllowed
            }
            TutorialStep.ITEMS -> {
                target = if (feedAllowed) TutorialTarget.ITEMS else TutorialTarget.FEED_HEADING
                title = "Count Reels and scrolls"
                message = when {
                    !feedAllowed -> "Go back to Accessibility to enable this switch. It records Reels, Shorts, and feed activity."
                    tracking.contentEnabled -> "Count scrolls is on. Reels, Shorts, and feed activity can now be recorded."
                    else -> "Turn on Count scrolls to record Reels, Shorts, and feed activity."
                }
                actionable = feedAllowed && !tracking.contentEnabled
            }
            TutorialStep.LIKES -> {
                target = if (feedAllowed) TutorialTarget.LIKES else TutorialTarget.FEED_HEADING
                title = "Count likes and upvotes"
                message = when {
                    !feedAllowed || !tracking.contentEnabled ->
                        "This is optional. Enable Accessibility and Count scrolls first to turn on reactions."
                    tracking.likesEnabled -> "New likes and upvotes are being counted. You can change this in Settings anytime."
                    else -> "Turn on Count likes and upvotes to record new reactions, or tap Next to continue."
                }
                actionable = feedAllowed && tracking.contentEnabled && !tracking.likesEnabled
            }
            TutorialStep.REPORT -> {
                target = if (detail == TrackedApp.INSTAGRAM) TutorialTarget.REPORT_HEADING else TutorialTarget.INSTAGRAM
                title = "Find your activity"
                message = if (BuildConfig.FEED_TRACKING) {
                    "The Instagram Reels report shows your app time, Reels seen, and, if enabled, likes added. Tap the row to open the report."
                } else "The Instagram report shows your app time and its daily breakdown. Tap the row to open the report."
                actionable = detail == null
            }
            TutorialStep.OVERVIEW -> {
                target = availableTutorialTarget(TutorialTarget.APP_COLORS, TutorialTarget.DATE_RANGE)
                title = "Your activity overview"
                message = "Switch between Today and Last 7 days. Once you have activity, tap a chart segment for time by app or open Apps and colors to customize it."
                actionable = target == TutorialTarget.APP_COLORS
            }
            TutorialStep.DAILY_CHART -> {
                target = availableTutorialTarget(TutorialTarget.DAILY_CHART, TutorialTarget.REPORT_HEADING)
                title = "Read the daily chart"
                message = "In an app report, tap a bar in App time by day to see that day?s totals. Charts fill in as you use tracked apps."
                actionable = false
            }
            TutorialStep.LIMITS -> {
                target = availableTutorialTarget(TutorialTarget.LIMITS, TutorialTarget.REPORT_HEADING)
                title = "Set daily limits"
                message = if (BuildConfig.FEED_TRACKING) {
                    "Set a time or scroll limit in the app report. For Instagram and YouTube, you can limit Reels or Shorts while keeping the rest of the app available."
                } else "Set a daily time limit in the app report. The Usage edition can notify you as you approach it."
                actionable = target == TutorialTarget.LIMITS
            }
            TutorialStep.ALERTS -> {
                target = TutorialTarget.ALERTS
                title = "Get limit alerts"
                message = if (BuildConfig.FEED_TRACKING) {
                    "Allow notifications in Limits & alerts. Use Extend for a little more time or Unlock for today until midnight."
                } else "Allow notifications in Limits & alerts to be notified near or at your daily time limits."
                actionable = false
            }
            TutorialStep.PREFERENCES -> {
                target = TutorialTarget.PREFERENCES
                title = "Choose what to track"
                message = "Turn apps on or off under Apps to track. Use Track app activity to pause tracking or choose a theme at the top of Settings."
                actionable = false
            }
            TutorialStep.PAYMENT -> {
                target = availableTutorialTarget(TutorialTarget.PAYMENT, TutorialTarget.FEED_HEADING)
                title = "Pause for a payment"
                message = "If checkout requires Accessibility to be paused, use Pause for payment. You can also add its Quick Settings tile and resume after paying."
                actionable = false
            }
            TutorialStep.UPDATES -> {
                target = TutorialTarget.UPDATES
                title = "Keep the app updated"
                message = "Open Updates to see your version and edition. Check for updates to download a verified update for your edition."
                actionable = false
            }
            TutorialStep.GROUPS -> {
                target = TutorialTarget.GROUPS_TAB
                title = "Explore private Groups"
                message = "Groups compare daily totals for apps you choose. Set your display name with Edit name. If prompted, connect Supabase first."
                actionable = false
            }
            TutorialStep.GROUP_CREATE -> {
                target = availableTutorialTarget(TutorialTarget.GROUP_CREATE, TutorialTarget.GROUPS_HEADING)
                title = "Create a group"
                message = "Use Create group or + New group, give it a name, and choose which apps and default ranking metric count for everyone."
                actionable = target == TutorialTarget.GROUP_CREATE
            }
            TutorialStep.GROUP_JOIN -> {
                target = availableTutorialTarget(TutorialTarget.GROUP_JOIN, TutorialTarget.GROUPS_HEADING)
                title = "Join a group"
                message = "Use Join code and enter the six-character invite code from a friend. Select the group to see its leaderboard."
                actionable = target == TutorialTarget.GROUP_JOIN
            }
            TutorialStep.GROUP_INVITE -> {
                target = availableTutorialTarget(TutorialTarget.GROUP_EDIT, TutorialTarget.GROUP_INVITE, TutorialTarget.GROUPS_HEADING)
                title = "Invite friends and manage apps"
                message = "Use Share to send the invite code. Hosts can change the apps and default ranking with Edit apps. Use Manage group to leave. Hosts can also delete a group for everyone."
                actionable = false
            }
            TutorialStep.GROUP_LEADERBOARD -> {
                target = availableTutorialTarget(TutorialTarget.GROUP_FILTERS, TutorialTarget.GROUPS_HEADING)
                title = "Read the leaderboard"
                message = "Choose Today or 7 days and compare Items, Likes, or Time. Tap a player to see their app breakdown and 7-day chart."
                actionable = false
            }
        }
        val anchor = shell.findViewWithTag<View>(target)
        val current = tutorialOverlay
        if (current?.step == step && current.target?.tag == target && current.message == message &&
            current.actionable == actionable
        ) {
            current.target = anchor
            return
        }
        hideTutorial()
        val index = tutorialSteps.indexOf(step)
        val finalStep = step == tutorialSteps.last()
        val overlay = TutorialSpotlight(
            style, shell, scroll, step, "${index + 1} of ${tutorialSteps.size}", title, message,
            actionable = actionable,
            activate = { activateTutorialTarget(step) },
            skip = if (finalStep) null else { { if (tutorialStep == step) finishTutorial() } },
            previous = if (index == 0) null else { { if (tutorialStep == step) previousTutorialStep() } },
            next = (if (finalStep) "Finish" else "Next") to {
                if (tutorialStep == step) {
                    if (finalStep) finishTutorial()
                    else navigateTutorial(tutorialSteps[index + 1])
                }
            }
        ).apply { this.target = anchor }
        tutorialOverlay = overlay
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, tutorialBack
            )
        }
    }

    private fun availableTutorialTarget(vararg targets: TutorialTarget): TutorialTarget =
        targets.firstOrNull { shell.findViewWithTag<View>(it) != null } ?: targets.last()

    private fun activateTutorialTarget(step: TutorialStep) {
        if (tutorialStep != step) return
        val view = tutorialOverlay?.target?.takeIf { it.isEnabled && it.isAttachedToWindow } ?: return
        if (step == TutorialStep.START) {
            navigateTutorial(TutorialStep.SCREEN_TIME)
            return
        }
        view.performClick()
        if (step in listOf(TutorialStep.SCREEN_TIME, TutorialStep.ITEMS, TutorialStep.LIKES)) showTutorialStep()
    }

    private fun finishTutorial() {
        tutorialStep = null
        tutorialPreferences.edit().putBoolean("dismissed", true).apply()
        hideTutorial()
    }

    private fun hideTutorial() {
        val overlay = tutorialOverlay ?: return
        tutorialOverlay = null
        root.removeView(overlay)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.unregisterOnBackInvokedCallback(tutorialBack)
    }

    private fun showHome() = navigate(null, MainTab.ACTIVITY)
    private fun showSettings() = navigate(null, MainTab.SETTINGS)
    private fun showApp(app: TrackedApp) = navigate(app, MainTab.ACTIVITY)

    private fun navigate(app: TrackedApp?, tab: MainTab) {
        intro.cancel()
        val hadBackDestination = hasBackDestination
        detail = app
        activeTab = tab
        if (hadBackDestination != hasBackDestination) updateBackCallback(hasBackDestination)
        daily = null
        loadError = false
        if (groupsOpen) groupsController.start() else groupsController.stop()
        if (activeTab == MainTab.ACTIVITY) refresh()
        render()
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
        refresh()
        render()
    }

    private fun limitNotificationSettings(body: LinearLayout): Unit = with(style) {
        divide(body, 18)
        add(body, text("Limits & alerts", 20f, bold = true).apply {
            isAccessibilityHeading = true
            tag = TutorialTarget.ALERTS
        }, 16)
        add(
            body,
            text(
                "Open any app from Activity to set daily scroll or time limits. " +
                    if (CapNotifier.hasPermission(this@MainActivity)) "Notifications are allowed for limit alerts."
                    else "Allow notifications so Just One More can alert you near or at your daily limit.",
                15f,
                muted
            ),
            8
        )
        if (!CapNotifier.hasPermission(this@MainActivity)) {
            add(body, button("Allow notifications", filled = true) {
                requestNotificationPermission()
            }, 10)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 || CapNotifier.hasPermission(this)) return
        if (!tracking.wasNotificationAsked() || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            tracking.markNotificationAsked()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        } else {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    private fun showLimitsDialog(app: TrackedApp): Unit = with(style) {
        val today = LocalDate.now()
        val policy = tracking.capPolicy(app, today)
        val unit = app.capItemUnit()
        val showItemLimit = BuildConfig.FEED_TRACKING && unit != null

        val container = vertical().apply { setPadding(dp(20), dp(14), dp(20), dp(6)) }
        val itemInput = if (showItemLimit) EditText(this@MainActivity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "No limit"
            setText(if (policy.itemLimit > 0L) policy.itemLimit.toString() else "")
            setTextColor(ink)
            setHintTextColor(muted)
        } else null

        if (itemInput != null && unit != null) {
            add(container, text("$unit per day", 16f, bold = true))
            add(container, itemInput, 6)
            val presets = horizontal()
            for (preset in listOf(0L to "Off", 50L to "50", 100L to "100", 200L to "200")) {
                presets.addView(button(preset.second) {
                    itemInput.setText(if (preset.first == 0L) "" else preset.first.toString())
                }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (preset.first != 0L) marginStart = dp(6)
                })
            }
            add(container, presets, 6)
        }

        val timeInput = EditText(this@MainActivity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "No limit"
            setText(if (policy.timeLimitMinutes > 0L) policy.timeLimitMinutes.toString() else "")
            setTextColor(ink)
            setHintTextColor(muted)
        }
        add(container, text("App time per day (minutes)", 16f, bold = true), if (showItemLimit) 16 else 0)
        add(container, timeInput, 6)
        val timePresets = horizontal()
        for (preset in listOf(0L to "Off", 15L to "15m", 30L to "30m", 60L to "60m")) {
            timePresets.addView(button(preset.second) {
                timeInput.setText(if (preset.first == 0L) "" else preset.first.toString())
            }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (preset.first != 0L) marginStart = dp(6)
            })
        }
        add(container, timePresets, 6)

        var selectedScope = policy.scope
        if (BuildConfig.FEED_TRACKING && app.hasSurfaceOnlyOption()) {
            add(container, text("When $unit limit is reached", 16f, bold = true), 16)
            val surfaceId = View.generateViewId()
            val wholeId = View.generateViewId()
            val group = RadioGroup(this@MainActivity).apply {
                addView(RadioButton(this@MainActivity).apply {
                    id = surfaceId
                    text = app.surfaceOnlyOptionLabel()
                    setTextColor(ink)
                })
                addView(RadioButton(this@MainActivity).apply {
                    id = wholeId
                    text = "Block whole ${app.title}"
                    setTextColor(ink)
                })
                check(if (policy.scope == CapBlockScope.SURFACE_ONLY) surfaceId else wholeId)
                setOnCheckedChangeListener { _, checkedId ->
                    selectedScope = if (checkedId == surfaceId) CapBlockScope.SURFACE_ONLY else CapBlockScope.WHOLE_APP
                }
            }
            add(container, group, 6)
        }

        if (policy.itemBonusToday > 0L || policy.timeBonusMinutesToday > 0L || policy.unlockedToday) {
            var resetButton: android.widget.Button? = null
            resetButton = button("Reset today's extension & unlock") {
                tracking.resetTodayOverrides(app)
                CapNotifier.cancel(this@MainActivity, app)
                resetButton?.isEnabled = false
                resetButton?.text = "Today's overrides reset"
                render(keepScroll = true)
            }
            add(container, resetButton, 14)
        }

        val scroller = ScrollView(this@MainActivity).apply { addView(container) }
        AlertDialog.Builder(this@MainActivity)
            .setTitle("${app.title} daily limits")
            .setView(scroller)
            .setPositiveButton("Save") { _, _ ->
                if (showItemLimit && itemInput != null) {
                    val items = itemInput.text.toString().trim().toLongOrNull() ?: 0L
                    tracking.setItemCap(app, items)
                }
                val minutes = timeInput.text.toString().trim().toLongOrNull() ?: 0L
                tracking.setTimeCapMinutes(app, minutes)
                if (BuildConfig.FEED_TRACKING && app.hasSurfaceOnlyOption()) {
                    tracking.setCapBlockScope(app, selectedScope)
                }
                CapNotifier.cancel(this@MainActivity, app)
                if ((tracking.hasAnyCap(app)) && !CapNotifier.hasPermission(this@MainActivity)) {
                    requestNotificationPermission()
                }
                render(keepScroll = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        internal const val ACTION_WIDGET_OPEN = "com.reniyas.justonemore.WIDGET_OPEN"
        private const val REQUEST_NOTIFICATIONS = 201
    }
}
