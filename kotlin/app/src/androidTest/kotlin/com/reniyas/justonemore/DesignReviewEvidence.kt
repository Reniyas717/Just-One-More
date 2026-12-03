package com.reniyas.justonemore

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.File
import java.time.LocalDate

/** Native component captures with synthetic data, restricted to the isolated debug package. */
internal object DesignReviewEvidence {
    fun capture(runner: Instrumentation) {
        val context = runner.targetContext
        check(BuildConfig.DEBUG && context.packageName.endsWith(".debug"))
        val settings = TrackingSettings(context)
        val originalTheme = settings.theme
        val activity = runner.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val groups = context.getSharedPreferences("groups", Context.MODE_PRIVATE)
        check(groups.all.isEmpty()) { "Design captures require a clean debug installation." }
        try {
            groups.edit()
                .putString("custom_supabase_url", "https://review-fixture.supabase.co")
                .putString("custom_supabase_key", "synthetic-review-key")
                .putString("user_id", "review-owner")
                .putString("display_name", "Reni")
                .putString("selected_group_id", "review-group")
                .putString("groups_cache_json", """[{"id":"review-group","name":"Weekend crew","invite_code":"DEMO01","tracked_apps":["INSTAGRAM","YOUTUBE"],"default_metric":"ITEMS"}]""")
                .putString("lb_cache_review-group_1d", """[
                    {"user_id":"review-owner","display_name":"Reni","role":"owner","ig_reels_seen":3,"yt_shorts_seen":2},
                    {"user_id":"review-alex","display_name":"Alex","ig_reels_seen":2,"yt_shorts_seen":1},
                    {"user_id":"review-sam","display_name":"Sam","ig_reels_seen":1}
                ]""")
                .commit()
            for (theme in listOf(WidgetTheme.LIGHT, WidgetTheme.DARK)) {
                settings.theme = if (theme == WidgetTheme.LIGHT) AppTheme.LIGHT else AppTheme.DARK
                runner.runOnMainSync {
                    val style = ScreenStyle(theme.themedContext(context))
                    check(ScreenStyle(WidgetTheme.APP.themedContext(context)).dark == style.dark)
                    val controller = GroupsViewController(activity, style) {}
                    try {
                        controller.selectWidgetGroup("review-group", false, GroupMetric.ITEMS)
                        val body = body(style)
                        controller.renderInto(body)
                        save(context, body, style.dp(390), "groups-${theme.name.lowercase()}")
                    } finally {
                        controller.destroy()
                    }
                    val report = body(style)
                    val today = LocalDate.now()
                    Dashboard(style).showApp(report, TrackedApp.INSTAGRAM,
                        AppTotal(UsageTotal(180_000), ContentTotal(seen = 3, likes = 1)),
                        listOf(DayUsage(today, 180_000, seen = 3, likes = 1)),
                        contentAvailable = true, likesAvailable = true)
                    save(context, report, style.dp(390), "report-${theme.name.lowercase()}")
                    for (kind in WidgetKind.entries) {
                        for (expanded in listOf(false, true)) {
                            val host = FrameLayout(style.context)
                            val remote = TrackingWidgets.preview(context, kind, theme, expanded)
                            val widget = remote.apply(style.context, host)
                            host.addView(widget, FrameLayout.LayoutParams(-1, -1))
                            val suffix = if (expanded) "expanded" else "compact"
                            save(context, host, style.dp(180),
                                "widget-${kind.name.lowercase()}-${theme.name.lowercase()}-$suffix",
                                style.dp(if (expanded) 150 else 110))
                        }
                    }
                    val widgetPrefs = context.getSharedPreferences("tracking_widgets", Context.MODE_PRIVATE)
                    TrackingWidgets.save(context, 999_001, WidgetOptions(GroupMetric.TIME, theme = theme))
                    check(TrackingWidgets.options(context, 999_001).theme == theme)
                    TrackingWidgets.delete(context, intArrayOf(999_001))
                    check(!widgetPrefs.contains("999001.theme"))
                }
                captureSummarySettings(runner, theme)
            }
            check(WidgetTheme.fromRaw("unknown") == WidgetTheme.APP)
        } finally {
            groups.edit().clear().commit()
            settings.theme = originalTheme
            runner.runOnMainSync { activity.finish() }
        }
    }

