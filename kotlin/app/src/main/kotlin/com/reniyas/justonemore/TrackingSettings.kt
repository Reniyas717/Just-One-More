package com.reniyas.justonemore

import android.content.Context

internal data class TrackingWindow(val start: Long, val end: Long)

internal enum class AppTheme(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

internal class TrackingSettings(context: Context) {
    private val prefs = context.getSharedPreferences("tracking", Context.MODE_PRIVATE)

    val active: Boolean get() = prefs.getLong("active_since", 0L) != 0L
    val contentEnabled: Boolean get() = prefs.getBoolean("content_enabled", false)
    val likesEnabled: Boolean get() = prefs.getBoolean("likes_enabled", false)
    var theme: AppTheme
        get() = AppTheme.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: AppTheme.SYSTEM
        set(value) { prefs.edit().putString("theme", value.name).apply() }

    fun chartColor(app: TrackedApp): Int =
        prefs.getInt("color.${app.name}", chartColors[app.ordinal % chartColors.size])

    fun setChartColor(app: TrackedApp, color: Int) {
        prefs.edit().putInt("color.${app.name}", color).apply()
    }

    companion object {
        val colorNames = listOf("Coral", "Blue", "Green", "Amber", "Violet", "Pink", "Teal", "Slate")
        val chartColors = listOf(0xFFE58372, 0xFF80ACEC, 0xFF88B783, 0xFFE5BC68,
            0xFFB69CE0, 0xFFDF95BC, 0xFF70BCB7, 0xFFADB6C5).map { it.toInt() }
    }

    fun isSelected(app: TrackedApp): Boolean =
        prefs.getBoolean("app.${app.name}", true)

    fun select(app: TrackedApp, selected: Boolean, now: Long = System.currentTimeMillis()) {
        if (selected == isSelected(app)) return
        val editor = prefs.edit().putBoolean("app.${app.name}", selected)
        if (active) {
            if (selected) editor.putLong(activeKey(app), now)
            else closeWindow(editor, app, now)
        }
        editor.apply()
    }

    fun setActive(enabled: Boolean, now: Long = System.currentTimeMillis()) {
        if (enabled == active) return
        val editor = prefs.edit().putLong("active_since", if (enabled) now else 0L)
        for (app in TrackedApp.entries.filter(::isSelected)) {
            if (enabled) editor.putLong(activeKey(app), now)
            else closeWindow(editor, app, now)
        }
        editor.apply()
    }

    fun setContentEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("content_enabled", enabled).apply()
    }

    fun setLikesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("likes_enabled", enabled).apply()
    }

    fun listen(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unlisten(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun windows(app: TrackedApp, now: Long): List<TrackingWindow> = buildList {
        addAll(closedWindows(app))
        val start = prefs.getLong(activeKey(app), 0L)
        if (start in 1L..<now) add(TrackingWindow(start, now))
    }

    private fun closeWindow(editor: android.content.SharedPreferences.Editor, app: TrackedApp, end: Long) {
        val start = prefs.getLong(activeKey(app), 0L)
        editor.remove(activeKey(app))
        if (start !in 1L..<end) return
        val keepSince = end - 8L * 24 * 60 * 60 * 1000
        val windows = closedWindows(app).filter { it.end >= keepSince } + TrackingWindow(start, end)
        editor.putString("windows.${app.name}", windows.joinToString(",") { "${it.start}:${it.end}" })
    }

    private fun closedWindows(app: TrackedApp): List<TrackingWindow> =
        prefs.getString("windows.${app.name}", "").orEmpty().split(",").mapNotNull {
            val parts = it.split(':', limit = 2)
            val start = parts.firstOrNull()?.toLongOrNull() ?: return@mapNotNull null
            val end = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
            TrackingWindow(start, end)
        }

    private fun activeKey(app: TrackedApp) = "since.${app.name}"
}
