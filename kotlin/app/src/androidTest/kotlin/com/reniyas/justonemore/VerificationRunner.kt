package com.reniyas.justonemore

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import java.time.LocalDate

class VerificationRunner : Instrumentation() {
    private var probe = false
    private var designEvidence = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        probe = arguments?.getString("controls") == "true"
        designEvidence = arguments?.getString("designEvidence") == "true"
        start()
    }

    override fun onStart() {
        if (designEvidence) {
            try {
                DesignReviewEvidence.capture(this)
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "PASS Design review captures\n") })
            } catch (failure: Exception) {
                finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", "FAIL ${failure.stackTraceToString()}\n") })
            }
            return
        }
        if (probe) {
            ControlProbe.inspect(this)
            return
        }
        val checks = listOf(
            "the main activity opens its dashboard" to ::launchDashboard,
            "each featured app opens its own report and returns to Activity" to ::reportNavigation,
            "refresh opens on Activity, Groups, Settings and app reports" to ::refreshNavigation,
            "foreground time stops at app changes and screen off" to ::foreground,
            "tracking windows exclude paused activity and clip at midnight" to ::optInWindows,
            "feed scrolls fold fling frames and ignore horizontal motion" to ::feedScrolls,
            "video page hints do not count the same visit twice" to ::videoPages,
            "video entries and three-second stays count once" to ::video,
            "daily summaries follow local time and rank recorded activity" to ::dailySummaryTiming,
            "daily summary notifications deduplicate and respect opt-out" to ::dailySummaryNotification,
            "daily reports sum counts and keep the longest session" to ::storage,
            "like and upvote controls distinguish adds from removals" to ::likeActions,
            "release update metadata validates editions, versions, and checksums" to ::appUpdater,
            "the likes migration preserves existing activity history" to ::migration,
            "chart bounds include the tallest bar and expand with the data" to ::chartScale,
            "a single-app spike cannot expand either chart to fill the dashboard" to ::chartHeight,
            "daily scroll and time caps evaluate surface scope, extensions, and midnight resets" to ::dailyCaps,
            "payment pause state and accessibility shortcut target the content service" to ::paymentPauseState,
            "groups sync parsing and daily stats export produce valid leaderboard payloads" to ::groupsAndStats
        )
        val report = Bundle()
        var passed = 0
        val details = checks.map { (name, check) ->
            try {
                check()
                passed++
                "PASS $name"
            } catch (failure: Exception) {
                "FAIL $name: ${failure.stackTraceToString()}"
            }
        }
        report.putString("stream", "\n" + details.joinToString("\n") + "\n$passed/${checks.size} checks passed\n" +
            if (passed == checks.size) "VERIFICATION_PASSED\n" else "VERIFICATION_FAILED\n")
        finish(if (passed == checks.size) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
    }

    private fun feedScrolls() {
        val position = FeedPosition()
        check(position.observe(1 to 1, 0, 0) == null)
        check(position.observe(1 to 1, 100, 0) == 1)
        check(position.observe(1 to 1, 100, 0) == null)
        check(position.observe(1 to 1, 50, 0) == -1)
        check(position.observe(1 to 2, 200, 5) == null)
        check(position.observe(1 to 2, 200, 6) == 1)
        position.reset()
        check(position.observe(1 to 2, 200, 7) == null)
        val scrolls = FeedScrolls()
        check(!FeedScrolls.isVertical(70, 5))
        check(!FeedScrolls.isVertical(0, 0))
        check(FeedScrolls.isVertical(0, -1))
        check(FeedScrolls.isVertical(2, -25))
        check(scrolls.observe(100, 40))
        check(!scrolls.observe(180, 15))
        check(!scrolls.observe(185, 9))
        check(!scrolls.observe(185, 9))
        check(scrolls.observe(220, -30))
        check(!scrolls.observe(230, -20))
        check(scrolls.observe(500, -25))
        scrolls.reset()
        check(scrolls.observe(550, -25))
    }

    private fun dailySummaryTiming() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val before = java.time.ZonedDateTime.of(2026, 12, 3, 22, 59, 0, 0, zone)
        check(DailySummary.nextDelivery(before, false) == before.withHour(23).withMinute(0))
        val after = before.withHour(23).withMinute(10)
        check(DailySummary.nextDelivery(after, false) == after)
        check(DailySummary.nextDelivery(after, true).toLocalDate() == after.toLocalDate().plusDays(1))
        check(DailySummary.nextDelivery(after, true).hour == 23)
        val dst = java.time.ZonedDateTime.of(2026, 3, 7, 23, 30, 0, 0, java.time.ZoneId.of("America/New_York"))
        val next = DailySummary.nextDelivery(dst, true)
        check(next.hour == 23 && next.toLocalDate() == dst.toLocalDate().plusDays(1))
        check(java.time.Duration.between(dst, next).toMinutes() == 22 * 60L + 30)
        val lines = DailySummary.lines(mapOf(
            TrackedApp.INSTAGRAM to AppTotal(UsageTotal(90_000), ContentTotal(seen = 3, likes = 1)),
            TrackedApp.X to AppTotal(content = ContentTotal(seen = 5)),
            TrackedApp.REDDIT to AppTotal(content = ContentTotal(likes = 2)),
            TrackedApp.SNAPCHAT to AppTotal()))
        check(lines.size == 3)
        check(lines[0].contains("3 Reels viewed") && lines[0].contains("1 min"))
        check(lines[1].contains("5 feed scrolls"))
        check(lines[2].contains("2 upvotes"))
        check(DailySummary.lines(emptyMap()).isEmpty())
    }

    private fun dailySummaryNotification() {
        val context = targetContext
        val prefs = context.getSharedPreferences("daily_summary", android.content.Context.MODE_PRIVATE)
        val originalEnabled = DailySummary.enabled(context)
        val originalSent = prefs.getString("sent_day", null)
        val permitted = CapNotifier.hasPermission(context)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        fun eventually(message: String, condition: () -> Boolean) {
            val deadline = android.os.SystemClock.uptimeMillis() + 3_000
            while (!condition()) {
                check(android.os.SystemClock.uptimeMillis() < deadline) { message }
                android.os.SystemClock.sleep(50)
            }
        }
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(command))
                .use { it.readBytes() }
        }
        try {
            if (!permitted) shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
            eventually("Notification permission did not become available") {
                CapNotifier.hasPermission(context) && manager.areNotificationsEnabled()
            }
            prefs.edit().remove("sent_day").commit()
            DailySummary.setEnabled(context, true)
            val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java)
            val job = scheduler.getPendingJob(DailySummarySchedule.ID) ?: error("Summary was not scheduled")
            check(job.isPersisted && job.extras.getString("zone") == java.time.ZoneId.systemDefault().id)
            val day = LocalDate.of(2001, 1, 2)
            StatsDatabase.get(context).addContent(day, TrackedApp.INSTAGRAM, ContentTotal(seen = 3))
            check(DailySummary.deliver(context, day))
            check(!DailySummary.deliver(context, day))
            eventually("Summary notification was not posted") {
                manager.activeNotifications.any { it.id == DailySummary.NOTIFICATION_ID }
            }
            val notification = manager.activeNotifications.single { it.id == DailySummary.NOTIFICATION_ID }.notification
            check(notification.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString().contains("3 Reels viewed"))
            check(!DailySummary.deliver(context, day.minusDays(1)))
            DailySummary.setEnabled(context, false)
            check(scheduler.getPendingJob(DailySummarySchedule.ID) == null)
            eventually("Summary notification was not removed after opt-out") {
                manager.activeNotifications.none { it.id == DailySummary.NOTIFICATION_ID }
            }
            check(!DailySummary.deliver(context, day.plusDays(1)))
        } finally {
            prefs.edit().putBoolean("enabled", originalEnabled).putString("sent_day", originalSent).commit()
            context.getSystemService(android.app.job.JobScheduler::class.java).cancel(DailySummarySchedule.ID)
            context.getSystemService(android.app.NotificationManager::class.java).cancel(DailySummary.NOTIFICATION_ID)
            StatsDatabase.get(context).writableDatabase.delete("content", "day = ?", arrayOf("2001-01-02"))
            // Revoking a runtime permission kills the instrumented process. CI clears
            // this isolated installation after the suite instead.
        }
    }

    private fun videoPages() {
        check(VideoPageIndex.selected(Counter.SHORTS, "reel_recycler", 2, 2) == 2)
        check(VideoPageIndex.selected(Counter.REELS, "clips_viewer_view_pager", 2, 2) == 2)
        check(VideoPageIndex.selected(Counter.REELS, "direct_message_list", 2, 2) == null)
        check(VideoPageIndex.selected(Counter.SHORTS, "reel_recycler", 2, 3) == null)
        check(VideoPageIndex.selected(Counter.SHORTS, "reel_recycler", -1, -1, selectedItem = 2) == 2)
        check(VideoPageIndex.selected(Counter.SHORTS, "reel_recycler", 1, 3, selectedItem = 2) == 2)
        check(VideoPageIndex.selected(Counter.SHORTS, "results", -1, -1, selectedItem = 2) == null)
        val shorts = VideoPages()
        val shortsCounter = VideoCounter()
        val selections = listOf(0, 0, 1, 1, 2, 2)
        val shortsViews = selections.mapIndexed { callback, selected ->
            val index = VideoPageIndex.selected(Counter.SHORTS, "reel_recycler", -1, -1, selected)
            shortsCounter.observe(shorts.observe(null, index), callback.toLong()).seen
        }
        check(shortsViews == listOf(1, 0, 1, 0, 1, 0))
        val transition = VideoCounter()
        check(transition.observe(1, 0) == VideoChange(seen = 1))
        transition.pause()
        check(transition.observe(1, 10_000) == VideoChange())
        check(transition.tick(12_999) == VideoChange())
        check(transition.tick(13_000) == VideoChange(stayed = 1))
        transition.pause()
        check(transition.observe(3, 14_000) == VideoChange(seen = 1))
        check(transition.observe(4, 14_100) == VideoChange(seen = 1))
        check(transition.observe(5, 14_200) == VideoChange(seen = 1))
        check(transition.observe(5, 14_300) == VideoChange())
        val anchored = VideoPages()
        check(anchored.observe(null, null) == 1)
        check(anchored.observe(null, 14) == 1)
        check(anchored.observe(null, 15) == 2)
        check(anchored.observe(null, 16) == 3)
        val unanchored = VideoPages()
        check(unanchored.observe(123, null) == 1)
        check(unanchored.observe(null, 1, movedWithoutAnchor = true) == 2)
        check(unanchored.observe(456, 1) == 2)
        val viewed = VideoCounter()
        val threeViews = viewed.observe(1, 0).seen +
            viewed.observe(2, 100).seen + viewed.observe(3, 200).seen
        check(threeViews == 3)
        check(viewed.observe(3, 300).seen == 0)
        val pages = VideoPages()
        check(pages.observe(null, null) == 1)
        check(pages.observe(123, null) == 1)
        check(pages.observe(123, 0) == 1)
        check(pages.observe(null, 0) == 1)
        check(pages.observe(123, 1) == 2)
        check(pages.observe(456, 1) == 2)
        check(pages.observe(789, 1) == 2)
        check(pages.observe(456, 2) == 3)
        pages.reset()
        check(pages.observe(null, 0) == 1)
        pages.reset()
        check(pages.observe(null, null) == 1)
        check(pages.observe(null, 1) == 1)
        check(pages.observe(null, 2) == 2)
        pages.reset()
        check(pages.observe(123, null) == 1)
        check(pages.observe(456, null) == 2)
        check(pages.observe(789, null, allowTitleChange = false) == 2)
        check(pages.observe(111, null, allowTitleChange = false) == 2)
        check(pages.observe(222, null, allowTitleChange = true) == 3)
    }

    private fun launchDashboard() {
        val intent = Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = startActivitySync(intent)
        try {
            check(activity.findViewById<android.view.ViewGroup>(android.R.id.content).childCount > 0)
        } finally {
            runOnMainSync { activity.finish() }
        }
    }

    private fun reportNavigation() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var completed = 0
        try {
            runOnMainSync {
                for (app in listOf(TrackedApp.X, TrackedApp.YOUTUBE, TrackedApp.INSTAGRAM, TrackedApp.REDDIT)) {
                    val matches = arrayListOf<View>()
                    activity.window.decorView.findViewsWithText(matches, app.reportTitle, View.FIND_VIEWS_WITH_TEXT)
                    val label = matches.filterIsInstance<TextView>().lastOrNull { it.text == app.reportTitle }
                        ?: break
                    val row = generateSequence(label as View) { it.parent as? View }.firstOrNull { it.isClickable }
                    if (row?.performClick() != true) break
                    matches.clear()
                    activity.window.decorView.findViewsWithText(matches, "Back to Activity",
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    if (matches.firstOrNull { it.contentDescription == "Back to Activity" }?.performClick() != true) break
                    completed++
                }
            }
            check(completed == 4) { "$completed reports opened and returned" }
        } finally {
            runOnMainSync { activity.finish() }
        }
    }

    private fun refreshNavigation() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            waitForIdleSync()
            for (page in listOf("Settings", "Groups", "Activity", TrackedApp.INSTAGRAM.reportTitle)) {
                runOnMainSync {
                    val matches = arrayListOf<View>()
                    activity.window.decorView.findViewsWithText(matches, page,
                        View.FIND_VIEWS_WITH_TEXT or View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    val target = matches.firstNotNullOfOrNull { view ->
                        generateSequence(view) { it.parent as? View }.firstOrNull { it.isClickable }
                    }
                    check(target?.performClick() == true) { "Could not open $page" }
                    matches.clear()
                    activity.window.decorView.findViewsWithText(matches, "Refresh page",
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    if (matches.isEmpty()) activity.window.decorView.findViewsWithText(matches, "Refreshing",
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    val refresh = matches.firstOrNull() ?: error("Refresh is missing on $page")
                    if (refresh.isEnabled) check(refresh.performClick())
                }
                waitForIdleSync()
            }
        } finally {
            runOnMainSync { activity.finish() }
        }
    }

    private fun chartScale() {
        check(chartUpperBound(0) == 120_000L)
        check(chartUpperBound(60 * 60_000L) == 60 * 60_000L)
        check(chartUpperBound(60 * 60_000L + 1) == 90 * 60_000L)
        val ordered = orderedShareApps(
            mapOf(
                TrackedApp.INSTAGRAM to AppTotal(UsageTotal(10_000L, 10_000L)),
                TrackedApp.REDDIT to AppTotal(UsageTotal(90_000L, 60_000L)),
                TrackedApp.X to AppTotal(UsageTotal(30_000L, 30_000L)),
                TrackedApp.SNAPCHAT to AppTotal(UsageTotal(0L, 0L))
            )
        )
        check(ordered == listOf(TrackedApp.REDDIT, TrackedApp.X, TrackedApp.INSTAGRAM))
    }

    private fun chartHeight() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var heights = emptyList<Int>()
        var expected = emptyList<Int>()
        try {
            runOnMainSync {
                val style = ScreenStyle(activity)
                val date = LocalDate.now()
                val strip = ShareStrip(style, listOf(3_600_000L, 0L, 0L))
                val week = WeekChart(style, List(7) { offset ->
                    DayUsage(
                        day = date.minusDays((6 - offset).toLong()),
                        milliseconds = if (offset == 6) 3_600_000L else null,
                        seen = if (offset == 6) 42L else 0L
                    )
                }, itemUnit = "Reels")
                week.selectDay(6)
                check(week.contentDescription.toString().startsWith("Selected:"))
                week.selectDay(null)
                val width = View.MeasureSpec.makeMeasureSpec(style.dp(320), View.MeasureSpec.EXACTLY)
                val height = View.MeasureSpec.makeMeasureSpec(style.dp(600), View.MeasureSpec.AT_MOST)
                heights = listOf(strip, week).map {
                    it.measure(width, height)
                    it.measuredHeight
                }
                expected = listOf(style.dp(48), style.dp(192))
            }
            check(heights == expected) { "Measured chart heights $heights instead of $expected" }
        } finally {
            runOnMainSync { activity.finish() }
        }
    }

    private fun foreground() {
        val instagram = TrackedApp.INSTAGRAM
        val x = TrackedApp.X
        val events = sequenceOf(
            UsageSignal(10, UsageTransition.ENTER, instagram),
            UsageSignal(15, UsageTransition.ENTER, instagram),
            UsageSignal(30, UsageTransition.ENTER, x),
            UsageSignal(32, UsageTransition.EXIT, instagram),
            UsageSignal(40, UsageTransition.SCREEN_OFF),
            UsageSignal(50, UsageTransition.ENTER, instagram),
            UsageSignal(60, UsageTransition.ENTER)
        )
        check(
            UsageTimeline.sessions(events, 75) == listOf(
                UsageSession(instagram, 10, 30),
                UsageSession(x, 30, 40),
                UsageSession(instagram, 50, 60)
            )
        )
        val activitySwitch = sequenceOf(
            UsageSignal(10, UsageTransition.ENTER, instagram, "FeedActivity"),
            UsageSignal(20, UsageTransition.ENTER, instagram, "ReelActivity"),
            UsageSignal(21, UsageTransition.EXIT, instagram, "FeedActivity"),
            UsageSignal(40, UsageTransition.EXIT, instagram, "ReelActivity")
        )
        check(UsageTimeline.sessions(activitySwitch, 50) == listOf(UsageSession(instagram, 10, 40)))
    }

    private fun optInWindows() {
        val context = targetContext.createDeviceProtectedStorageContext()
        context.deleteSharedPreferences("tracking")
        val settings = TrackingSettings(context)
        val app = TrackedApp.INSTAGRAM
        try {
            settings.setActive(true, 20)
            settings.select(app, false, 35)
            settings.select(app, true, 45)
            settings.setActive(false, 70)
            settings.setActive(true, 90)
            val windows = settings.windows(app, 100)
            check(windows == listOf(TrackingWindow(20, 35), TrackingWindow(45, 70), TrackingWindow(90, 100)))
            val clipped = UsageTimeline.intersect(UsageSession(app, 10, 100), windows, 30, 80)
            check(clipped == listOf(UsageSession(app, 30, 35), UsageSession(app, 45, 70)))
            val overlapping = listOf(TrackingWindow(45, 70), TrackingWindow(20, 50), TrackingWindow(20, 50))
            check(UsageTimeline.intersect(UsageSession(app, 10, 100), overlapping, 0, 100) ==
                listOf(UsageSession(app, 20, 70)))
            settings.setActive(false, 110)
            settings.setContentEnabled(true)
            check(settings.active && settings.contentEnabled)
            settings.setActive(false)
            check(!settings.active && settings.contentEnabled)
        } finally {
            context.deleteSharedPreferences("tracking")
        }
    }

    private fun video() {
        val counter = VideoCounter()
        check(counter.observe(2, 1_000) == VideoChange(seen = 1))
        check(counter.observe(2, 2_999) == VideoChange())
        check(counter.observe(3, 3_000) == VideoChange(seen = 1))
        check(counter.tick(5_999) == VideoChange())
        check(counter.tick(6_000) == VideoChange(stayed = 1))
        check(counter.tick(9_000) == VideoChange())
        check(counter.observe(2, 9_200) == VideoChange(seen = 1))
        counter.reset()
        check(counter.tick(13_000) == VideoChange())
    }

    private fun likeActions() {
        check(LikeActions.actionState(listOf("Undo upvote", "Downvote")) == "undo upvote")
        check(LikeActions.isAdded(TrackedApp.REDDIT, "", "undo upvote", false))
        val reactions = ReactionCounter<Int>()
        reactions.observe(1, false)
        check(reactions.begin(1))
        reactions.observe(1, true)
        check(reactions.complete(1, true))
        check(reactions.begin(1))
        check(!reactions.complete(1, true))
        check(reactions.begin(1))
        check(!reactions.complete(1, false))
        check(reactions.begin(1))
        check(reactions.complete(1, true))
        reactions.observe(2, true)
        check(reactions.begin(2))
        check(!reactions.complete(2, true))
        check(reactions.begin(3))
        check(!reactions.complete(3, true))
        val passive = ReactionCounter<Int>()
        check(!passive.observe(10, true, countTransition = true))
        check(!passive.observe(11, false, countTransition = true))
        check(passive.observe(11, true, countTransition = true))
        check(!passive.observe(11, true, countTransition = true))
        check(!passive.observe(11, false, countTransition = true))
        check(passive.observe(11, true, countTransition = true))
        val x = TrackedApp.X
        check(LikeActions.isControl(x, "", "Like", ""))
        check(LikeActions.isControl(x, "", "Unlike", ""))
        check(LikeActions.isControl(x, "", "Undo Like", ""))
        check(LikeActions.isAdded(x, "Unlike", "", false))
        check(LikeActions.isAdded(x, "Undo Like", "", false))
        check(!LikeActions.isAdded(x, "Like", "", false))
        check(!LikeActions.isControl(x, "", "Reply", ""))
        check(!LikeActions.isControl(x, "", "Dislike", ""))
        check(LikeActions.parseInstagramLikeCount("Like number is 1845. View likes") == 1845L)
        check(LikeActions.parseInstagramLikeCount("Like number is 1,234. View likes") == 1234L)
        check(LikeActions.parseInstagramLikeCount("Like number is 12.4K. View likes") == null)
        val shorts = TrackedApp.YOUTUBE
        check(LikeActions.isControl(shorts, "like_button", "", ""))
        check(LikeActions.isAdded(shorts, "Like this video", "Liked", false))
        val reddit = TrackedApp.REDDIT
        check(LikeActions.isControl(reddit, "upvote_button", "", ""))
        check(LikeActions.isControl(reddit, "", "Remove upvote", ""))
        check(LikeActions.isAdded(reddit, "Upvote", "", true))
        check(!LikeActions.isAdded(reddit, "Upvote", "", false))
        check(!LikeActions.isControl(reddit, "", "Downvote", ""))
        check(!LikeActions.isControl(reddit, "", "Like", ""))

        val fb = TrackedApp.FACEBOOK
        check(LikeActions.isControl(fb, "ufi_like", "", ""))
        check(LikeActions.isControl(fb, "", "Like button", ""))
        check(LikeActions.isControl(fb, "", "Remove Love reaction", ""))
        check(LikeActions.isAdded(fb, "Unlike", "", false))
        check(LikeActions.isAdded(fb, "Remove Love reaction", "", false))
        check(LikeActions.isAdded(fb, "Reacted with Like", "", false))
        check(!LikeActions.isAdded(fb, "Like", "", false))
        check(!LikeActions.isControl(fb, "", "Comment", ""))
        check(!LikeActions.isControl(fb, "", "Share", ""))
    }

    private fun migration() {
        migrate(1)
        migrate(2)
    }

    private fun appUpdater() {
        check(AppUpdater.isNewerVersion("v0.5.0", "0.4.0"))
        check(AppUpdater.isNewerVersion("0.4.1", "0.4.0"))
        check(AppUpdater.isNewerVersion("1.0.0", "0.9.9"))
        check(!AppUpdater.isNewerVersion("v0.5.0", "0.5.0"))
        check(!AppUpdater.isNewerVersion("0.4.0", "0.5.0"))
        check(!AppUpdater.isNewerVersion("invalid", "0.5.0"))
        check(AppUpdater.isSafeDownloadUrl("https://github.com/Reniyas717/Just-One-More/releases/download/v0.5.0/just-one-more.apk"))
        check(AppUpdater.isSafeDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset-2e65be/example.apk"))
        check(!AppUpdater.isSafeDownloadUrl("http://github.com/Reniyas717/Just-One-More/releases/download/v0.5.0/just-one-more.apk"))
        check(!AppUpdater.isSafeDownloadUrl("https://evil.example.com/just-one-more.apk"))

        val usageHash = "a".repeat(64)
        val fullHash = "b".repeat(64)
        val json = """
            {
              "tag_name": "v0.5.0",
              "draft": false,
              "prerelease": false,
              "body": "### Changes\n\n- Added auto-updates.\n\n### APK SHA-256\n\n- `just-one-more.apk`: `$usageHash`",
              "assets": [
                {
                  "name": "just-one-more.apk",
                  "browser_download_url": "https://github.com/Reniyas717/Just-One-More/releases/download/v0.5.0/just-one-more.apk",
                  "size": 2500000,
                  "digest": "sha256:$usageHash"
                },
                {
                  "name": "just-one-more-full.apk",
                  "browser_download_url": "https://github.com/Reniyas717/Just-One-More/releases/download/v0.5.0/just-one-more-full.apk",
                  "size": 2600000,
                  "digest": "sha256:$fullHash"
                }
              ]
            }
        """.trimIndent()
        val usageRelease = AppUpdater.parseRelease(json, feedTracking = false)
        check(usageRelease != null && usageRelease.version == "0.5.0" && usageRelease.sha256 == usageHash)
        check(usageRelease.downloadUrl.endsWith("/just-one-more.apk") && usageRelease.notes == "### Changes\n\n- Added auto-updates.")
        val fullRelease = AppUpdater.parseRelease(json, feedTracking = true)
        check(fullRelease != null && fullRelease.version == "0.5.0" && fullRelease.sha256 == fullHash)
        check(fullRelease.downloadUrl.endsWith("/just-one-more-full.apk"))
    }

    private fun migrate(legacyVersion: Int) {
        val name = "migration-${System.nanoTime()}.db"
        val day = LocalDate.of(2001, 1, 1)
        val app = TrackedApp.INSTAGRAM
        try {
            targetContext.openOrCreateDatabase(name, 0, null).use { legacy ->
                legacy.execSQL(
                    "CREATE TABLE content (day TEXT, app TEXT, seen INTEGER, stayed INTEGER, " +
                        "milliseconds INTEGER, PRIMARY KEY (day, app))"
                )
                legacy.execSQL(
                    "CREATE TABLE usage (day TEXT, app TEXT, milliseconds INTEGER, longest INTEGER, " +
                        "collected INTEGER, PRIMARY KEY (day, app))"
                )
                legacy.execSQL("INSERT INTO content VALUES (?, ?, 4, 2, 12)", arrayOf(day.toString(), app.name))
                legacy.execSQL("INSERT INTO usage VALUES (?, ?, 100, 80, 1)", arrayOf(day.toString(), app.name))
                if (legacyVersion == 2) legacy.execSQL("ALTER TABLE content ADD COLUMN likes INTEGER NOT NULL DEFAULT 0")
                legacy.version = legacyVersion
            }
            StatsDatabase.open(targetContext, name).use { upgraded ->
                val expected = AppTotal(UsageTotal(100, 80), ContentTotal(4, 2, 12))
                check(upgraded.totals(day, day)[app] == expected)
                upgraded.addContent(day, app, ContentTotal(likes = 1, posts = 2))
                check(upgraded.totals(day, day)[app] == expected.copy(content = expected.content.copy(likes = 1, posts = 2)))
            }
        } finally {
            targetContext.deleteDatabase(name)
        }
    }

    private fun storage() {
        val db = StatsDatabase.get(targetContext)
        val day = LocalDate.of(2001, 1, 1)
        val tomorrow = day.plusDays(1)
        val app = TrackedApp.INSTAGRAM
        try {
            db.saveUsage(mapOf(day to mapOf(app to UsageTotal(30, 20))), 100)
            db.saveUsage(mapOf(day to mapOf(app to UsageTotal(1, 1))), 90)
            db.saveUsage(mapOf(tomorrow to mapOf(app to UsageTotal(20, 15))), 100)
            db.saveUsage(mapOf(tomorrow.plusDays(1) to mapOf(app to UsageTotal())), 100)
            db.addContent(day, app, ContentTotal(seen = 2, stayed = 1, milliseconds = 50))
            db.addContent(day, app, ContentTotal(seen = 1, milliseconds = 20, likes = 2))
            db.addContent(tomorrow, app, ContentTotal(seen = 4, stayed = 2, milliseconds = 25, likes = 1))
            check(db.totals(day, day)[app] == AppTotal(UsageTotal(30, 20), ContentTotal(3, 1, 70, 2)))
            check(db.totals(day, tomorrow)[app] == AppTotal(UsageTotal(50, 20), ContentTotal(7, 3, 95, 3)))
            val week = db.week(app, tomorrow.plusDays(2))
            check(week.size == 7 && week.first().day == day.minusDays(3))
            check(week[3] == DayUsage(day, 30L, seen = 3L, likes = 2L) && week[4] == DayUsage(tomorrow, 20L, seen = 4L, likes = 1L))
            check(week[5].milliseconds == 0L && week[6].milliseconds == null)
        } finally {
            for (table in listOf("usage", "content")) {
                db.writableDatabase.delete(table, "day BETWEEN ? AND ?",
                    arrayOf(day.toString(), tomorrow.plusDays(1).toString()))
            }
        }
    }

    private fun dailyCaps() {
        val igPolicy = CapPolicy(itemLimit = 200L, scope = CapBlockScope.SURFACE_ONLY)
        val below = AppCaps.evaluate(TrackedApp.INSTAGRAM, igPolicy, usedItems = 159L, usedMillis = 0L, onSurface = true)
        check(below.itemProgress?.nearLimit == false && !below.blockAppNow)

        val near = AppCaps.evaluate(TrackedApp.INSTAGRAM, igPolicy, usedItems = 160L, usedMillis = 0L, onSurface = true)
        check(near.itemProgress?.nearLimit == true && !near.itemProgress.reached && !near.blockAppNow)

        val dms = AppCaps.evaluate(TrackedApp.INSTAGRAM, igPolicy, usedItems = 200L, usedMillis = 0L, onSurface = false)
        check(dms.itemProgress?.reached == true && !dms.blockAppNow)

        val reels = AppCaps.evaluate(TrackedApp.INSTAGRAM, igPolicy, usedItems = 200L, usedMillis = 0L, onSurface = true)
        check(reels.blockAppNow && reels.triggeredKind == CapKind.ITEMS)

        val extended = AppCaps.evaluate(
            TrackedApp.INSTAGRAM,
            igPolicy.copy(itemBonusToday = 25L),
            usedItems = 200L,
            usedMillis = 0L,
            onSurface = true
        )
        check(extended.itemProgress?.limit == 225L && !extended.blockAppNow)

        val wholeAppTime = AppCaps.evaluate(
            TrackedApp.INSTAGRAM,
            igPolicy.copy(timeLimitMinutes = 30L),
            usedItems = 10L,
            usedMillis = 30L * 60_000L,
            onSurface = false
        )
        check(wholeAppTime.blockAppNow && wholeAppTime.triggeredKind == CapKind.TIME)

        val unlocked = AppCaps.evaluate(
            TrackedApp.INSTAGRAM,
            igPolicy.copy(timeLimitMinutes = 30L, unlockedToday = true),
            usedItems = 250L,
            usedMillis = 45L * 60_000L,
            onSurface = true
        )
        check(!unlocked.blockAppNow && unlocked.itemProgress == null && unlocked.timeProgress == null)

        val settings = TrackingSettings(targetContext)
        val savedItemCap = settings.itemCap(TrackedApp.TIKTOK)
        val savedTimeCap = settings.timeCapMinutes(TrackedApp.TIKTOK)
        val savedScope = settings.capBlockScope(TrackedApp.TIKTOK)
        val day1 = LocalDate.of(2099, 5, 1)
        val day2 = day1.plusDays(1)
        try {
            settings.setTimeCapMinutes(TrackedApp.TIKTOK, 20L)
            settings.addTimeBonusMinutes(TrackedApp.TIKTOK, 15L, day1)
            check(settings.capPolicy(TrackedApp.TIKTOK, day1).effectiveTimeLimitMillis() == 35L * 60_000L)
            check(settings.capPolicy(TrackedApp.TIKTOK, day2).effectiveTimeLimitMillis() == 20L * 60_000L)
            settings.setUnlockedToday(TrackedApp.TIKTOK, true, day1)
            check(settings.isUnlockedToday(TrackedApp.TIKTOK, day1) && !settings.isUnlockedToday(TrackedApp.TIKTOK, day2))
            settings.resetTodayOverrides(TrackedApp.TIKTOK)
            check(!settings.isUnlockedToday(TrackedApp.TIKTOK, day1))
            check(settings.timeBonusMinutes(TrackedApp.TIKTOK, day1) == 0L)
        } finally {
            settings.setItemCap(TrackedApp.TIKTOK, savedItemCap)
            settings.setTimeCapMinutes(TrackedApp.TIKTOK, savedTimeCap)
            settings.setCapBlockScope(TrackedApp.TIKTOK, savedScope)
            settings.resetTodayOverrides(TrackedApp.TIKTOK)
        }

        check(TrackedApp.INSTAGRAM.surfaceOnlyOptionLabel().contains("DMs"))
        check(TrackedApp.YOUTUBE.surfaceOnlyOptionLabel().contains("Shorts"))
        check(!TrackedApp.YOUTUBE.surfaceOnlyOptionLabel().contains("DM", ignoreCase = true))
        check(!TrackedApp.YOUTUBE.surfaceOnlySummary().contains("DM", ignoreCase = true))
        check(!TrackedApp.YOUTUBE.surfaceOnlyOverlayNote().contains("DM", ignoreCase = true))

        val lightConfig = android.content.res.Configuration(targetContext.resources.configuration).apply {
            uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                android.content.res.Configuration.UI_MODE_NIGHT_NO
        }
        val darkConfig = android.content.res.Configuration(targetContext.resources.configuration).apply {
            uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val lightStyle = ScreenStyle(targetContext.createConfigurationContext(lightConfig))
        val darkStyle = ScreenStyle(targetContext.createConfigurationContext(darkConfig))
        check(!lightStyle.dark && darkStyle.dark)
        check(lightStyle.panel != darkStyle.panel && lightStyle.panel == android.graphics.Color.WHITE)
    }

    private fun paymentPauseState() {
        val context = targetContext.createDeviceProtectedStorageContext()
        context.deleteSharedPreferences("tracking")
        val settings = TrackingSettings(context)
        try {
            check(!settings.pausedForPayment)
            settings.setPausedForPayment(true)
            check(settings.pausedForPayment)
            settings.setPausedForPayment(false)
            check(!settings.pausedForPayment)

            val intent = accessibilitySettingsIntent(targetContext)
            check(intent.action == android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            val expectedComponent = android.content.ComponentName(
                targetContext,
                "${targetContext.packageName}.ContentTrackingService"
            ).flattenToString()
            check(intent.getStringExtra(":settings:fragment_args_key") == expectedComponent)
            CapNotifier.ensureChannels(targetContext)
        } finally {
            context.deleteSharedPreferences("tracking")
        }
    }

    private fun groupsAndStats() {
        check(GroupSync.parseMissingPermissions(
            """[{"user_id":"member","missing":["usage_access","accessibility","unknown"]},{"user_id":"other","missing":[]}]"""
        ) == mapOf("member" to listOf("Usage access", "Accessibility access")))
        check(GroupSync.parseMissingPermissions("invalid").isEmpty())

        check(GroupSync.normalizeInviteCode("ab-12 cd99") == "AB12CD")
        check(GroupSync.normalizeDisplayName("  Reni   Nadar  ") == "Reni Nadar")
        val groups = GroupSync.parseGroupsJson(
            """[{"id":"g1","name":"Squad","invite_code":"AB12CD","tracked_apps":["INSTAGRAM","FACEBOOK"],"default_metric":"LIKES"}]"""
        )
        check(groups.size == 1 && groups.first().inviteCode == "AB12CD")
        check(groups.first().trackedApps == setOf(TrackedApp.INSTAGRAM, TrackedApp.FACEBOOK))
        check(groups.first().defaultMetric == GroupMetric.LIKES)
        val board = GroupSync.parseLeaderboardJson(
            """[{"user_id":"u1","display_name":"Reni","role":"owner","ig_reels_seen":12,"yt_shorts_seen":3,"fb_reels_seen":8,"total_videos_seen":15,"group_items_seen":20,"total_likes_seen":6,"group_likes_seen":5,"ig_time_ms":60000,"yt_time_ms":30000,"fb_time_ms":40000,"total_time_ms":90000,"group_time_ms":100000}]"""
        )
        check(board.size == 1 && board.first().totalVideosSeen == 15L && board.first().fbReelsSeen == 8L)
        check(board.first().itemsFor(groups.first().trackedApps) == 20L)
        check(board.first().likesFor(groups.first().trackedApps) == 5L)
        check(board.first().timeFor(groups.first().trackedApps) == 100_000L)

        val memberRows = GroupSync.parseMemberDailyJson(
            """[{"day":"2026-12-01","app":"FACEBOOK","reels_seen":14,"likes_seen":3,"time_ms":45000}]"""
        )
        check(memberRows.size == 1 && memberRows.first().app == TrackedApp.FACEBOOK && memberRows.first().likes == 3L)

        val frame = RealtimeWire.encodeClientFrame(0x1, "ping".toByteArray(), byteArrayOf(1, 2, 3, 4))
        val parsed = RealtimeWire.readFrame(frame.inputStream())
        check(parsed != null && parsed.first && parsed.second == 0x1 && parsed.third.decodeToString() == "ping")
        check(RealtimeWire.isDataChangeEvent("""{"event":"postgres_changes","payload":{"data":{"type":"INSERT"}}}"""))
        check(!RealtimeWire.isDataChangeEvent("""{"event":"system"}"""))

        val db = StatsDatabase.get(targetContext)
        val day = LocalDate.of(2002, 2, 2)
        try {
            db.saveUsage(mapOf(day to mapOf(TrackedApp.FACEBOOK to UsageTotal(12_000L, 12_000L))), 10L)
            db.addContent(day, TrackedApp.FACEBOOK, ContentTotal(seen = 7L, likes = 2L))
            val rows = db.dailyAppStats(day, day)
            check(rows.any { it.app == TrackedApp.FACEBOOK && it.seen == 7L && it.likes == 2L && it.milliseconds == 12_000L })
        } finally {
            for (table in listOf("usage", "content")) {
                db.writableDatabase.delete(table, "day = ?", arrayOf(day.toString()))
            }
        }

        val activity = startActivitySync(
            Intent(targetContext, GroupsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        try {
            check(activity.findViewById<android.view.ViewGroup>(android.R.id.content).childCount > 0)
        } finally {
            runOnMainSync { activity.finish() }
        }
    }
}
