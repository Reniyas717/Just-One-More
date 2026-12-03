package com.reniyas.justonemore

import android.content.res.ColorStateList
import android.view.Gravity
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
        val button: LinearLayout,
        val icon: ImageView,
        val label: TextView
    )

    private val row: LinearLayout
    private val holders: List<TabHolder>
    private var selected: MainTab = MainTab.ACTIVITY

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundColor(style.background)
        row = style.horizontal().apply {
            background = style.rounded(style.panel, 18, style.edge)
            setPadding(style.dp(4), style.dp(4), style.dp(4), style.dp(4))
        }
        holders = MainTab.entries.map(::createTab)
        holders.forEachIndexed { index, holder ->
            row.addView(holder.button, LayoutParams(0, -2, 1f).apply {
                if (index > 0) marginStart = style.dp(4)
            })
        }
        addView(row, LayoutParams(-1, -2).apply {
            marginStart = style.dp(12)
            marginEnd = style.dp(12)
            topMargin = style.dp(5)
        })
        applySafeBottomInset(0, 0, 0)
        applySelection()
    }

    fun applySafeBottomInset(leftPx: Int, rightPx: Int, bottomPx: Int) {
        setPadding(leftPx, 0, rightPx, style.dp(8) + bottomPx)
    }

    fun setSelectedTab(tab: MainTab) {
        if (selected == tab) return
        selected = tab
        applySelection()
    }

    private fun createTab(tab: MainTab): TabHolder = with(style) {
        val button = vertical().apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            setPadding(dp(4), dp(5), dp(4), dp(5))
            isFocusable = true
            contentDescription = tab.title
            tag = when (tab) {
                MainTab.SETTINGS -> TutorialTarget.SETTINGS
                MainTab.GROUPS -> TutorialTarget.GROUPS_TAB
                MainTab.ACTIVITY -> null
            }
            setOnClickListener { onSelect(tab) }
        }
        val iconView = icon(tab.icon, 18, muted)
        val labelView = text(tab.title, 11f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        button.addView(iconView)
        button.addView(labelView)
        TabHolder(tab, button, iconView, labelView)
    }

    private fun applySelection() = with(style) {
        holders.forEach { holder ->
            val active = holder.tab == selected
            val color = if (active) accent else muted
            holder.button.isSelected = active
            holder.button.background = ripple(if (active) surface else panel, 13)
            holder.icon.imageTintList = ColorStateList.valueOf(color)
            holder.label.setTextColor(color)
            holder.label.typeface = if (active) strong else regular
        }
    }
}
