package com.reniyas.justonemore

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import java.time.LocalDate

internal fun accessibilitySettingsIntent(context: Context): Intent {
    val service = ComponentName(context, "${context.packageName}.ContentTrackingService").flattenToString()
    return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        putExtra(":settings:fragment_args_key", service)
        putExtra(
            ":settings:show_fragment_args",
            Bundle().apply { putString(":settings:fragment_args_key", service) }
        )
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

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
    val pausedForPayment: Boolean get() = prefs.getBoolean("paused_for_payment", false)
    var shareTrackingPermissions: Boolean
        get() = prefs.getBoolean("share_tracking_permissions", false)
        set(value) { prefs.edit().putBoolean("share_tracking_permissions", value).apply() }
    var theme: AppTheme
        get() = AppTheme.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: AppTheme.DARK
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
        if (enabled && !active) setActive(true)
        prefs.edit().putBoolean("content_enabled", enabled).apply()
    }

    fun setLikesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("likes_enabled", enabled).apply()
    }

    fun setPausedForPayment(paused: Boolean) {
        prefs.edit().putBoolean("paused_for_payment", paused).apply()
    }

    private fun scrollCapKey(app: TrackedApp) =
        if (app == TrackedApp.REDDIT) "cap.scrolls.REDDIT" else "cap.items.${app.name}"

    fun hasLegacyRedditPostCap(): Boolean =
        !prefs.contains(scrollCapKey(TrackedApp.REDDIT)) && prefs.getLong("cap.items.REDDIT", 0L) > 0L

    private fun scrollBonusKey(app: TrackedApp, field: String) =
        if (app == TrackedApp.REDDIT) "cap.bonus_scrolls$field.REDDIT" else "cap.bonus_items$field.${app.name}"

    fun itemCap(app: TrackedApp): Long =
        prefs.getLong(scrollCapKey(app), 0L).coerceAtLeast(0L)

    fun setItemCap(app: TrackedApp, limit: Long) {
        prefs.edit().putLong(scrollCapKey(app), limit.coerceAtLeast(0L)).apply()
    }

    fun timeCapMinutes(app: TrackedApp): Long =
        prefs.getLong("cap.time.${app.name}", 0L).coerceAtLeast(0L)

    fun setTimeCapMinutes(app: TrackedApp, minutes: Long) {
        prefs.edit().putLong("cap.time.${app.name}", minutes.coerceAtLeast(0L)).apply()
    }

    fun hasAnyCap(app: TrackedApp): Boolean = itemCap(app) > 0L || timeCapMinutes(app) > 0L

    fun hasAnyConfiguredCaps(): Boolean = TrackedApp.entries.any(::hasAnyCap)

    fun capBlockScope(app: TrackedApp): CapBlockScope {
        val raw = prefs.getString("cap.scope.${app.name}", null)
        return CapBlockScope.entries.firstOrNull { it.name == raw } ?: app.defaultCapScope()
    }

    fun setCapBlockScope(app: TrackedApp, scope: CapBlockScope) {
        prefs.edit().putString("cap.scope.${app.name}", scope.name).apply()
    }

    fun itemBonus(app: TrackedApp, today: LocalDate = LocalDate.now()): Long =
        if (prefs.getString(scrollBonusKey(app, "_day"), null) == today.toString()) {
            prefs.getLong(scrollBonusKey(app, ""), 0L).coerceAtLeast(0L)
        } else 0L

    fun addItemBonus(app: TrackedApp, amount: Long, today: LocalDate = LocalDate.now()) {
        val updated = itemBonus(app, today) + amount.coerceAtLeast(0L)
        prefs.edit()
            .putString(scrollBonusKey(app, "_day"), today.toString())
            .putLong(scrollBonusKey(app, ""), updated)
            .apply()
    }

    fun timeBonusMinutes(app: TrackedApp, today: LocalDate = LocalDate.now()): Long =
        if (prefs.getString("cap.bonus_time_day.${app.name}", null) == today.toString()) {
            prefs.getLong("cap.bonus_time.${app.name}", 0L).coerceAtLeast(0L)
        } else 0L

    fun addTimeBonusMinutes(app: TrackedApp, minutes: Long, today: LocalDate = LocalDate.now()) {
        val updated = timeBonusMinutes(app, today) + minutes.coerceAtLeast(0L)
        prefs.edit()
            .putString("cap.bonus_time_day.${app.name}", today.toString())
            .putLong("cap.bonus_time.${app.name}", updated)
            .apply()
    }

    fun isUnlockedToday(app: TrackedApp, today: LocalDate = LocalDate.now()): Boolean =
        prefs.getString("cap.unlocked_day.${app.name}", null) == today.toString()

    fun setUnlockedToday(app: TrackedApp, unlocked: Boolean, today: LocalDate = LocalDate.now()) {
        val editor = prefs.edit()
        if (unlocked) editor.putString("cap.unlocked_day.${app.name}", today.toString())
        else editor.remove("cap.unlocked_day.${app.name}")
        editor.apply()
    }

    fun resetTodayOverrides(app: TrackedApp) {
        prefs.edit()
            .remove(scrollBonusKey(app, "_day"))
            .remove(scrollBonusKey(app, ""))
            .remove("cap.bonus_time_day.${app.name}")
            .remove("cap.bonus_time.${app.name}")
            .remove("cap.unlocked_day.${app.name}")
            .remove("cap.notified.${app.name}.${CapKind.ITEMS.name}")
            .remove("cap.notified.${app.name}.${CapKind.TIME.name}")
            .apply()
    }

    fun wasCapEventNotified(app: TrackedApp, kind: CapKind, stamp: String): Boolean =
        prefs.getString("cap.notified.${app.name}.${kind.name}", null) == stamp

    fun markCapEventNotified(app: TrackedApp, kind: CapKind, stamp: String) {
        prefs.edit().putString("cap.notified.${app.name}.${kind.name}", stamp).apply()
    }

    fun wasNotificationAsked(): Boolean = prefs.getBoolean("cap.notifications_asked", false)

    fun markNotificationAsked() {
        prefs.edit().putBoolean("cap.notifications_asked", true).apply()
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