    private fun body(style: ScreenStyle): LinearLayout = style.vertical().apply {
        setBackgroundColor(style.background)
        setPadding(style.dp(16), style.dp(16), style.dp(16), style.dp(16))
    }

    private fun captureSummarySettings(runner: Instrumentation, theme: WidgetTheme) {
        val context = runner.targetContext
        android.util.Log.i("DesignEvidence", "Opening summary settings for $theme")
        val activity = runner.startActivitySync(Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_WIDGET_OPEN)
            .putExtra("widget_tab", "ACTIVITY")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
        val enabled = DailySummary.enabled(context)
        try {
            runner.waitForIdleSync()
            runner.runOnMainSync {
                val matches = arrayListOf<View>()
                activity.window.decorView.findViewsWithText(matches, "Settings", View.FIND_VIEWS_WITH_TEXT)
                val label = matches.filterIsInstance<android.widget.TextView>().last { it.text.toString() == "Settings" }
                check(generateSequence(label as View) { it.parent as? View }.first { it.isClickable }.performClick())
            }
            runner.waitForIdleSync()
            var toggle: android.widget.Switch? = null
            var toggleVisible = false
            val deadline = android.os.SystemClock.uptimeMillis() + 5_000
            while (!toggleVisible && android.os.SystemClock.uptimeMillis() < deadline) {
                runner.runOnMainSync {
                    val matches = arrayListOf<View>()
                    activity.window.decorView.findViewsWithText(matches, "Daily summary at 11 PM", View.FIND_VIEWS_WITH_TEXT)
                    toggle = matches.filterIsInstance<android.widget.Switch>().single()
                    val viewport = generateSequence(toggle!!.parent as? View) { it.parent as? View }
                        .filterIsInstance<android.widget.ScrollView>().first()
                    val position = IntArray(2).also(toggle!!::getLocationOnScreen)
                    val origin = IntArray(2).also(viewport::getLocationOnScreen)
                    toggleVisible = toggle!!.width > 0 && toggle!!.height > 0 && viewport.height > 0 &&
                        position[1] >= origin[1] && position[1] + toggle!!.height <= origin[1] + viewport.height
                    if (!toggleVisible && toggle!!.height > 0 && viewport.height > 0) {
                        viewport.scrollBy(0, position[1] - origin[1] - viewport.height / 3)
                    }
                }
                android.os.SystemClock.sleep(50)
            }
            check(toggleVisible) { "Summary toggle is outside the visible Settings viewport" }
            val drawn = java.util.concurrent.CountDownLatch(1)
            runner.runOnMainSync {
                activity.window.decorView.postOnAnimation {
                    activity.window.decorView.postOnAnimation { drawn.countDown() }
                }
            }
            check(drawn.await(2, java.util.concurrent.TimeUnit.SECONDS)) { "Settings did not draw after scrolling" }
            val directory = File(context.filesDir, "design-review").apply { mkdirs() }
            runner.uiAutomation.takeScreenshot().let { bitmap ->
                try {
                    File(directory, "summary-settings-${theme.name.lowercase()}.png").outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { bitmap.recycle() }
            }
            // Exercise opt-out through the real Settings control without prompting for permission.
            if (enabled) {
                runner.runOnMainSync { toggle!!.performClick() }
                check(!DailySummary.enabled(context)) { "Summary opt-out was not saved" }
            }
        } finally {
            DailySummary.setEnabled(context, enabled)
            runner.runOnMainSync { activity.finishAndRemoveTask() }
        }
    }

    private fun save(context: Context, view: View, width: Int, name: String, height: Int? = null) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height ?: 0,
                if (height == null) View.MeasureSpec.UNSPECIFIED else View.MeasureSpec.EXACTLY))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bitmap))
            val directory = File(context.filesDir, "design-review").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }
}
