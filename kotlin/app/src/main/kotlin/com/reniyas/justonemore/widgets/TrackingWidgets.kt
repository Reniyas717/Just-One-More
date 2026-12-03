package com.reniyas.justonemore

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import java.text.NumberFormat
import java.time.LocalDate
import java.util.concurrent.Executors

internal enum class WidgetKind(val provider: Class<out AppWidgetProvider>, val tab: MainTab) {
    PERSONAL(PersonalActivityWidget::class.java, MainTab.ACTIVITY),
    GROUP(GroupLeaderboardWidget::class.java, MainTab.GROUPS)
}

internal enum class WidgetTheme(val label: String) {
    APP("App theme"),
    LIGHT("Light"),
    DARK("Dark");

    fun themedContext(context: Context): Context {
        val mode = when (this) {
            LIGHT -> Configuration.UI_MODE_NIGHT_NO
            DARK -> Configuration.UI_MODE_NIGHT_YES
            APP -> when (TrackingSettings(context).theme) {
                AppTheme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
                AppTheme.DARK -> Configuration.UI_MODE_NIGHT_YES
                AppTheme.SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            }
        }
        val config = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
        }
        return context.createConfigurationContext(config)
    }

    companion object {
        fun fromRaw(raw: String?): WidgetTheme = entries.firstOrNull { it.name == raw } ?: APP
    }
}

internal data class WidgetOptions(
    val metric: GroupMetric,
    val week: Boolean = false,
    val scope: String? = null,
    val theme: WidgetTheme = WidgetTheme.APP
)

internal object TrackingWidgets {
    private val worker = Executors.newSingleThreadExecutor()
    private val renderQueued = java.util.concurrent.atomic.AtomicBoolean()

    fun publishPickerPreviews(context: Context) {
        if (Build.VERSION.SDK_INT < 35) return
        val app = context.applicationContext
        worker.execute {
            val manager = AppWidgetManager.getInstance(app)
            val category = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
            for (kind in WidgetKind.entries) {
                val provider = ComponentName(app, kind.provider)
                val info = manager.getInstalledProvidersForPackage(app.packageName, null)
                    .firstOrNull { it.provider == provider } ?: continue
                if (info.generatedPreviewCategories and category != 0) continue
                manager.setWidgetPreview(provider, category, preview(app, kind))
            }
        }
    }

