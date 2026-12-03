package com.reniyas.justonemore

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal object GroupSheets {
    private val orderedApps = listOf(
        TrackedApp.INSTAGRAM,
        TrackedApp.FACEBOOK,
        TrackedApp.YOUTUBE,
        TrackedApp.X,
        TrackedApp.REDDIT,
        TrackedApp.TIKTOK,
        TrackedApp.SNAPCHAT,
        TrackedApp.THREADS
    )

    fun showCreateGroup(
        activity: Activity,
        style: ScreenStyle,
        initialName: String,
        onSubmit: (groupName: String, displayName: String, apps: Set<TrackedApp>, metric: GroupMetric) -> Unit
    ) = with(style) {
        val selectedApps = GroupSync.DEFAULT_TRACKED_APPS.toMutableSet()
        var chosenMetric = GroupMetric.ITEMS
        val (dialog, content) = buildSheetDialog(activity, style, "Create group", "Pick apps that count toward your group ranking")

        val groupInput = styledInput(style, "e.g. Hostel Squad", maxLen = 32)
        val nameInput = styledInput(style, "Your display name", initialName, maxLen = 24)
        val errorLabel = text("", 12f, Color.parseColor("#E58372")).apply { visibility = View.GONE }

        add(content, fieldLabel(style, "GROUP NAME"), 14)
        add(content, groupInput.container, 6)
        add(content, fieldLabel(style, "PLAYING AS"), 12)
        add(content, nameInput.container, 6)
        add(content, fieldLabel(style, "APPS THAT COUNT"), 14)
        add(content, appGridPicker(style, selectedApps), 6)
        add(content, fieldLabel(style, "DEFAULT LEADERBOARD RANKING"), 14)
        add(content, segmentedMetricPicker(style, chosenMetric) { chosenMetric = it }, 6)
        add(content, errorLabel, 10)

        add(content, button("Create & generate code", filled = true) {
            val gName = groupInput.edit.text.toString().trim()
            val mName = nameInput.edit.text.toString().trim()
            when {
                gName.isEmpty() -> {
                    errorLabel.text = "Enter a group name."
                    errorLabel.visibility = View.VISIBLE
                }
                mName.isEmpty() -> {
                    errorLabel.text = "Enter your display name."
                    errorLabel.visibility = View.VISIBLE
                }
                else -> {
                    dialog.dismiss()
                    onSubmit(gName, mName, selectedApps.ifEmpty { GroupSync.DEFAULT_TRACKED_APPS }.toSet(), chosenMetric)
                }
            }
        }.apply { textSize = 15f }, 14)

        dialog.show()
    }

    fun showEditGroupApps(
        activity: Activity,
        style: ScreenStyle,
        group: UserGroup,
        onSubmit: (apps: Set<TrackedApp>, metric: GroupMetric) -> Unit
    ) = with(style) {
        val selectedApps = group.trackedApps.toMutableSet()
        var chosenMetric = group.defaultMetric
        val (dialog, content) = buildSheetDialog(
            activity,
            style,
            group.name,
            "Choose which apps and default metric count for everyone"
        )

        add(content, fieldLabel(style, "APPS THAT COUNT"), 14)
        add(content, appGridPicker(style, selectedApps), 6)
        add(content, fieldLabel(style, "DEFAULT LEADERBOARD RANKING"), 14)
        add(content, segmentedMetricPicker(style, chosenMetric) { chosenMetric = it }, 6)
        add(content, button("Save group apps", filled = true) {
            dialog.dismiss()
            onSubmit(selectedApps.ifEmpty { GroupSync.DEFAULT_TRACKED_APPS }.toSet(), chosenMetric)
        }.apply { textSize = 15f }, 16)

        dialog.show()
    }

    fun showJoinGroup(
        activity: Activity,
        style: ScreenStyle,
        initialName: String,
        onSubmit: (inviteCode: String, displayName: String) -> Unit
    ) = with(style) {
        val (dialog, content) = buildSheetDialog(
            activity,
            style,
            "Join group",
            "Enter a friend's 6-character invite code"
        )

        val codeInput = styledInput(
            style,
            "AB12CD",
            maxLen = 6,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS,
            mono = true,
            allCaps = true
        )
        codeInput.edit.textSize = 18f
        val nameInput = styledInput(style, "Your display name", initialName, maxLen = 24)
        val errorLabel = text("", 12f, Color.parseColor("#E58372")).apply { visibility = View.GONE }

        add(content, fieldLabel(style, "INVITE CODE"), 14)
        add(content, codeInput.container, 6)
        add(content, fieldLabel(style, "PLAYING AS"), 12)
        add(content, nameInput.container, 6)
        add(content, errorLabel, 10)
        add(content, button("Join leaderboard", filled = true) {
            val code = GroupSync.normalizeInviteCode(codeInput.edit.text.toString())
            val mName = nameInput.edit.text.toString().trim()
            when {
                code.length != 6 -> {
                    errorLabel.text = "Invite code must be 6 letters or digits."
                    errorLabel.visibility = View.VISIBLE
                }
                mName.isEmpty() -> {
                    errorLabel.text = "Enter your display name."
                    errorLabel.visibility = View.VISIBLE
                }
                else -> {
                    dialog.dismiss()
                    onSubmit(code, mName)
                }
            }
        }.apply { textSize = 15f }, 14)

        dialog.show()
    }

    fun showEditName(
        activity: Activity,
        style: ScreenStyle,
        initialName: String,
        onSubmit: (displayName: String) -> Unit
    ) = with(style) {
        val (dialog, content) = buildSheetDialog(activity, style, "Display name", "Shown to friends inside your groups")
        val nameInput = styledInput(style, "Your name", initialName, maxLen = 24)
        val errorLabel = text("", 12f, Color.parseColor("#E58372")).apply { visibility = View.GONE }

        add(content, fieldLabel(style, "DISPLAY NAME"), 14)
        add(content, nameInput.container, 6)
        add(content, errorLabel, 8)
        add(content, button("Save name", filled = true) {
            val clean = nameInput.edit.text.toString().trim()
            if (clean.isEmpty()) {
                errorLabel.text = "Enter a valid name."
                errorLabel.visibility = View.VISIBLE
            } else {
                dialog.dismiss()
                onSubmit(clean)
            }
        }.apply { textSize = 15f }, 14)

        dialog.show()
    }

    fun showConnectSupabase(
        activity: Activity,
        style: ScreenStyle,
        initialUrl: String,
        initialKey: String,
        onSubmit: (url: String, key: String) -> Unit
    ) = with(style) {
        val (dialog, content) = buildSheetDialog(activity, style, "Connect Supabase", "Link your Supabase URL and publishable key")
        val urlInput = styledInput(style, "https://xxxxx.supabase.co", initialUrl, maxLen = 256, inputType = InputType.TYPE_TEXT_VARIATION_URI)
        val keyInput = styledInput(style, "Supabase anon / publishable key", initialKey, maxLen = 512)
        val errorLabel = text("", 12f, Color.parseColor("#E58372")).apply { visibility = View.GONE }

        add(content, fieldLabel(style, "PROJECT URL"), 14)
        add(content, urlInput.container, 6)
        add(content, fieldLabel(style, "ANON / PUBLISHABLE KEY"), 12)
        add(content, keyInput.container, 6)
        add(content, errorLabel, 8)
        add(content, button("Save connection", filled = true) {
            val url = urlInput.edit.text.toString().trim().trimEnd('/')
            val key = keyInput.edit.text.toString().trim()
            if (!GroupSync.isSafeSupabaseUrl(url) || key.isBlank()) {
                errorLabel.text = "Enter a valid https:// Supabase URL and anon key."
                errorLabel.visibility = View.VISIBLE
            } else {
                dialog.dismiss()
                onSubmit(url, key)
            }
        }.apply { textSize = 15f }, 14)

        dialog.show()
    }

    fun showConfirmGroupRemoval(
        activity: Activity,
        style: ScreenStyle,
        group: UserGroup,
        delete: Boolean,
        isHost: Boolean,
        onConfirm: () -> Unit
    ) = with(style) {
        val verb = if (delete) "Delete" else "Leave"
        val description = when {
            delete -> "Everyone will lose access to this group and its leaderboard. Members keep their own activity history. This cannot be undone."
            isHost -> "You will leave the leaderboard and the longest-standing member will become host. If you host this group alone, use Delete group."
            else -> "You will leave this group and its leaderboard. You can rejoin with its invite code while the group exists."
        }
        val (dialog, content) = buildSheetDialog(
            activity,
            style,
            "$verb ${group.name}?",
            description
        )
        val actions = horizontal()
        actions.addView(button("Cancel", outlined = true) { dialog.dismiss() }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(button("$verb group", filled = true) {
            dialog.dismiss()
            onConfirm()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        add(content, actions, 16)
        dialog.show()
    }

    private fun buildSheetDialog(
        activity: Activity,
        style: ScreenStyle,
        title: String,
        subtitle: String
    ): Pair<Dialog, LinearLayout> = with(style) {
        val dialog = Dialog(activity).apply {
            setCancelable(true)
            setCanceledOnTouchOutside(true)
        }

        val outer = FrameLayout(activity).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val card = vertical().apply {
            background = rounded(style.background, 24, edge)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        val content = vertical()

        val headerRow = horizontal()
        headerRow.addView(text(title, 22f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        headerRow.addView(button("Cancel", outlined = true) { dialog.dismiss() }.apply {
            minHeight = dp(36)
            minimumHeight = dp(36)
            textSize = 12f
            setPadding(dp(12), dp(6), dp(12), dp(6))
        })
        add(content, headerRow)
        add(content, text(subtitle, 13f, muted), 4)

        val scroller = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        card.addView(scroller, FrameLayout.LayoutParams(-1, -2))
        outer.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        dialog.setContentView(outer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setDimAmount(0.62f)
        }
        return dialog to content
    }

    private data class StyledInput(val container: LinearLayout, val edit: EditText)

    private fun styledInput(
        style: ScreenStyle,
        hintText: String,
        initialText: String = "",
        maxLen: Int = 64,
        inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
        mono: Boolean = false,
        allCaps: Boolean = false
    ): StyledInput = with(style) {
        val box = horizontal().apply {
            background = rounded(surface, 12, edge)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            minimumHeight = dp(48)
        }
        val filtersList = buildList<InputFilter> {
            if (allCaps) add(InputFilter.AllCaps())
            add(InputFilter.LengthFilter(maxLen))
        }.toTypedArray()
        val edit = EditText(context).apply {
            background = null
            hint = hintText
            setText(initialText)
            setSelection(text.length)
            this.inputType = inputType
            filters = filtersList
            setTextColor(ink)
            setHintTextColor(muted)
            textSize = 15f
            if (mono) typeface = numeric
            setPadding(0, dp(2), 0, dp(2))
            isSingleLine = true
        }
        box.addView(edit, LinearLayout.LayoutParams(-1, -2))
        StyledInput(box, edit)
    }

    private fun fieldLabel(style: ScreenStyle, value: String) =
        style.text(value, 11f, style.muted, bold = true, mono = true)

    private fun appGridPicker(
        style: ScreenStyle,
        selectedApps: MutableSet<TrackedApp>
    ): LinearLayout = with(style) {
        val grid = vertical()
        orderedApps.chunked(2).forEachIndexed { rowIdx, pair ->
            val row = horizontal()
            pair.forEachIndexed { colIdx, app ->
                val tile = createAppTile(style, app, selectedApps)
                row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (colIdx > 0) marginStart = dp(8)
                })
            }
            add(grid, row, if (rowIdx > 0) 8 else 0)
        }
        grid
    }

    private fun createAppTile(
        style: ScreenStyle,
        app: TrackedApp,
        selectedApps: MutableSet<TrackedApp>
    ): LinearLayout = with(style) {
        val tile = horizontal().apply {
            minimumHeight = dp(58)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isClickable = true
            isFocusable = true
        }
        app.iconResource?.let { res ->
            tile.addView(icon(res, 18, ink).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
            })
        }
        val textCol = vertical()
        val unitNote = when (app) {
            TrackedApp.INSTAGRAM -> "Reels · Likes"
            TrackedApp.FACEBOOK -> "Reels · Likes"
            TrackedApp.YOUTUBE -> "Shorts · Likes"
            TrackedApp.X -> "Scrolls · Likes"
            TrackedApp.REDDIT -> "Scrolls · Votes"
            else -> "Screen time"
        }
        textCol.addView(text(app.title, 13f, ink, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        textCol.addView(text(unitNote, 10f, muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        })
        tile.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

        val checkBadge = text("", 11f, accentInk, bold = true).apply {
            gravity = Gravity.CENTER
        }
        tile.addView(checkBadge, LinearLayout.LayoutParams(dp(20), dp(20)).apply {
            marginStart = dp(6)
        })

        fun syncAppearance() {
            val on = app in selectedApps
            tile.background = if (on) {
                ripple(surface, 14, accent, strokeDp = 2)
            } else {
                ripple(panel, 14, edge, strokeDp = 1)
            }
            checkBadge.text = if (on) "✓" else ""
            checkBadge.background = if (on) {
                rounded(accent, 999)
            } else {
                rounded(Color.TRANSPARENT, 999, edge, strokeDp = 1)
            }
        }

        syncAppearance()
        tile.setOnClickListener {
            if (app in selectedApps) {
                if (selectedApps.size > 1) selectedApps.remove(app)
            } else {
                selectedApps.add(app)
            }
            syncAppearance()
        }
        tile
    }

    private fun segmentedMetricPicker(
        style: ScreenStyle,
        initial: GroupMetric,
        onSelect: (GroupMetric) -> Unit
    ): LinearLayout = with(style) {
        var current = initial
        val bar = horizontal().apply {
            background = rounded(surface, 12, edge)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val views = mutableListOf<Pair<GroupMetric, TextView>>()
        GroupMetric.entries.forEach { metric ->
            val pill = text(metric.label, 13f, ink, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(38)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                isClickable = true
                isFocusable = true
            }
            views.add(metric to pill)
            bar.addView(pill, LinearLayout.LayoutParams(0, -2, 1f))
        }

        fun sync() {
            views.forEach { (metric, pill) ->
                val on = metric == current
                pill.background = if (on) rounded(accent, 9) else null
                pill.setTextColor(if (on) accentInk else muted)
            }
        }

        views.forEach { (metric, pill) ->
            pill.setOnClickListener {
                current = metric
                onSelect(metric)
                sync()
            }
        }
        sync()
        bar
    }
}
