package com.reniyas.justonemore

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal enum class MainTab(val title: String, val icon: Int) {
    ACTIVITY("Activity", R.drawable.ic_activity),
    GROUPS("Groups", R.drawable.ic_users),
    SETTINGS("Settings", R.drawable.ic_settings_2)
}

internal class BottomNavBar(
    private val style: ScreenStyle,
    private val onSelect: (MainTab) -> Unit
) : LinearLayout(style.context) {
    private data class TabHolder(
        val tab: MainTab,
        val pill: FrameLayout,
        val icon: ImageView,
        val label: TextView
    )

    private val row: LinearLayout
    private val holders: List<TabHolder>
    private var selected: MainTab = MainTab.ACTIVITY

    init {
        orientation = VERTICAL
        setBackgroundColor(style.panel)
        addView(View(context).apply { setBackgroundColor(style.edge) }, LayoutParams(-1, style.dp(1)))

        row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(style.dp(8), style.dp(6), style.dp(8), style.dp(8))
        }
        holders = MainTab.entries.map { tab -> createTab(tab) }
        holders.forEach { holder ->
            val container = (holder.label.parent as LinearLayout)
            row.addView(container, LayoutParams(0, -2, 1f))
        }
        addView(row, LayoutParams(-1, -2))
        applySelection()
    }

    fun applySafeBottomInset(bottomPx: Int) {
        row.setPadding(style.dp(8), style.dp(6), style.dp(8), style.dp(8) + bottomPx)
    }

    fun setSelectedTab(tab: MainTab) {
        if (selected == tab) return
        selected = tab
        applySelection()
    }

    private fun createTab(tab: MainTab): TabHolder = with(style) {
        val item = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(4), dp(2), dp(4), dp(2))
            background = ripple(Color.TRANSPARENT, 12)
            isClickable = true
            isFocusable = true
            contentDescription = tab.title
            tag = when (tab) {
                MainTab.SETTINGS -> TutorialTarget.SETTINGS
                MainTab.GROUPS -> TutorialTarget.GROUPS_TAB
                MainTab.ACTIVITY -> null
            }
            setOnClickListener { onSelect(tab) }
        }
        val pill = FrameLayout(context).apply {
            setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        val iconView = icon(tab.icon, 20, muted).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        }
        pill.addView(iconView)
        val labelView = text(tab.title, 11f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, 0)
        }
        item.addView(pill, LayoutParams(-2, -2))
        item.addView(labelView, LayoutParams(-2, -2))
        TabHolder(tab, pill, iconView, labelView)
    }

    private fun applySelection() = with(style) {
        holders.forEach { holder ->
            val isSelected = holder.tab == selected
            holder.pill.background = if (isSelected) rounded(accent, 999) else null
            holder.icon.imageTintList = ColorStateList.valueOf(if (isSelected) accentInk else muted)
            holder.label.setTextColor(if (isSelected) ink else muted)
            holder.label.typeface = text(holder.tab.title, 11f, bold = isSelected).typeface
        }
    }
}
