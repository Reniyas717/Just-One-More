package com.reniyas.justonemore

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Toast
import java.text.NumberFormat
import java.time.LocalDate
import java.util.concurrent.Executors

class GroupsActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var style: ScreenStyle
    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView

    private enum class MetricMode { VIDEOS, ALL_SCROLLS, TIME }

    private var groups: List<UserGroup> = emptyList()
    private var entries: List<LeaderboardEntry> = emptyList()
    private var week = false
    private var metricMode = if (BuildConfig.FEED_TRACKING) MetricMode.VIDEOS else MetricMode.TIME
    private var loading = false
    private var statusMessage: String? = null
    private var errorMessage: String? = null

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
        style = ScreenStyle(this)
        configureSystemBars()
        root = FrameLayout(this)
        setContentView(root)
        groups = GroupSync.cachedGroups(this)
        render()
        if (GroupSync.isConfigured(this) && GroupSync.hasSession(this)) {
            refreshAll(syncStats = true)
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

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun render(keepScroll: Boolean = false): Unit = with(style) {
        val previousScroll = if (keepScroll && ::scroll.isInitialized) scroll.scrollY else 0
        if (::scroll.isInitialized) root.removeView(scroll)
        val viewport = ScrollView(this@GroupsActivity).apply {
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
        val container = FrameLayout(this@GroupsActivity)
        val body = vertical().apply { setPadding(dp(22), dp(16), dp(22), dp(30)) }
        val width = minOf(dp(resources.configuration.screenWidthDp), dp(600))
        container.addView(body, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        viewport.addView(container)
        root.addView(viewport, 0, FrameLayout.LayoutParams(-1, -1))
        viewport.requestApplyInsets()
        if (previousScroll > 0) viewport.post { viewport.scrollTo(0, previousScroll) }

        val header = horizontal().apply {
            addView(iconButton(R.drawable.ic_arrow_left, "Back to Activity") { finish() })
            addView(text("Groups", 17f, bold = true), LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(10)
            })
            if (GroupSync.isConfigured(this@GroupsActivity) && groups.isNotEmpty()) {
                addView(button(if (week) "7 days" else "Today", filled = true) {
                    week = !week
                    loadLeaderboardOnly()
                })
            }
        }
        add(body, header)

        add(body, text("Reels leaderboard", 34f, bold = true).apply { isAccessibilityHeading = true }, 18)
        add(
            body,
            text(
                "Create or join a private group to compare daily Instagram Reels and YouTube Shorts counts. " +
                    "Only daily count and time totals are shared.",
                15f,
                muted
            ),
            6
        )

        if (!GroupSync.isConfigured(this@GroupsActivity)) {
            val card = vertical().apply {
                background = rounded(surface, 18)
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            add(card, text("Supabase connection needed", 18f, bold = true))
            add(
                card,
                text(
                    "Add SUPABASE_URL and SUPABASE_ANON_KEY in local.properties (and run supabase/schema.sql), " +
                        "or enter your project URL & publishable key below to test right away.",
                    14f,
                    muted
                ),
                8
            )
            add(card, button("Connect Supabase", filled = true, action = ::showConnectSupabaseDialog), 12)
            add(body, card, 16)
            return@with
        }

        val profileRow = horizontal().apply {
            background = rounded(surface, 14)
            setPadding(dp(14), dp(10), dp(12), dp(10))
        }
        val nameCol = vertical().apply {
            add(this, text("Your display name", 12f, muted))
            add(this, text(GroupSync.displayName(this@GroupsActivity), 16f, bold = true), 2)
        }
        profileRow.addView(nameCol, LinearLayout.LayoutParams(0, -2, 1f))
        profileRow.addView(button("Edit name", action = ::showEditNameDialog))
        add(body, profileRow, 16)

        val actions = horizontal()
        actions.addView(button("Create group", filled = true, action = ::showCreateGroupDialog), LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(button("Join with code", action = ::showJoinGroupDialog), LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(10)
        })
        add(body, actions, 12)

        if (!GroupSync.isBuiltInConfig()) {
            add(body, button("Change Supabase project", action = ::showConnectSupabaseDialog), 8)
        }

        errorMessage?.let { msg ->
            add(body, text(msg, 14f, android.graphics.Color.parseColor("#E58372")), 10)
        }
        statusMessage?.let { msg ->
            add(body, text(msg, 14f, muted), 8)
        }

        val selected = groups.firstOrNull { it.id == GroupSync.selectedGroupId(this@GroupsActivity) } ?: groups.firstOrNull()
        if (selected == null) {
            val emptyCard = vertical().apply {
                background = rounded(surface, 18)
                setPadding(dp(18), dp(18), dp(18), dp(18))
            }
            add(emptyCard, text("No groups yet", 18f, bold = true))
            add(emptyCard, text("Create a group and share its 6-character invite code, or join a friend's group.", 14f, muted), 6)
            add(body, emptyCard, 18)
            return@with
        }

        if (groups.size > 1) {
            add(body, button("Group: ${selected.name} ▾") {
                PopupMenu(this@GroupsActivity, body).apply {
                    groups.forEach { group ->
                        menu.add(group.name).setOnMenuItemClickListener {
                            GroupSync.setSelectedGroupId(this@GroupsActivity, group.id)
                            loadLeaderboardOnly()
                            true
                        }
                    }
                    show()
                }
            }, 14)
        }

        val groupCard = vertical().apply {
            background = rounded(panel, 18, edge)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        add(groupCard, text(selected.name, 20f, panelInk, bold = true))
        add(groupCard, text("Invite code: ${selected.inviteCode}", 15f, panelAccent, bold = true, mono = true), 6)
        val groupBtns = horizontal()
        groupBtns.addView(button("Share code", filled = true) { shareInviteCode(selected) }, LinearLayout.LayoutParams(0, -2, 1f))
        groupBtns.addView(button("Copy") { copyInviteCode(selected) }, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(8)
        })
        groupBtns.addView(button("Leave") { confirmLeaveGroup(selected) }, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = dp(8)
        })
        add(groupCard, groupBtns, 12)
        add(body, groupCard, 16)

        val metricToggle = horizontal()
        metricToggle.addView(
            button("Reels & Shorts", filled = metricMode == MetricMode.VIDEOS) {
                if (metricMode != MetricMode.VIDEOS) {
                    metricMode = MetricMode.VIDEOS
                    render(keepScroll = true)
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        metricToggle.addView(
            button("All scrolls", filled = metricMode == MetricMode.ALL_SCROLLS) {
                if (metricMode != MetricMode.ALL_SCROLLS) {
                    metricMode = MetricMode.ALL_SCROLLS
                    render(keepScroll = true)
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) }
        )
        metricToggle.addView(
            button("App time", filled = metricMode == MetricMode.TIME) {
                if (metricMode != MetricMode.TIME) {
                    metricMode = MetricMode.TIME
                    render(keepScroll = true)
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) }
        )
        add(body, metricToggle, 14)

        if (!BuildConfig.FEED_TRACKING && metricMode != MetricMode.TIME) {
            add(
                body,
                text(
                    "You're on the Usage edition (screen time only). Install the Full edition to sync Reels, Shorts, and feed scrolls, or switch to App time.",
                    13f,
                    muted
                ),
                8
            )
        }

        val sorted = when (metricMode) {
            MetricMode.VIDEOS -> entries.sortedWith(
                compareByDescending<LeaderboardEntry> { it.totalVideosSeen }
                    .thenByDescending { it.totalTimeMs }
                    .thenBy { it.displayName }
            )
            MetricMode.ALL_SCROLLS -> entries.sortedWith(
                compareByDescending<LeaderboardEntry> { it.totalFeedSeen }
                    .thenByDescending { it.allAppsTimeMs }
                    .thenBy { it.displayName }
            )
            MetricMode.TIME -> entries.sortedWith(
                compareByDescending<LeaderboardEntry> { it.allAppsTimeMs }
                    .thenBy { it.displayName }
            )
        }

        if (loading && sorted.isEmpty()) {
            add(body, text("Loading leaderboard…", 15f, muted), 14)
        } else if (sorted.isEmpty()) {
            add(body, text("No synced stats yet for this range. Tap Sync now below.", 15f, muted), 14)
        } else {
            val numbers = NumberFormat.getIntegerInstance()
            val myUid = GroupSync.userId(this@GroupsActivity)
            sorted.forEachIndexed { index, entry ->
                val isSelf = myUid != null && entry.userId == myUid
                val row = horizontal().apply {
                    background = rounded(if (isSelf) surface else panel, 14, if (index == 0) accent else edge)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
                row.addView(
                    text("#${index + 1}", 16f, if (index == 0) panelAccent else muted, bold = true, mono = true),
                    LinearLayout.LayoutParams(dp(40), -2)
                )
                val info = vertical()
                val label = if (isSelf) "${entry.displayName} (You)" else entry.displayName
                add(info, text(label, 16f, bold = isSelf || index == 0))
                val breakdown = when (metricMode) {
                    MetricMode.VIDEOS ->
                        "${numbers.format(entry.igReelsSeen)} IG Reels · ${numbers.format(entry.ytShortsSeen)} YT Shorts"
                    MetricMode.ALL_SCROLLS ->
                        "${numbers.format(entry.igReelsSeen)} IG · ${numbers.format(entry.ytShortsSeen)} YT · ${numbers.format(entry.xScrollsSeen)} X · ${numbers.format(entry.redditScrollsSeen)} Reddit"
                    MetricMode.TIME ->
                        "IG ${duration(entry.igTimeMs)} · YT ${duration(entry.ytTimeMs)}"
                }
                add(info, text(breakdown, 13f, muted), 3)
                row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                val primary = when (metricMode) {
                    MetricMode.VIDEOS -> numbers.format(entry.totalVideosSeen)
                    MetricMode.ALL_SCROLLS -> numbers.format(entry.totalFeedSeen)
                    MetricMode.TIME -> duration(entry.allAppsTimeMs)
                }
                row.addView(text(primary, 18f, if (index == 0) panelAccent else ink, bold = true, mono = true))
                add(body, row, 8)
            }
        }

        add(
            body,
            button(if (loading) "Syncing…" else "Sync my stats now", filled = true) {
                if (!loading) refreshAll(syncStats = true)
            }.apply { isEnabled = !loading },
            16
        )
    }

    private fun refreshAll(syncStats: Boolean) {
        if (loading) return
        loading = true
        errorMessage = null
        render(keepScroll = true)
        worker.execute {
            if (syncStats) {
                val syncResult = GroupSync.syncRecentStats(applicationContext)
                if (syncResult is SyncOutcome.Err) {
                    runOnUiThread {
                        if (!isDestroyed) {
                            loading = false
                            errorMessage = syncResult.message
                            render(keepScroll = true)
                        }
                    }
                    return@execute
                }
            }
            when (val listed = GroupSync.listGroups(applicationContext)) {
                is SyncOutcome.Err -> runOnUiThread {
                    if (!isDestroyed) {
                        loading = false
                        errorMessage = listed.message
                        render(keepScroll = true)
                    }
                }
                is SyncOutcome.Ok -> {
                    val fetchedGroups = listed.value
                    val selectedId = GroupSync.selectedGroupId(applicationContext) ?: fetchedGroups.firstOrNull()?.id
                    val today = LocalDate.now()
                    val from = if (week) today.minusDays(6) else today
                    val board = if (selectedId != null) {
                        GroupSync.fetchLeaderboard(applicationContext, selectedId, from, today)
                    } else {
                        SyncOutcome.Ok(emptyList())
                    }
                    runOnUiThread {
                        if (!isDestroyed) {
                            loading = false
                            groups = fetchedGroups
                            when (board) {
                                is SyncOutcome.Ok -> {
                                    entries = board.value
                                    statusMessage = if (syncStats) "Synced just now." else null
                                }
                                is SyncOutcome.Err -> errorMessage = board.message
                            }
                            render(keepScroll = true)
                        }
                    }
                }
            }
        }
    }

    private fun loadLeaderboardOnly() {
        val selectedId = GroupSync.selectedGroupId(this) ?: groups.firstOrNull()?.id ?: return
        loading = true
        errorMessage = null
        render(keepScroll = true)
        worker.execute {
            val today = LocalDate.now()
            val from = if (week) today.minusDays(6) else today
            val board = GroupSync.fetchLeaderboard(applicationContext, selectedId, from, today)
            runOnUiThread {
                if (!isDestroyed) {
                    loading = false
                    when (board) {
                        is SyncOutcome.Ok -> entries = board.value
                        is SyncOutcome.Err -> errorMessage = board.message
                    }
                    render(keepScroll = true)
                }
            }
        }
    }

    private fun showConnectSupabaseDialog() {
        val box = style.vertical().apply { setPadding(style.dp(20), style.dp(12), style.dp(20), style.dp(4)) }
        val urlInput = EditText(this).apply {
            hint = "https://xxxxx.supabase.co"
            setText(GroupSync.supabaseUrl(this@GroupsActivity))
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val keyInput = EditText(this).apply {
            hint = "Supabase anon / publishable key"
            setText(GroupSync.supabaseAnonKey(this@GroupsActivity))
        }
        style.add(box, style.text("Project URL", 14f, bold = true))
        style.add(box, urlInput, 4)
        style.add(box, style.text("Anon / Publishable Key", 14f, bold = true), 12)
        style.add(box, keyInput, 4)
        AlertDialog.Builder(this)
            .setTitle("Connect Supabase")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val url = urlInput.text.toString().trim().trimEnd('/')
                val key = keyInput.text.toString().trim()
                if (!GroupSync.isSafeSupabaseUrl(url) || key.isBlank()) {
                    errorMessage = "Enter a valid https:// Supabase URL and anon key."
                    render(keepScroll = true)
                } else {
                    GroupSync.setCustomConfig(this, url, key)
                    errorMessage = null
                    statusMessage = "Supabase connected."
                    render(keepScroll = true)
                    if (GroupSync.hasSession(this)) refreshAll(syncStats = true)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditNameDialog() {
        val input = EditText(this).apply {
            hint = "Your name (max 24 chars)"
            setText(GroupSync.displayName(this@GroupsActivity))
            filters = arrayOf(InputFilter.LengthFilter(24))
        }
        val box = style.vertical().apply { setPadding(style.dp(20), style.dp(12), style.dp(20), style.dp(4)) }
        style.add(box, input)
        AlertDialog.Builder(this)
            .setTitle("Display name")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val raw = input.text.toString()
                loading = true
                errorMessage = null
                render(keepScroll = true)
                worker.execute {
                    val result = GroupSync.updateProfileName(applicationContext, raw)
                    runOnUiThread {
                        if (!isDestroyed) {
                            loading = false
                            when (result) {
                                is SyncOutcome.Ok -> {
                                    statusMessage = "Name updated to ${result.value}."
                                    refreshAll(syncStats = false)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = result.message
                                    render(keepScroll = true)
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCreateGroupDialog() {
        val box = style.vertical().apply { setPadding(style.dp(20), style.dp(12), style.dp(20), style.dp(4)) }
        val groupInput = EditText(this).apply {
            hint = "Group name (e.g. Hostel Squad)"
            filters = arrayOf(InputFilter.LengthFilter(32))
        }
        val nameInput = EditText(this).apply {
            hint = "Your name"
            setText(GroupSync.displayName(this@GroupsActivity))
            filters = arrayOf(InputFilter.LengthFilter(24))
        }
        style.add(box, style.text("Group name", 14f, bold = true))
        style.add(box, groupInput, 4)
        style.add(box, style.text("Your display name", 14f, bold = true), 12)
        style.add(box, nameInput, 4)
        AlertDialog.Builder(this)
            .setTitle("Create group")
            .setView(box)
            .setPositiveButton("Create") { _, _ ->
                val groupName = groupInput.text.toString()
                val memberName = nameInput.text.toString()
                loading = true
                errorMessage = null
                render(keepScroll = true)
                worker.execute {
                    val res = GroupSync.createGroup(applicationContext, groupName, memberName)
                    runOnUiThread {
                        if (!isDestroyed) {
                            loading = false
                            when (res) {
                                is SyncOutcome.Ok -> {
                                    statusMessage = "Created '${res.value.name}' — code ${res.value.inviteCode}"
                                    groups = GroupSync.cachedGroups(this)
                                    refreshAll(syncStats = false)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = res.message
                                    render(keepScroll = true)
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showJoinGroupDialog() {
        val box = style.vertical().apply { setPadding(style.dp(20), style.dp(12), style.dp(20), style.dp(4)) }
        val codeInput = EditText(this).apply {
            hint = "6-character invite code"
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(6))
        }
        val nameInput = EditText(this).apply {
            hint = "Your name"
            setText(GroupSync.displayName(this@GroupsActivity))
            filters = arrayOf(InputFilter.LengthFilter(24))
        }
        style.add(box, style.text("Invite code", 14f, bold = true))
        style.add(box, codeInput, 4)
        style.add(box, style.text("Your display name", 14f, bold = true), 12)
        style.add(box, nameInput, 4)
        AlertDialog.Builder(this)
            .setTitle("Join group")
            .setView(box)
            .setPositiveButton("Join") { _, _ ->
                val code = codeInput.text.toString()
                val memberName = nameInput.text.toString()
                loading = true
                errorMessage = null
                render(keepScroll = true)
                worker.execute {
                    val res = GroupSync.joinGroup(applicationContext, code, memberName)
                    runOnUiThread {
                        if (!isDestroyed) {
                            loading = false
                            when (res) {
                                is SyncOutcome.Ok -> {
                                    statusMessage = "Joined '${res.value.name}'."
                                    groups = GroupSync.cachedGroups(this)
                                    refreshAll(syncStats = false)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = res.message
                                    render(keepScroll = true)
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmLeaveGroup(group: UserGroup) {
        AlertDialog.Builder(this)
            .setTitle("Leave ${group.name}?")
            .setMessage("Your rank will be removed from this group's leaderboard.")
            .setPositiveButton("Leave") { _, _ ->
                loading = true
                errorMessage = null
                render(keepScroll = true)
                worker.execute {
                    val res = GroupSync.leaveGroup(applicationContext, group.id)
                    runOnUiThread {
                        if (!isDestroyed) {
                            loading = false
                            when (res) {
                                is SyncOutcome.Ok -> {
                                    groups = GroupSync.cachedGroups(this)
                                    entries = emptyList()
                                    statusMessage = "Left '${group.name}'."
                                    if (groups.isNotEmpty()) refreshAll(syncStats = false)
                                    else render(keepScroll = true)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = res.message
                                    render(keepScroll = true)
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun shareInviteCode(group: UserGroup) {
        val text = "Join my Reels leaderboard group '${group.name}' in Just One More! Invite code: ${group.inviteCode}"
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text),
                "Share invite code"
            )
        )
    }

    private fun copyInviteCode(group: UserGroup) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Invite code", group.inviteCode))
        Toast.makeText(this, "Copied ${group.inviteCode}", Toast.LENGTH_SHORT).show()
    }
}
