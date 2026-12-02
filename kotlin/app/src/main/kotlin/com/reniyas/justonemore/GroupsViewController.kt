package com.reniyas.justonemore

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Toast
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.Executors

internal class GroupsViewController(
    private val activity: Activity,
    private val style: ScreenStyle,
    private val onRequestRender: (keepScroll: Boolean) -> Unit
) {
    private val appContext = activity.applicationContext
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val numbers = NumberFormat.getIntegerInstance()

    private var groups: List<UserGroup> = emptyList()
    private var entries: List<LeaderboardEntry> = emptyList()
    private var inspectedEntry: LeaderboardEntry? = null
    private var inspectedRows: List<MemberDailyRow> = emptyList()
    private var inspectedLoading = false

    private var week = false
    private var metricOverride: GroupMetric? = null
    private var loading = false
    private var realtimeConnected = false
    private var errorMessage: String? = null
    private var statusMessage: String? = null
    private var started = false
    private var pendingRealtimeRefresh = false

    private var realtime: SupabaseRealtime? = null

    private val realtimeDebounce = Runnable {
        pendingRealtimeRefresh = false
        if (started && !loading) {
            refreshAll(syncStats = false, quiet = true)
        }
    }

    private val fallbackPoll = object : Runnable {
        override fun run() {
            if (!started) return
            if (!loading && !realtimeConnected && groups.isNotEmpty()) {
                refreshAll(syncStats = false, quiet = true)
            }
            main.postDelayed(this, 10_000L)
        }
    }

    val hasOpenDetail: Boolean get() = inspectedEntry != null

    fun closeDetail(): Boolean {
        if (inspectedEntry == null) return false
        inspectedEntry = null
        inspectedRows = emptyList()
        inspectedLoading = false
        onRequestRender(false)
        return true
    }

    fun start() {
        if (started) return
        started = true
        loadCacheSnapshot()
        if (GroupSync.isConfigured(appContext)) {
            if (GroupSync.hasSession(appContext) || groups.isNotEmpty()) {
                refreshAll(syncStats = true, quiet = groups.isNotEmpty())
            }
            startRealtime()
            main.removeCallbacks(fallbackPoll)
            main.postDelayed(fallbackPoll, 10_000L)
        }
    }

    fun stop() {
        started = false
        main.removeCallbacks(realtimeDebounce)
        main.removeCallbacks(fallbackPoll)
        realtime?.stop()
        realtime = null
    }

    fun destroy() {
        stop()
        worker.shutdownNow()
    }

    private fun startRealtime() {
        if (realtime != null || !GroupSync.hasSession(appContext)) return
        realtime = SupabaseRealtime(
            context = appContext,
            onStateChange = { connected ->
                if (realtimeConnected != connected) {
                    realtimeConnected = connected
                    if (started) onRequestRender(true)
                }
            },
            onChange = {
                if (!started) return@SupabaseRealtime
                main.removeCallbacks(realtimeDebounce)
                pendingRealtimeRefresh = true
                main.postDelayed(realtimeDebounce, 350L)
            }
        ).also { it.start() }
    }

    private fun loadCacheSnapshot() {
        groups = GroupSync.cachedGroups(appContext)
        val selected = currentGroup()
        entries = if (selected != null) {
            GroupSync.cachedLeaderboard(appContext, selected.id, week)
        } else {
            emptyList()
        }
        inspectedEntry?.let { entry ->
            inspectedEntry = entries.firstOrNull { it.userId == entry.userId } ?: entry
            if (selected != null) {
                val cachedMember = GroupSync.cachedMemberDetails(appContext, selected.id, entry.userId, true)
                if (cachedMember.isNotEmpty()) inspectedRows = cachedMember
            }
        }
    }

    private fun currentGroup(): UserGroup? {
        val selectedId = GroupSync.selectedGroupId(appContext)
        return groups.firstOrNull { it.id == selectedId } ?: groups.firstOrNull()
    }

    private fun effectiveMetric(group: UserGroup?): GroupMetric {
        val chosen = metricOverride ?: group?.defaultMetric ?: GroupMetric.ITEMS
        return if (!BuildConfig.FEED_TRACKING && chosen != GroupMetric.TIME) GroupMetric.TIME else chosen
    }

    fun renderInto(body: LinearLayout, showTitleHeading: Boolean = true) = with(style) {
        val detail = inspectedEntry
        val selected = currentGroup()
        if (detail != null && selected != null) {
            renderPlayerDetail(body, selected, detail)
            return@with
        }

        if (showTitleHeading) {
            val titleRow = horizontal()
            titleRow.addView(
                text("Groups", 34f, bold = true).apply { isAccessibilityHeading = true },
                LinearLayout.LayoutParams(0, -2, 1f)
            )
            if (GroupSync.isConfigured(appContext) && groups.isNotEmpty()) {
                titleRow.addView(liveStatusPill())
            }
            add(body, titleRow, 18)
            add(
                body,
                text(
                    "Compare daily scrolling, likes, and time inside private groups chosen by the host.",
                    14f,
                    muted
                ),
                4
            )
        }

        if (!GroupSync.isConfigured(appContext)) {
            renderSetupCard(body)
            return@with
        }

        renderGroupSwitcherAndActions(body, selected)

        errorMessage?.let { msg ->
            add(body, text(msg, 13f, Color.parseColor("#E58372")), 10)
        }
        statusMessage?.let { msg ->
            add(body, text(msg, 13f, muted), 6)
        }

        if (selected == null) {
            val emptyCard = vertical().apply {
                background = rounded(surface, 18)
                setPadding(dp(18), dp(18), dp(18), dp(18))
            }
            add(emptyCard, text("No groups yet", 18f, bold = true))
            add(
                emptyCard,
                text("Create a group, choose which apps count, and share the 6-character code.", 14f, muted),
                6
            )
            add(body, emptyCard, 14)
            return@with
        }

        renderActiveGroupCard(body, selected)
        renderFilterRow(body, selected)

        val metric = effectiveMetric(selected)
        val sorted = sortEntries(entries, selected, metric)

        if (loading && sorted.isEmpty()) {
            val loadingCard = vertical().apply {
                background = rounded(surface, 16)
                setPadding(dp(16), dp(18), dp(16), dp(18))
            }
            add(loadingCard, text("Syncing leaderboard…", 15f, muted))
            add(body, loadingCard, 12)
        } else if (sorted.isEmpty()) {
            val emptyBoard = vertical().apply {
                background = rounded(surface, 16)
                setPadding(dp(16), dp(18), dp(16), dp(18))
            }
            add(emptyBoard, text("Waiting for stats in this range.", 14f, muted))
            add(body, emptyBoard, 12)
        } else {
            if (sorted.size >= 2) {
                renderPodium(body, selected, sorted, metric)
            }
            renderLeaderboardTable(body, selected, sorted, metric)
        }
    }

    private fun ScreenStyle.liveStatusPill(): View {
        val lastMs = GroupSync.lastSyncMs(appContext)
        val label = when {
            loading -> "Syncing…"
            realtimeConnected -> "Live · Auto-synced"
            lastMs > 0L -> "Auto-synced ${relativeTime(lastMs)}"
            else -> "Auto-sync ON"
        }
        return horizontal().apply {
            background = rounded(surface, 999, edge)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            isFocusable = true
            contentDescription = "Refresh group leaderboard"
            setOnClickListener {
                if (!loading) refreshAll(syncStats = true, quiet = false)
            }
            addView(View(context).apply {
                background = rounded(if (loading) muted else accent, 999)
            }, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(6)
            })
            addView(text(label, 11f, ink, mono = true))
        }
    }

    private fun ScreenStyle.renderSetupCard(body: LinearLayout) {
        val card = vertical().apply {
            background = rounded(surface, 18)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        add(card, text("Supabase connection needed", 18f, bold = true))
        add(
            card,
            text(
                "Add SUPABASE_URL and SUPABASE_ANON_KEY in local.properties, or connect your Supabase URL & publishable key below.",
                14f,
                muted
            ),
            8
        )
        add(card, button("Connect Supabase", filled = true, action = ::showConnectSupabaseDialog), 12)
        add(body, card, 14)
    }

    private fun ScreenStyle.renderGroupSwitcherAndActions(body: LinearLayout, selected: UserGroup?) {
        val profileStrip = horizontal().apply {
            background = rounded(surface, 14)
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }
        val nameCol = vertical().apply {
            add(this, text("Playing as", 11f, muted))
            add(this, text(GroupSync.displayName(appContext), 15f, bold = true), 1)
        }
        profileStrip.addView(nameCol, LinearLayout.LayoutParams(0, -2, 1f))
        profileStrip.addView(button("Edit name", action = ::showEditNameDialog).apply {
            minHeight = dp(38)
            minimumHeight = dp(38)
            textSize = 13f
        })
        add(body, profileStrip, 12)

        val chipRow = horizontal()
        for (group in groups) {
            val active = selected?.id == group.id
            chipRow.addView(chip(group.name, active = active) {
                if (GroupSync.selectedGroupId(appContext) != group.id) {
                    GroupSync.setSelectedGroupId(appContext, group.id)
                    metricOverride = null
                    entries = GroupSync.cachedLeaderboard(appContext, group.id, week)
                    onRequestRender(false)
                    loadLeaderboardOnly()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        chipRow.addView(chip("+ Create", active = groups.isEmpty()) { showCreateGroupDialog() },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        chipRow.addView(chip("Join code", active = false) { showJoinGroupDialog() })

        val scroller = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        add(body, scroller, 12)
    }

    private fun ScreenStyle.renderActiveGroupCard(body: LinearLayout, selected: UserGroup) {
        val card = vertical().apply {
            background = rounded(panel, 18, edge)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val top = horizontal()
        val left = vertical()
        add(left, text("${selected.name} · ${entries.size} members", 18f, panelInk, bold = true))
        val codeLabel = text("Code ${selected.inviteCode}", 13f, panelAccent, bold = true, mono = true).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Copy invite code ${selected.inviteCode}"
            setOnClickListener { copyInviteCode(selected) }
        }
        add(left, codeLabel, 3)
        top.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("Share", filled = true) { shareInviteCode(selected) }.apply {
            minHeight = dp(38)
            minimumHeight = dp(38)
            textSize = 13f
        })
        add(card, top)

        val tags = horizontal()
        selected.trackedApps.forEachIndexed { idx, app ->
            val tag = text(shortAppName(app), 11f, ink, mono = true).apply {
                background = rounded(surface, 8, edge)
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }
            tags.addView(tag, LinearLayout.LayoutParams(-2, -2).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
        val tagScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(tags)
        }
        add(card, tagScroll, 10)

        val actions = horizontal()
        actions.addView(button("Copy code") { copyInviteCode(selected) }.apply {
            minHeight = dp(38)
            minimumHeight = dp(38)
            textSize = 13f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val myUid = GroupSync.userId(appContext)
        val isHost = myUid != null && entries.any { it.userId == myUid && it.role == "owner" }
        if (isHost) {
            actions.addView(button("Edit apps") { showEditGroupAppsDialog(selected) }.apply {
                minHeight = dp(38)
                minimumHeight = dp(38)
                textSize = 13f
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        }
        actions.addView(button("Leave group") { confirmLeaveGroup(selected) }.apply {
            minHeight = dp(38)
            minimumHeight = dp(38)
            textSize = 13f
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        if (!GroupSync.isBuiltInConfig()) {
            actions.addView(button("Supabase") { showConnectSupabaseDialog() }.apply {
                minHeight = dp(38)
                minimumHeight = dp(38)
                textSize = 13f
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }
        add(card, actions, 10)
        add(body, card, 12)
    }

    private fun ScreenStyle.renderFilterRow(body: LinearLayout, selected: UserGroup) {
        val metric = effectiveMetric(selected)
        val row = horizontal()
        row.addView(chip("Today", active = !week) {
            if (week) {
                week = false
                entries = GroupSync.cachedLeaderboard(appContext, selected.id, false)
                onRequestRender(true)
                loadLeaderboardOnly()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        row.addView(chip("7 days", active = week) {
            if (!week) {
                week = true
                entries = GroupSync.cachedLeaderboard(appContext, selected.id, true)
                onRequestRender(true)
                loadLeaderboardOnly()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })

        GroupMetric.entries.forEachIndexed { i, option ->
            row.addView(chip(option.label, active = metric == option) {
                metricOverride = option
                onRequestRender(true)
            }, LinearLayout.LayoutParams(-2, -2).apply {
                if (i > 0) marginStart = dp(6)
            })
        }
        val scroller = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        add(body, scroller, 12)
    }

    private fun ScreenStyle.renderPodium(
        body: LinearLayout,
        group: UserGroup,
        sorted: List<LeaderboardEntry>,
        metric: GroupMetric
    ) {
        val myUid = GroupSync.userId(appContext)
        val order = if (sorted.size >= 3) listOf(1, 0, 2) else listOf(1, 0)
        val podium = horizontal().apply { gravity = Gravity.BOTTOM }

        order.forEachIndexed { slotIdx, rankIndex ->
            val entry = sorted[rankIndex]
            val isFirst = rankIndex == 0
            val isSelf = myUid != null && entry.userId == myUid
            val card = vertical().apply {
                background = rounded(
                    if (isFirst) panel else surface,
                    16,
                    if (isFirst) accent else edge
                )
                setPadding(dp(8), dp(if (isFirst) 14 else 10), dp(8), dp(10))
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                setOnClickListener { openPlayerDetail(group, entry) }
            }
            val rankView = text(
                if (isFirst) "#1 LEADER" else "#${rankIndex + 1}",
                10f,
                if (isFirst) accentInk else muted,
                bold = true,
                mono = true
            ).apply {
                gravity = Gravity.CENTER
                if (isFirst) {
                    background = rounded(accent, 999)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }
            }
            card.addView(rankView)
            val name = if (isSelf) "You" else entry.displayName
            card.addView(text(name, 13f, if (isFirst) panelInk else ink, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
            val bigValue = metricValueText(entry, group, metric)
            card.addView(text(
                bigValue,
                if (isFirst) 18f else 15f,
                if (isFirst) panelAccent else ink,
                bold = true,
                mono = true
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
            })
            val sub = "${numbers.format(entry.likesFor(group.trackedApps))} likes · ${duration(entry.timeFor(group.trackedApps))}"
            card.addView(text(sub, 10f, if (isFirst) panelMuted else muted).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })

            podium.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (slotIdx > 0) marginStart = dp(8)
            })
        }
        add(body, podium, 14)
    }

    private fun ScreenStyle.renderLeaderboardTable(
        body: LinearLayout,
        group: UserGroup,
        sorted: List<LeaderboardEntry>,
        metric: GroupMetric
    ) {
        val myUid = GroupSync.userId(appContext)
        val table = vertical().apply {
            background = rounded(panel, 16, edge)
        }

        val head = horizontal().apply {
            background = rounded(surface, 15)
            setPadding(dp(12), dp(8), dp(10), dp(8))
        }
        head.addView(text("#", 10f, muted, bold = true, mono = true), LinearLayout.LayoutParams(dp(26), -2))
        head.addView(text("PLAYER", 10f, muted, bold = true, mono = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(rightHeader("ITEMS", metric == GroupMetric.ITEMS), LinearLayout.LayoutParams(dp(50), -2))
        head.addView(rightHeader("LIKES", metric == GroupMetric.LIKES), LinearLayout.LayoutParams(dp(44), -2))
        head.addView(rightHeader("TIME", metric == GroupMetric.TIME), LinearLayout.LayoutParams(dp(54), -2))
        head.addView(View(activity), LinearLayout.LayoutParams(dp(16), dp(1)))
        add(table, head)
        divide(table)

        sorted.forEachIndexed { index, entry ->
            val isSelf = myUid != null && entry.userId == myUid
            val row = horizontal().apply {
                minimumHeight = dp(52)
                background = ripple(if (isSelf) surface else Color.TRANSPARENT, 0)
                setPadding(dp(12), dp(10), dp(10), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { openPlayerDetail(group, entry) }
            }
            val rankColor = if (index == 0) panelAccent else muted
            row.addView(
                text("${index + 1}", 13f, rankColor, bold = index == 0, mono = true),
                LinearLayout.LayoutParams(dp(26), -2)
            )
            val playerCol = vertical()
            val label = if (isSelf) "${entry.displayName} (You)" else entry.displayName
            playerCol.addView(text(label, 14f, panelInk, bold = isSelf || index == 0).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (entry.role == "owner") {
                playerCol.addView(text("Host", 10f, panelMuted), LinearLayout.LayoutParams(-2, -2))
            }
            row.addView(playerCol, LinearLayout.LayoutParams(0, -2, 1f))

            val itemsText = numbers.format(entry.itemsFor(group.trackedApps))
            val likesText = numbers.format(entry.likesFor(group.trackedApps))
            val timeText = duration(entry.timeFor(group.trackedApps))
            row.addView(rightCell(itemsText, metric == GroupMetric.ITEMS || index == 0), LinearLayout.LayoutParams(dp(50), -2))
            row.addView(rightCell(likesText, metric == GroupMetric.LIKES), LinearLayout.LayoutParams(dp(44), -2))
            row.addView(rightCell(timeText, metric == GroupMetric.TIME), LinearLayout.LayoutParams(dp(54), -2))
            row.addView(icon(R.drawable.ic_chevron_right, 16, muted).apply {
                (layoutParams as LinearLayout.LayoutParams).marginStart = dp(2)
            })
            add(table, row)
            if (index < sorted.lastIndex) divide(table)
        }

        add(body, table, 12)
        add(body, text("Tap any player row for their app breakdown and 7-day trend.", 12f, muted), 8)
    }

    private fun ScreenStyle.renderPlayerDetail(
        body: LinearLayout,
        group: UserGroup,
        entry: LeaderboardEntry
    ) {
        val rank = sortEntries(entries, group, effectiveMetric(group))
            .indexOfFirst { it.userId == entry.userId }
            .let { if (it >= 0) "#${it + 1} " else "" }

        val topBar = horizontal()
        topBar.addView(button("← ${group.name}") { closeDetail() }.apply {
            minHeight = dp(40)
            minimumHeight = dp(40)
            textSize = 13f
        })
        topBar.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        val syncedLabel = entry.lastSyncedAt?.let { formatTimestampAgo(it) } ?: "Auto-synced"
        topBar.addView(text(syncedLabel, 11f, muted, mono = true))
        add(body, topBar, 6)

        val roleTag = if (entry.role == "owner") " · Host" else ""
        add(body, text("$rank${entry.displayName}$roleTag", 30f, bold = true), 16)
        add(
            body,
            text("${if (week) "Last 7 days" else "Today"} across ${group.trackedApps.size} group apps", 14f, muted),
            4
        )

        val pair = horizontal()
        val itemsCard = vertical().apply {
            background = rounded(surface, 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        add(itemsCard, text("TOTAL ITEMS", 11f, muted, bold = true, mono = true))
        add(itemsCard, text(numbers.format(entry.itemsFor(group.trackedApps)), 28f, ink, mono = true), 4)
        pair.addView(itemsCard, LinearLayout.LayoutParams(0, -2, 1f))

        val timeCard = vertical().apply {
            background = rounded(panel, 16, edge)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        add(timeCard, text("LIKES & TIME", 11f, panelMuted, bold = true, mono = true))
        add(
            timeCard,
            text(
                "${numbers.format(entry.likesFor(group.trackedApps))} · ${duration(entry.timeFor(group.trackedApps))}",
                20f,
                panelAccent,
                mono = true
            ),
            6
        )
        pair.addView(timeCard, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        add(body, pair, 14)

        add(body, text("Last 7 days (app time)", 18f, bold = true), 20)
        val today = LocalDate.now()
        val firstDay = today.minusDays(6)
        val byDay = inspectedRows
            .filter { it.app in group.trackedApps }
            .groupBy { it.day }
        val chartDays = List(7) { offset ->
            val d = firstDay.plusDays(offset.toLong())
            val ms = byDay[d]?.sumOf { it.timeMs }
            DayUsage(d, ms)
        }
        val activeDays = chartDays.count { (it.milliseconds ?: 0L) > 0L }
        if (activeDays > 0) {
            val totalWeekMs = chartDays.sumOf { it.milliseconds ?: 0L }
            val bestMs = chartDays.maxOfOrNull { it.milliseconds ?: 0L } ?: 0L
            add(
                body,
                text(
                    "7d Avg ${duration(totalWeekMs / activeDays)}/day · Peak ${duration(bestMs)}",
                    13f,
                    muted,
                    mono = true
                ),
                4
            )
        }
        if (inspectedLoading && chartDays.all { it.milliseconds == null }) {
            add(body, text("Loading 7-day trend…", 14f, muted), 8)
        } else if (chartDays.any { it.milliseconds != null && it.milliseconds > 0L }) {
            add(body, WeekChart(style, chartDays), 10)
        } else {
            add(body, text("7-day chart appears once daily history is synced.", 14f, muted), 8)
        }

        add(body, text("By app", 18f, bold = true), 18)
        val appSummary = buildAppBreakdown(group, entry)
        val listCard = vertical().apply {
            background = rounded(panel, 16, edge)
        }
        appSummary.forEachIndexed { idx, rowData ->
            val appRow = horizontal().apply {
                minimumHeight = dp(58)
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            rowData.app.iconResource?.let { resId ->
                appRow.addView(icon(resId, 20).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
                })
            }
            val info = vertical()
            add(info, text(rowData.app.reportTitle, 15f, panelInk, bold = true))
            val unit = rowData.app.capItemUnit() ?: "Items"
            val sub = if (rowData.app.counter != null) {
                "${numbers.format(rowData.seen)} $unit · ${numbers.format(rowData.likes)} likes"
            } else {
                "Screen time tracked"
            }
            add(info, text(sub, 12f, panelMuted), 2)
            appRow.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            appRow.addView(text(duration(rowData.timeMs), 14f, panelInk, mono = true))
            add(listCard, appRow)
            if (idx < appSummary.lastIndex) divide(listCard)
        }
        add(body, listCard, 8)
    }

    private data class AppBreakdown(
        val app: TrackedApp,
        val seen: Long,
        val likes: Long,
        val timeMs: Long
    )

    private fun buildAppBreakdown(group: UserGroup, entry: LeaderboardEntry): List<AppBreakdown> {
        val today = LocalDate.now()
        val from = if (week) today.minusDays(6) else today
        val rangedRows = inspectedRows.filter { !it.day.isBefore(from) && !it.day.isAfter(today) }
        val mapByApp = rangedRows.groupBy { it.app }
        return group.trackedApps.map { app ->
            val rows = mapByApp[app].orEmpty()
            if (rows.isNotEmpty()) {
                AppBreakdown(
                    app = app,
                    seen = rows.sumOf { it.seen },
                    likes = rows.sumOf { it.likes },
                    timeMs = rows.sumOf { it.timeMs }
                )
            } else {
                when (app) {
                    TrackedApp.INSTAGRAM -> AppBreakdown(app, entry.igReelsSeen, 0L, entry.igTimeMs)
                    TrackedApp.YOUTUBE -> AppBreakdown(app, entry.ytShortsSeen, 0L, entry.ytTimeMs)
                    TrackedApp.FACEBOOK -> AppBreakdown(app, entry.fbReelsSeen, 0L, entry.fbTimeMs)
                    TrackedApp.X -> AppBreakdown(app, entry.xScrollsSeen, 0L, entry.xTimeMs)
                    TrackedApp.REDDIT -> AppBreakdown(app, entry.redditScrollsSeen, 0L, entry.redditTimeMs)
                    else -> AppBreakdown(app, 0L, 0L, 0L)
                }
            }
        }.sortedWith(compareByDescending<AppBreakdown> { it.timeMs }.thenByDescending { it.seen }.thenBy { it.app.title })
    }

    private fun openPlayerDetail(group: UserGroup, entry: LeaderboardEntry) {
        inspectedEntry = entry
        inspectedRows = GroupSync.cachedMemberDetails(appContext, group.id, entry.userId, true)
        inspectedLoading = true
        onRequestRender(false)
        worker.execute {
            val today = LocalDate.now()
            val res = GroupSync.fetchMemberDetails(
                context = appContext,
                groupId = group.id,
                memberUserId = entry.userId,
                from = today.minusDays(6),
                until = today,
                week = true
            )
            activity.runOnUiThread {
                if (!activity.isDestroyed && inspectedEntry?.userId == entry.userId) {
                    inspectedLoading = false
                    if (res is SyncOutcome.Ok) {
                        inspectedRows = res.value
                    }
                    onRequestRender(true)
                }
            }
        }
    }

    private fun ScreenStyle.rightHeader(label: String, active: Boolean) =
        text(label, 10f, if (active) panelAccent else muted, bold = true, mono = true).apply {
            gravity = Gravity.END
        }

    private fun ScreenStyle.rightCell(value: String, emphasize: Boolean) =
        text(value, 13f, if (emphasize) panelInk else panelMuted, bold = emphasize, mono = true).apply {
            gravity = Gravity.END
        }

    private fun ScreenStyle.chip(label: String, active: Boolean, onClick: () -> Unit): View =
        text(label, 12f, if (active) accentInk else ink, bold = active).apply {
            background = ripple(if (active) accent else surface, 999)
            if (!active) {
                background = rounded(surface, 999, edge)
            }
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun metricValueText(entry: LeaderboardEntry, group: UserGroup, metric: GroupMetric): String = when (metric) {
        GroupMetric.ITEMS -> numbers.format(entry.itemsFor(group.trackedApps))
        GroupMetric.LIKES -> numbers.format(entry.likesFor(group.trackedApps))
        GroupMetric.TIME -> duration(entry.timeFor(group.trackedApps))
    }

    private fun sortEntries(
        list: List<LeaderboardEntry>,
        group: UserGroup,
        metric: GroupMetric
    ): List<LeaderboardEntry> = when (metric) {
        GroupMetric.ITEMS -> list.sortedWith(
            compareByDescending<LeaderboardEntry> { it.itemsFor(group.trackedApps) }
                .thenByDescending { it.timeFor(group.trackedApps) }
                .thenBy { it.displayName }
        )
        GroupMetric.LIKES -> list.sortedWith(
            compareByDescending<LeaderboardEntry> { it.likesFor(group.trackedApps) }
                .thenByDescending { it.itemsFor(group.trackedApps) }
                .thenBy { it.displayName }
        )
        GroupMetric.TIME -> list.sortedWith(
            compareByDescending<LeaderboardEntry> { it.timeFor(group.trackedApps) }
                .thenByDescending { it.itemsFor(group.trackedApps) }
                .thenBy { it.displayName }
        )
    }

    private fun shortAppName(app: TrackedApp): String = when (app) {
        TrackedApp.INSTAGRAM -> "IG Reels"
        TrackedApp.FACEBOOK -> "FB"
        TrackedApp.YOUTUBE -> "YT Shorts"
        TrackedApp.X -> "X"
        TrackedApp.REDDIT -> "Reddit"
        TrackedApp.TIKTOK -> "TikTok"
        TrackedApp.SNAPCHAT -> "Snap"
        TrackedApp.THREADS -> "Threads"
    }

    private fun relativeTime(timestampMs: Long): String {
        val sec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            sec < 10L -> "now"
            sec < 60L -> "${sec}s ago"
            sec < 3600L -> "${sec / 60L}m ago"
            else -> "${sec / 3600L}h ago"
        }
    }

    private fun formatTimestampAgo(iso: String): String = try {
        val instant = Instant.parse(iso)
        "Synced ${relativeTime(instant.toEpochMilli())}"
    } catch (_: RuntimeException) {
        "Auto-synced"
    }

    fun refreshAll(syncStats: Boolean, quiet: Boolean = false) {
        if (loading) return
        loading = true
        errorMessage = null
        if (!quiet) statusMessage = null
        onRequestRender(true)
        worker.execute {
            val selectedId = GroupSync.selectedGroupId(appContext)
            val snap = GroupSync.refreshSnapshotFast(appContext, selectedId, week, syncStats)
            activity.runOnUiThread {
                if (!activity.isDestroyed) {
                    loading = false
                    when (snap) {
                        is SyncOutcome.Err -> errorMessage = snap.message
                        is SyncOutcome.Ok -> {
                            val previousIds = entries.mapTo(mutableSetOf()) { it.userId }
                            val previousGroupId = currentGroup()?.id
                            groups = snap.value.groups
                            entries = snap.value.entries
                            val newGroupId = snap.value.selectedGroup?.id
                            if (previousIds.isNotEmpty() && previousGroupId == newGroupId) {
                                val newcomers = entries.filter { it.userId !in previousIds }
                                if (newcomers.size == 1) {
                                    statusMessage = "${newcomers.first().displayName} just joined!"
                                } else if (newcomers.size > 1) {
                                    statusMessage = "${newcomers.size} new members joined!"
                                } else if (snap.value.syncError == null) {
                                    statusMessage = null
                                }
                            } else {
                                statusMessage = snap.value.syncError?.let { "Could not upload local stats: $it" }
                            }
                            inspectedEntry?.let { open ->
                                inspectedEntry = entries.firstOrNull { it.userId == open.userId } ?: open
                            }
                            startRealtime()
                        }
                    }
                    onRequestRender(true)
                }
            }
        }
    }

    private fun loadLeaderboardOnly() {
        val selected = currentGroup() ?: return
        loading = true
        errorMessage = null
        onRequestRender(true)
        worker.execute {
            val today = LocalDate.now()
            val from = if (week) today.minusDays(6) else today
            val board = GroupSync.fetchLeaderboard(appContext, selected.id, from, today, week)
            activity.runOnUiThread {
                if (!activity.isDestroyed) {
                    loading = false
                    when (board) {
                        is SyncOutcome.Ok -> {
                            entries = board.value
                            inspectedEntry?.let { open ->
                                inspectedEntry = entries.firstOrNull { it.userId == open.userId } ?: open
                            }
                        }
                        is SyncOutcome.Err -> errorMessage = board.message
                    }
                    onRequestRender(true)
                }
            }
        }
    }

    private fun showConnectSupabaseDialog() = with(style) {
        val box = vertical().apply { setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val urlInput = EditText(activity).apply {
            hint = "https://xxxxx.supabase.co"
            setText(GroupSync.supabaseUrl(appContext))
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val keyInput = EditText(activity).apply {
            hint = "Supabase anon / publishable key"
            setText(GroupSync.supabaseAnonKey(appContext))
        }
        add(box, text("Project URL", 14f, bold = true))
        add(box, urlInput, 4)
        add(box, text("Anon / Publishable Key", 14f, bold = true), 12)
        add(box, keyInput, 4)
        AlertDialog.Builder(activity)
            .setTitle("Connect Supabase")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val url = urlInput.text.toString().trim().trimEnd('/')
                val key = keyInput.text.toString().trim()
                if (!GroupSync.isSafeSupabaseUrl(url) || key.isBlank()) {
                    errorMessage = "Enter a valid https:// Supabase URL and anon key."
                    onRequestRender(true)
                } else {
                    GroupSync.setCustomConfig(appContext, url, key)
                    errorMessage = null
                    statusMessage = "Supabase connected."
                    onRequestRender(true)
                    startRealtime()
                    if (GroupSync.hasSession(appContext)) refreshAll(syncStats = true)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditNameDialog() = with(style) {
        val input = EditText(activity).apply {
            hint = "Your name (max 24 chars)"
            setText(GroupSync.displayName(appContext))
            filters = arrayOf(InputFilter.LengthFilter(24))
        }
        val box = vertical().apply { setPadding(dp(20), dp(12), dp(20), dp(4)) }
        add(box, input)
        AlertDialog.Builder(activity)
            .setTitle("Display name")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val raw = input.text.toString()
                loading = true
                errorMessage = null
                onRequestRender(true)
                worker.execute {
                    val result = GroupSync.updateProfileName(appContext, raw)
                    activity.runOnUiThread {
                        if (!activity.isDestroyed) {
                            loading = false
                            when (result) {
                                is SyncOutcome.Ok -> {
                                    statusMessage = "Name updated to ${result.value}."
                                    refreshAll(syncStats = false, quiet = true)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = result.message
                                    onRequestRender(true)
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun ScreenStyle.addAppAndMetricPicker(
        box: LinearLayout,
        selectedApps: MutableSet<TrackedApp>,
        initialMetric: GroupMetric,
        onMetricChange: (GroupMetric) -> Unit
    ) {
        add(box, text("Which apps count in this group?", 14f, bold = true), 14)
        TrackedApp.entries.forEach { app ->
            val unitNote = when (app) {
                TrackedApp.INSTAGRAM -> "Reels · Likes"
                TrackedApp.FACEBOOK -> "Reels & posts · Likes"
                TrackedApp.YOUTUBE -> "Shorts · Likes"
                TrackedApp.X -> "Scrolls · Likes"
                TrackedApp.REDDIT -> "Posts · Upvotes"
                else -> "Screen time"
            }
            val cb = CheckBox(activity).apply {
                text = "${app.title} ($unitNote)"
                isChecked = app in selectedApps
                setTextColor(ink)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedApps.add(app) else selectedApps.remove(app)
                }
            }
            add(box, cb, 2)
        }
        add(box, text("Default ranking", 14f, bold = true), 12)
        val rg = RadioGroup(activity).apply { orientation = RadioGroup.HORIZONTAL }
        GroupMetric.entries.forEach { metric ->
            val rb = RadioButton(activity).apply {
                id = View.generateViewId()
                text = metric.label
                setTextColor(ink)
                isChecked = metric == initialMetric
                setOnCheckedChangeListener { _, checked ->
                    if (checked) onMetricChange(metric)
                }
            }
            rg.addView(rb, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
        }
        add(box, rg, 4)
    }

    private fun showEditGroupAppsDialog(group: UserGroup) = with(style) {
        val box = vertical().apply { setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val selectedApps = group.trackedApps.toMutableSet()
        var chosenMetric = group.defaultMetric
        addAppAndMetricPicker(box, selectedApps, chosenMetric) { chosenMetric = it }
        val scroller = ScrollView(activity).apply { addView(box) }
        AlertDialog.Builder(activity)
            .setTitle("${group.name} · Group apps")
            .setView(scroller)
            .setPositiveButton("Save") { _, _ ->
                val appsToTrack = selectedApps.ifEmpty { GroupSync.DEFAULT_TRACKED_APPS }
                loading = true
                errorMessage = null
                onRequestRender(true)
                worker.execute {
                    val res = GroupSync.updateGroupSettings(appContext, group.id, appsToTrack, chosenMetric)
                    activity.runOnUiThread {
                        if (!activity.isDestroyed) {
                            loading = false
                            when (res) {
                                is SyncOutcome.Ok -> {
                                    groups = GroupSync.cachedGroups(appContext)
                                    metricOverride = null
                                    statusMessage = "Updated tracked apps for ${res.value.name}."
                                    refreshAll(syncStats = false, quiet = true)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = res.message
                                    onRequestRender(true)
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCreateGroupDialog() = with(style) {
        val box = vertical().apply { setPadding(dp(20), dp(12), dp(20), dp(8)) }
        val groupInput = EditText(activity).apply {
            hint = "Group name (e.g. Hostel Squad)"
            filters = arrayOf(InputFilter.LengthFilter(32))
        }
        val nameInput = EditText(activity).apply {
            hint = "Your name"
            setText(GroupSync.displayName(appContext))
            filters = arrayOf(InputFilter.LengthFilter(24))
        }
        add(box, text("Group name", 14f, bold = true))
        add(box, groupInput, 4)
        add(box, text("Your display name", 14f, bold = true), 12)
        add(box, nameInput, 4)

        val selectedApps = GroupSync.DEFAULT_TRACKED_APPS.toMutableSet()
        var chosenMetric = GroupMetric.ITEMS
        addAppAndMetricPicker(box, selectedApps, chosenMetric) { chosenMetric = it }

        val scroller = ScrollView(activity).apply { addView(box) }
        AlertDialog.Builder(activity)
            .setTitle("Create group")
            .setView(scroller)
            .setPositiveButton("Create") { _, _ ->
                val groupName = groupInput.text.toString()
                val memberName = nameInput.text.toString()
                val appsToTrack = selectedApps.ifEmpty { GroupSync.DEFAULT_TRACKED_APPS }
                loading = true
                errorMessage = null
                onRequestRender(true)
                worker.execute {
                    val res = GroupSync.createGroup(appContext, groupName, memberName, appsToTrack, chosenMetric)
                    activity.runOnUiThread {
                        if (!activity.isDestroyed) {
                            loading = false
                            when (res) {
                                is SyncOutcome.Ok -> {
                                    groups = GroupSync.cachedGroups(appContext)
                                    metricOverride = null
                                    statusMessage = "Created '${res.value.name}' — code ${res.value.inviteCode}"
                                    startRealtime()
                                    refreshAll(syncStats = false, quiet = true)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = res.message
                                    onRequestRender(true)
                                }
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showJoinGroupDialog() = with(style) {
        val box = vertical().apply { setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val codeInput = EditText(activity).apply {
            hint = "6-character invite code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(6))
        }
        val nameInput = EditText(activity).apply {
            hint = "Your name"
            setText(GroupSync.displayName(appContext))
            filters = arrayOf(InputFilter.LengthFilter(24))
        }
        add(box, text("Invite code", 14f, bold = true))
        add(box, codeInput, 4)
        add(box, text("Your display name", 14f, bold = true), 12)
        add(box, nameInput, 4)
        AlertDialog.Builder(activity)
            .setTitle("Join group")
            .setView(box)
            .setPositiveButton("Join") { _, _ ->
                val code = codeInput.text.toString()
                val memberName = nameInput.text.toString()
                loading = true
                errorMessage = null
                onRequestRender(true)
                worker.execute {
                    val res = GroupSync.joinGroup(appContext, code, memberName)
                    activity.runOnUiThread {
                        if (!activity.isDestroyed) {
                            loading = false
                            when (res) {
                                is SyncOutcome.Ok -> {
                                    groups = GroupSync.cachedGroups(appContext)
                                    metricOverride = null
                                    statusMessage = "Joined '${res.value.name}'."
                                    startRealtime()
                                    refreshAll(syncStats = false, quiet = true)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = res.message
                                    onRequestRender(true)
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
        AlertDialog.Builder(activity)
            .setTitle("Leave ${group.name}?")
            .setMessage("Your rank will be removed from this group's leaderboard.")
            .setPositiveButton("Leave") { _, _ ->
                loading = true
                errorMessage = null
                onRequestRender(true)
                worker.execute {
                    val res = GroupSync.leaveGroup(appContext, group.id)
                    activity.runOnUiThread {
                        if (!activity.isDestroyed) {
                            loading = false
                            when (res) {
                                is SyncOutcome.Ok -> {
                                    groups = GroupSync.cachedGroups(appContext)
                                    entries = emptyList()
                                    inspectedEntry = null
                                    statusMessage = "Left '${group.name}'."
                                    if (groups.isNotEmpty()) refreshAll(syncStats = false, quiet = true)
                                    else onRequestRender(false)
                                }
                                is SyncOutcome.Err -> {
                                    errorMessage = res.message
                                    onRequestRender(true)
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
        val text = "Join my leaderboard group '${group.name}' in Just One More! Invite code: ${group.inviteCode}"
        activity.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text),
                "Share invite code"
            )
        )
    }

    private fun copyInviteCode(group: UserGroup) {
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Invite code", group.inviteCode))
        Toast.makeText(activity, "Copied ${group.inviteCode}", Toast.LENGTH_SHORT).show()
    }
}