    internal fun preview(context: Context, kind: WidgetKind, theme: WidgetTheme = WidgetTheme.APP,
        expanded: Boolean = true): RemoteViews {
        val metric = if (kind == WidgetKind.GROUP && BuildConfig.FEED_TRACKING) GroupMetric.ITEMS else GroupMetric.TIME
        val example = when (kind) {
            WidgetKind.PERSONAL -> WidgetText("Personal activity", "1h 24m", "Time", "Today")
            WidgetKind.GROUP -> if (metric == GroupMetric.ITEMS) {
                WidgetText("Group leaderboard", "42", "1  Alex · Activity", "2  Sam · 31")
            } else WidgetText("Group leaderboard", "1h 24m", "1  Alex · Time", "2  Sam · 58m")
        }
        return contentView(context, metric, example, expanded, theme)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("tracking_widgets", Context.MODE_PRIVATE)

    fun options(context: Context, id: Int): WidgetOptions {
        val prefs = prefs(context)
        val metric = if (BuildConfig.FEED_TRACKING) {
            GroupMetric.fromRaw(prefs.getString("$id.metric", GroupMetric.TIME.name))
        } else GroupMetric.TIME
        return WidgetOptions(metric, prefs.getBoolean("$id.week", false), prefs.getString("$id.scope", null),
            WidgetTheme.fromRaw(prefs.getString("$id.theme", null)))
    }

    fun save(context: Context, id: Int, options: WidgetOptions) {
        prefs(context).edit()
            .putString("$id.metric", options.metric.name)
            .putBoolean("$id.week", options.week)
            .putString("$id.scope", options.scope)
            .putString("$id.theme", options.theme.name)
            .apply()
        refresh(context)
    }

    fun delete(context: Context, ids: IntArray) {
        val edit = prefs(context).edit()
        ids.forEach { id -> edit.remove("$id.metric").remove("$id.week").remove("$id.scope").remove("$id.theme") }
        edit.apply()
    }

    fun refresh(context: Context) {
        val app = context.applicationContext
        if (!renderQueued.compareAndSet(false, true)) return
        worker.execute {
            renderQueued.set(false)
            renderAll(app)
        }
    }

    fun onUpdate(context: Context, pending: android.content.BroadcastReceiver.PendingResult) {
        val app = context.applicationContext
        worker.execute {
            try {
                renderAll(app)
            } finally {
                pending.finish()
            }
        }
    }

    fun groupBoards(context: Context): Set<Pair<String, Boolean>> {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, WidgetKind.GROUP.provider))
        if (ids.isEmpty()) return emptySet()
        val groups = GroupSync.cachedGroups(context)
        return ids.asSequence().mapNotNull { id ->
            val options = options(context, id)
            val group = groupFor(context, groups, options.scope) ?: return@mapNotNull null
            group.id to options.week
        }.toSet()
    }

    private fun groupFor(context: Context, groups: List<UserGroup>, scope: String?): UserGroup? {
        if (scope != null) return groups.firstOrNull { it.id == scope }
        val selected = GroupSync.selectedGroupId(context)
        return groups.firstOrNull { it.id == selected } ?: groups.firstOrNull()
    }

    private data class WidgetText(val title: String, val primary: String, val secondary: String, val tertiary: String)

    private fun renderAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val today = LocalDate.now()
        val totals = mutableMapOf<Boolean, Map<TrackedApp, AppTotal>>()
        val boards = mutableMapOf<Pair<String, Boolean>, List<LeaderboardEntry>>()
        for (kind in WidgetKind.entries) {
            val ids = manager.getAppWidgetIds(ComponentName(context, kind.provider))
            if (ids.isEmpty()) continue
            val groups = if (kind == WidgetKind.GROUP) GroupSync.cachedGroups(context) else emptyList()
            for (id in ids) {
                val options = options(context, id)
                val text = when (kind) {
                    WidgetKind.PERSONAL -> personalText(options, totals.getOrPut(options.week) {
                        StatsDatabase.get(context).totals(if (options.week) today.minusDays(6) else today, today)
                    })
                    WidgetKind.GROUP -> {
                        val group = groupFor(context, groups, options.scope)
                        val entries = if (group == null) emptyList() else boards.getOrPut(group.id to options.week) {
                            GroupSync.cachedLeaderboard(context, group.id, options.week, requireCurrent = true)
                        }
                        groupText(group, entries, options)
                    }
                }
                val views = if (Build.VERSION.SDK_INT >= 31) {
                    RemoteViews(mapOf(
                        SizeF(136f, 90f) to view(context, id, kind, options, text, expanded = false),
                        SizeF(136f, 126f) to view(context, id, kind, options, text, expanded = true)
                    ))
                } else {
                    val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                    view(context, id, kind, options, text, expanded = height >= 126)
                }
                manager.updateAppWidget(id, views)
            }
        }
    }

    private fun personalText(options: WidgetOptions, totals: Map<TrackedApp, AppTotal>): WidgetText {
        val app = TrackedApp.entries.firstOrNull { it.name == options.scope }
        val values = if (app == null) totals.values else listOf(totals[app] ?: AppTotal())
        val value = when (options.metric) {
            GroupMetric.ITEMS -> values.sumOf { it.content.seen }
            GroupMetric.TIME -> values.sumOf { it.usage.milliseconds }
            GroupMetric.LIKES -> values.sumOf { it.content.likes }
        }
        return WidgetText(app?.title ?: "Personal activity", metricValue(options.metric, value),
            if (options.metric == GroupMetric.ITEMS) app?.counter?.countLabel ?: options.metric.label else options.metric.label,
            if (options.week) "Last 7 days" else "Today")
    }

    private fun groupText(group: UserGroup?, entries: List<LeaderboardEntry>, options: WidgetOptions): WidgetText {
        if (group == null) return WidgetText("Group leaderboard", "Open Groups", "Choose a group in the app", "")
        val value: (LeaderboardEntry) -> Long = { entry ->
            when (options.metric) {
                GroupMetric.ITEMS -> entry.itemsFor(group.trackedApps)
                GroupMetric.TIME -> entry.timeFor(group.trackedApps)
                GroupMetric.LIKES -> entry.likesFor(group.trackedApps)
            }
        }
        val leaders = entries.sortedWith(compareByDescending(value).thenBy { it.displayName }).take(2)
        val secondary = leaders.getOrNull(1)?.let { "2  ${it.displayName} · ${metricValue(options.metric, value(it))}" }
        val period = if (options.week) "Last 7 days" else "Today"
        return WidgetText(group.name, leaders.firstOrNull()?.let { metricValue(options.metric, value(it)) } ?: "No stats yet",
            leaders.firstOrNull()?.let { "1  ${it.displayName} · ${options.metric.label}" } ?: period,
            secondary ?: period)
    }

    private fun metricValue(metric: GroupMetric, value: Long) =
        if (metric == GroupMetric.TIME) duration(value) else NumberFormat.getIntegerInstance().format(value)

    private fun contentView(context: Context, metric: GroupMetric, text: WidgetText, expanded: Boolean,
        theme: WidgetTheme = WidgetTheme.APP): RemoteViews {
        val style = ScreenStyle(theme.themedContext(context))
        return RemoteViews(context.packageName, R.layout.tracking_widget).apply {
            setInt(R.id.widget_root, "setBackgroundResource",
                if (style.dark) R.drawable.widget_surface else R.drawable.widget_surface_light)
            setTextColor(R.id.widget_title, style.ink)
            setTextColor(R.id.widget_secondary, style.ink)
            setTextColor(R.id.widget_tertiary, style.muted)
            setInt(R.id.widget_configure, "setColorFilter", style.muted)
            setTextViewText(R.id.widget_title, text.title)
            setTextViewText(R.id.widget_primary, text.primary)
            setTextColor(R.id.widget_primary, when (metric) {
                GroupMetric.ITEMS -> style.scrollColor
                GroupMetric.TIME -> style.timeColor
                GroupMetric.LIKES -> if (style.dark) 0xFFF4A3BB.toInt() else 0xFF93304F.toInt()
            })
            setTextViewText(R.id.widget_secondary, text.secondary)
            setTextViewText(R.id.widget_tertiary, text.tertiary)
            setViewVisibility(R.id.widget_tertiary, if (expanded && text.tertiary.isNotEmpty()) View.VISIBLE else View.GONE)
        }
    }

    private fun view(context: Context, id: Int, kind: WidgetKind, options: WidgetOptions, text: WidgetText, expanded: Boolean) =
        contentView(context, options.metric, text, expanded, options.theme).apply {
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, id,
                Intent(context, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_WIDGET_OPEN)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("widget_tab", kind.tab.name)
                    .putExtra("widget_scope", options.scope)
                    .putExtra("widget_week", options.week)
                    .putExtra("widget_metric", options.metric.name),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            setOnClickPendingIntent(R.id.widget_configure, PendingIntent.getActivity(context, id,
                Intent(context, WidgetSettingsActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
}

open class TrackingWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        TrackingWidgets.onUpdate(context, goAsync())
        GroupSync.scheduleWidgetRefresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        TrackingWidgets.onUpdate(context, goAsync())
    }

    override fun onDeleted(context: Context, ids: IntArray) = TrackingWidgets.delete(context, ids)
}

class PersonalActivityWidget : TrackingWidgetProvider()
class GroupLeaderboardWidget : TrackingWidgetProvider()
