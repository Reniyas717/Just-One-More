package com.reniyas.justonemore

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ContentTrackingService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val video = VideoCounter()
    private lateinit var tracking: TrackingSettings
    private lateinit var capOverlay: CapOverlay
    private var activeApp: TrackedApp? = null
    private var onSurface = false
    private val pages = VideoPages()
    private var lastIndex: Int? = null
    private var lastFbPage: Int? = null
    private var currentVideoVisit: Int? = null
    private var lastIgLikeCount: Pair<Int, Long>? = null
    private val igFallbackLikedReels = mutableSetOf<Int>()
    private var lastTick = 0L
    private var missingSince = 0L
    private var pendingKey: Int? = null
    private var pendingSince = 0L
    private var videoMotionAt = 0L
    private val feedScrolls = FeedScrolls()
    private val feedPosition = FeedPosition()
    private var verifiedFeedSource: Pair<Int, Int>? = null
    private var registered = false
    private val reactions = ReactionCounter<Any>()
    private var capDay: LocalDate = LocalDate.now()
    private val seededItems = mutableMapOf<TrackedApp, Long>()
    private val sessionItems = mutableMapOf<TrackedApp, Long>()
    private var itemsSeeded = false
    private var activeUsageApp: TrackedApp? = null
    private var activeUsageBaseMs = 0L
    private var activeUsageBaseElapsed = 0L
    private var suppressOverlayUntil = 0L
    private var lastForegroundCheckWallMs = 0L
    private var rootMissingSince = 0L
    private val isBlockerShowing: Boolean
        get() = ::capOverlay.isInitialized && capOverlay.isShowing
    private val blockerShowingApp: TrackedApp?
        get() = if (::capOverlay.isInitialized) capOverlay.showingApp else null
    private val settingsChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && (key.startsWith("cap.notified.") || key == "paused_for_payment")) return@OnSharedPreferenceChangeListener
        if (activeApp?.let(::canTrack) != true) endSurface()
        if (!tracking.likesEnabled) {
            reactions.clear()
            lastIgLikeCount = null
            igFallbackLikedReels.clear()
            handler.removeCallbacks(reactionPoll)
        }
        subscribeToClicks()
        val existing = activeApp
        if (isBlockerShowing && existing != null) {
            if (canTrack(existing)) evaluateCaps(existing)
            return@OnSharedPreferenceChangeListener
        }
        val rootPkg = rootInActiveWindow?.packageName
        if (rootPkg == null && existing != null) {
            if (canTrack(existing)) evaluateCaps(existing) else endSurface()
            return@OnSharedPreferenceChangeListener
        }
        val current = TrackedApp.forPackage(rootPkg)?.takeIf(::canTrack)
        if (current != existing) {
            endSurface()
            activeApp = current
            if (current != null) onAppEntered(current)
        } else if (current != null) {
            evaluateCaps(current)
        }
    }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dismissBlocker()
            endSurface()
        }
    }
    private var inspectionPending = false
    private val inspectLater = Runnable {
        inspectionPending = false
        inspect()
    }
    private val checkStay = Runnable { inspect() }
    private val checkpoint = Runnable { inspect() }
    private val reactionPoll = Runnable { pollPassiveReactions() }
    private val timeCapCheck = Runnable { activeApp?.let(::evaluateCaps) }
    private val watchForeground = Runnable { checkForegroundExit() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        if (registered) {
            tracking.setPausedForPayment(false)
            CapNotifier.cancelPausedForPayment(this)
            PaymentPauseTileService.requestRefresh(this)
            subscribeToClicks()
            val current = TrackedApp.forPackage(rootInActiveWindow?.packageName)?.takeIf(::canTrack)
            if (current != activeApp) {
                endSurface()
                activeApp = current
            } else pauseSurface(SystemClock.elapsedRealtime())
            activeApp?.let(::onAppEntered)
            return
        }
        tracking = TrackingSettings(this)
        tracking.setPausedForPayment(false)
        CapNotifier.cancelPausedForPayment(this)
        capOverlay = CapOverlay(this)
        tracking.listen(settingsChanges)
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(screenOff, filter)
        registered = true
        subscribeToClicks()
        seedTodayTotals(LocalDate.now())
        activeApp = TrackedApp.forPackage(rootInActiveWindow?.packageName)?.takeIf(::canTrack)
        activeApp?.let(::onAppEntered)
        PaymentPauseTileService.requestRefresh(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!registered) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            syncOverlayShadeVisibility()
            return
        }
        val eventPkg = event.packageName?.toString()
        if (isBlockerShowing) {
            syncOverlayShadeVisibility()
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                eventPkg != null &&
                eventPkg != packageName &&
                eventPkg != blockerShowingApp?.packageName &&
                !isTransientSystemWindow(eventPkg, event.className?.toString())
            ) {
                dismissBlocker()
            } else {
                return
            }
        }
        if (eventPkg != null && isTransientSystemWindow(eventPkg, event.className?.toString())) {
            if (eventPkg == "com.android.systemui" || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                return
            }
        }
        val incoming = TrackedApp.forPackage(event.packageName)
        val app = activeApp
        if (incoming != app) {
            if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                (app != null || incoming == null || rootInActiveWindow?.packageName != event.packageName)) return
            endSurface()
            activeApp = incoming?.takeIf(::canTrack)
            activeApp?.let(::onAppEntered)
        }
        val current = activeApp ?: return
        if (!canTrack(current)) {
            endSurface()
            return
        }
        if (!canCountContent(current)) return
        val counter = current.counter ?: return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            countLike(current, event)
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !counter.isVideo) {
            lastFbPage = null
            verifiedFeedSource = null
        }
        val alreadyCapped = counter.isVideo && isAlreadyCappedForSurface(current)
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_SELECTED) {
            val source = event.source
            val id = ContentSignals.resourceId(source)
            if (!counter.isVideo && event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                countFeedScroll(current, counter, event, id, source)
            } else if (counter.isVideo) {
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED &&
                    FeedScrolls.isVertical(event.scrollDeltaX, event.scrollDeltaY)) {
                    videoMotionAt = SystemClock.elapsedRealtime()
                }
                // A settled pager index is useful even when Android supplies zero pixel deltas.
                ContentSignals.pageIndex(event, counter, id, source?.className)?.let { index ->
                    // A Short opened from search or a link can start at a nonzero index.
                    val firstMovement = lastIndex == null && (event.scrollDeltaY !in -1..0 ||
                        (counter != Counter.SHORTS && index > 0))
                    if (index != lastIndex && !alreadyCapped) {
                        val now = SystemClock.elapsedRealtime()
                        if (!onSurface && firstMovement) {
                            val root = rootInActiveWindow
                            if (root?.packageName == current.packageName && ContentSignals.inspect(root, counter).onSurface) {
                                lastTick = now
                                onSurface = true
                            }
                        }
                        if (onSurface) {
                            val visit = pages.observe(null, index, movedWithoutAnchor = firstMovement)
                            observeVideo(current, visit, now)
                        }
                    }
                    lastIndex = index
                }
            }
        }
        if ((counter.isVideo || tracking.likesEnabled || alreadyCapped) && !inspectionPending) {
            inspectionPending = true
            handler.postDelayed(inspectLater, if (alreadyCapped) CAPPED_CHECK_MILLIS else SETTLE_MILLIS)
        }
    }

    private fun subscribeToClicks() {
        val info = serviceInfo ?: return
        val clicked = AccessibilityEvent.TYPE_VIEW_CLICKED
        val enabled = tracking.active && tracking.contentEnabled && tracking.likesEnabled
        val events = if (enabled) info.eventTypes or clicked else info.eventTypes and clicked.inv()
        if (events != info.eventTypes) {
            info.eventTypes = events
            serviceInfo = info
        }
    }

    private fun countLike(app: TrackedApp, event: AccessibilityEvent) {
        if (!tracking.likesEnabled || (app.counter?.isVideo == true && !onSurface)) return
        var source = event.source ?: return
        var depth = 0
        while (!isLikeControl(app, source) && depth++ < 3) {
            source = source.parent ?: return
        }
        if (!isLikeControl(app, source)) return
        val id = ContentSignals.resourceId(source)
        val key: Any = passivePostKey(app, source) ?: source
        if (!reactions.begin(key)) return
        val day = LocalDate.now()
        val reelVisit = if (app == TrackedApp.INSTAGRAM) currentVideoVisit else null
        val beforeIgCount = if (app == TrackedApp.INSTAGRAM) rootInActiveWindow?.let(ContentSignals::instagramLikeCount) else null
        val addedAtClick = LikeActions.isAdded(app, source.actionLabel(), source.actionState(), source.isSelected || source.isChecked)
        handler.postDelayed({
            val currentRoot = rootInActiveWindow
            if (activeApp == app && canTrack(app) && tracking.likesEnabled &&
                currentRoot?.packageName == app.packageName
            ) {
                val active = if (source.refresh() && isLikeControl(app, source)) {
                    LikeActions.isAdded(app, source.actionLabel(), source.actionState(), source.isSelected || source.isChecked)
                } else addedAtClick
                val countedByState = reactions.complete(key, active)
                val countedByIgFallback = if (!countedByState && app == TrackedApp.INSTAGRAM && id == "like_button" && !active && reelVisit != null && currentVideoVisit == reelVisit) {
                    val afterCount = ContentSignals.instagramLikeCount(currentRoot)
                    when {
                        beforeIgCount != null && afterCount != null -> {
                            lastIgLikeCount = reelVisit to afterCount
                            afterCount > beforeIgCount && afterCount - beforeIgCount <= 5
                        }
                        else -> {
                            if (igFallbackLikedReels.add(reelVisit)) {
                                if (igFallbackLikedReels.size > 128) igFallbackLikedReels.remove(igFallbackLikedReels.first())
                                true
                            } else {
                                igFallbackLikedReels.remove(reelVisit)
                                false
                            }
                        }
                    }
                } else false
                if (countedByState || countedByIgFallback) {
                    if (BuildConfig.DEBUG) android.util.Log.d("JomCounters", "reaction app=${app.name} id=$id passive=false")
                    record(app, ContentTotal(likes = 1), day)
                }
            } else reactions.cancel(key)
        }, LIKE_SETTLE_MILLIS)
    }

    private fun isLikeControl(app: TrackedApp, source: AccessibilityNodeInfo): Boolean {
        val actionable = source.isClickable || source.isCheckable ||
            ((app == TrackedApp.X || app == TrackedApp.FACEBOOK) && hasClickableAncestor(source, 3))
        return actionable &&
            LikeActions.isControl(app, ContentSignals.resourceId(source), source.actionLabel(), source.actionState())
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo, maxDepth: Int): Boolean {
        var current = node.parent
        var depth = 0
        while (current != null && depth++ < maxDepth) {
            if (current.isClickable) return true
            current = current.parent
        }
        return false
    }

    private fun AccessibilityNodeInfo.actionLabel(): String =
        contentDescription?.toString()?.takeIf(String::isNotBlank) ?: text?.toString().orEmpty()

    private fun AccessibilityNodeInfo.actionState(): String {
        val state = if (Build.VERSION.SDK_INT >= 30) stateDescription?.toString().orEmpty() else ""
        return state.ifBlank { LikeActions.actionState(actionList.map { it.label?.toString().orEmpty() }) }
    }

    private fun isPassivePostControl(app: TrackedApp, id: String): Boolean =
        (app == TrackedApp.REDDIT && ContentSignals.isRedditPostUnit(id)) ||
            app == TrackedApp.X ||
            app == TrackedApp.FACEBOOK

    private fun passivePostKey(app: TrackedApp, node: AccessibilityNodeInfo): Int? = when {
        app == TrackedApp.REDDIT && ContentSignals.isRedditPostUnit(ContentSignals.resourceId(node)) ->
            ContentSignals.postIdentity(node)
        app == TrackedApp.X -> ContentSignals.xPostIdentity(node)
        app == TrackedApp.FACEBOOK -> ContentSignals.fbPostIdentity(node)
        else -> null
    }

    private fun observeReactions(app: TrackedApp, root: AccessibilityNodeInfo) {
        if (!tracking.likesEnabled) return
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var inspected = 0
        while (queue.isNotEmpty() && inspected++ < 500) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue
            if (isLikeControl(app, node)) {
                val id = ContentSignals.resourceId(node)
                val passivePost = isPassivePostControl(app, id)
                if (passivePost && !node.refresh()) continue
                val key: Any? = if (passivePost) passivePostKey(app, node) else node
                if (key != null) {
                    val active = LikeActions.isAdded(app, node.actionLabel(), node.actionState(), node.isSelected || node.isChecked)
                    if (reactions.observe(key, active, countTransition = passivePost)) {
                        if (BuildConfig.DEBUG) android.util.Log.d("JomCounters", "reaction app=${app.name} id=$id passive=true")
                        record(app, ContentTotal(likes = 1))
                    }
                }
                if (app == TrackedApp.REDDIT && ContentSignals.isRedditPostUnit(id)) continue
            }
            for (index in 0 until node.childCount) {
                if (inspected + queue.size >= 500) break
                node.getChild(index)?.let(queue::addLast)
            }
        }
    }

    private fun observeInstagramLikeCount(root: AccessibilityNodeInfo, visitKey: Int) {
        if (!tracking.likesEnabled) return
        val count = ContentSignals.instagramLikeCount(root) ?: return
        val previous = lastIgLikeCount
        lastIgLikeCount = visitKey to count
        if (previous != null && previous.first == visitKey && count > previous.second && count - previous.second <= 5) {
            if (BuildConfig.DEBUG) android.util.Log.d("JomCounters", "reaction app=INSTAGRAM id=like_count passive=true")
            record(TrackedApp.INSTAGRAM, ContentTotal(likes = 1))
        }
    }

    private fun countFeedScroll(
        app: TrackedApp,
        counter: Counter,
        event: AccessibilityEvent,
        id: String,
        source: AccessibilityNodeInfo?
    ) {
        val sourceKey = source?.let { event.windowId to it.hashCode() }
        val positionDelta = feedPosition.observe(sourceKey, event.scrollY, event.fromIndex)
        val deltaY = if (event.scrollDeltaX == 0 && event.scrollDeltaY == 0) positionDelta?.times(2) ?: return
            else event.scrollDeltaY
        if (!FeedScrolls.isVertical(event.scrollDeltaX, deltaY)) return
        val page = if (counter == Counter.FACEBOOK_FEED) {
            ContentSignals.pageIndex(event, counter, id, source?.className)
        } else null
        if (page != null && page == lastFbPage) return
        if (page == null && sourceKey != null && sourceKey == verifiedFeedSource &&
            feedScrolls.continues(event.eventTime, deltaY)) {
            feedScrolls.observe(event.eventTime, deltaY)
            return
        }
        val root = rootInActiveWindow ?: return
        if (root.packageName != app.packageName) return

        if (page != null) {
            val previous = lastFbPage
            lastFbPage = page
            verifiedFeedSource = null
            val firstMovement = previous == null && (page > 0 || event.scrollDeltaY !in -1..0)
            if (firstMovement || previous != null) record(app, ContentTotal(seen = 1))
            return
        }
        lastFbPage = null
        val onFeed = when (counter) {
            Counter.REDDIT_FEED -> ContentSignals.isRedditFeedScroll(id)
            Counter.FEED -> !ContentSignals.isXSecondaryScreen(id) &&
                (ContentSignals.isXTimeline(id) || ContentSignals.inspect(root, counter).onSurface)
            else -> ContentSignals.inspect(root, counter).onSurface
        }
        if (onFeed) {
            verifiedFeedSource = sourceKey
            if (feedScrolls.observe(event.eventTime, deltaY)) record(app, ContentTotal(seen = 1))
        }
    }

    private fun inspect() {
        val app = activeApp ?: return
        val root = rootInActiveWindow
        if (!canTrack(app) || !getSystemService(PowerManager::class.java).isInteractive) {
            endSurface()
            return
        }
        if (isBlockerShowing && blockerShowingApp == app) return
        if (root?.packageName != app.packageName) {
            pauseSurface(SystemClock.elapsedRealtime())
            if (missingSince == 0L) missingSince = SystemClock.elapsedRealtime()
            if (SystemClock.elapsedRealtime() - missingSince < 1_500L) handler.postDelayed(inspectLater, 300L)
            return
        }
        if (!canCountContent(app)) {
            evaluateCaps(app)
            return
        }
        observeReactions(app, root)
        if (app.counter?.isVideo == false) {
            scheduleReactionPoll()
            evaluateCaps(app)
            return
        }
        if (app.counter?.isVideo != true) return
        val signal = ContentSignals.inspect(root, app.counter)
        val now = SystemClock.elapsedRealtime()
        if (!signal.onSurface) {
            if (BuildConfig.DEBUG) android.util.Log.d("JomCounters", "surface missing app=${app.name}")
            pauseSurface(now)
            if (signal.viewerClosed) {
                // A visible conversation is a positive viewer exit, unlike a missing root
                // or a comments overlay. A Reel opened here starts a fresh viewed session.
                resetVideo()
                return
            }
            if (missingSince == 0L) missingSince = now
            if (now - missingSince < 1_500L) handler.postDelayed(inspectLater, 300L)
            return
        }
        missingSince = 0L
        val resumed = !onSurface
        if (resumed) lastTick = now
        else if (now - lastTick >= CHECKPOINT_MILLIS) flushTime(now)
        onSurface = true
        val preEval = evaluateCaps(app)
        if (preEval.blockAppNow) return
        if (lastIndex == null && signal.videoKey != null) {
            if (pendingKey != signal.videoKey) {
                pendingKey = signal.videoKey
                pendingSince = now
            }
            if (now - pendingSince < 400L) {
                handler.removeCallbacks(inspectLater)
                handler.postDelayed(inspectLater, 400L)
                return
            }
        }
        val key = pages.observe(signal.videoKey, lastIndex,
            allowTitleChange = videoMotionAt > 0L && now - videoMotionAt <= 3_000L)
        if (key != currentVideoVisit) videoMotionAt = 0L
        observeVideo(app, key, now, resumed)
        if (app == TrackedApp.INSTAGRAM) observeInstagramLikeCount(root, key)
        scheduleCheckpoint()
    }

    private fun observeVideo(app: TrackedApp, key: Int, now: Long, resumed: Boolean = false) {
        val changedVisit = currentVideoVisit != key
        currentVideoVisit = key
        val change = video.observe(key, now)
        record(app, ContentTotal(seen = change.seen.toLong(), stayed = change.stayed.toLong()))
        if (changedVisit || resumed) {
            handler.removeCallbacks(checkStay)
            handler.postDelayed(checkStay, VideoCounter.STAY_MILLIS)
        }
    }

    private fun pollPassiveReactions() {
        val app = activeApp ?: return
        if ((app != TrackedApp.REDDIT && app != TrackedApp.X && app != TrackedApp.FACEBOOK) || !canCountContent(app) || !tracking.likesEnabled ||
            !getSystemService(PowerManager::class.java).isInteractive
        ) return
        val root = rootInActiveWindow
        if (root?.packageName == app.packageName) {
            observeReactions(app, root)
        }
        scheduleReactionPoll()
    }

    private fun scheduleReactionPoll() {
        handler.removeCallbacks(reactionPoll)
        val app = activeApp
        if ((app == TrackedApp.REDDIT || app == TrackedApp.X || app == TrackedApp.FACEBOOK) && tracking.likesEnabled) {
            handler.postDelayed(reactionPoll, REACTION_POLL_MILLIS)
        }
    }

    private fun pauseSurface(now: Long) {
        flushTime(now)
        onSurface = false
        lastTick = 0L
        video.pause()
        handler.removeCallbacks(checkStay)
        handler.removeCallbacks(checkpoint)
        handler.removeCallbacks(reactionPoll)
        activeApp?.let(::evaluateCaps)
    }

    private fun isTransientSystemWindow(pkg: String, className: String?): Boolean {
        if (pkg == "android") return true
        if (pkg == "com.android.systemui") {
            return className?.contains("Recents", ignoreCase = true) != true
        }
        return pkg.contains("inputmethod", ignoreCase = true) || pkg.endsWith(".latin")
    }

    private fun isAlreadyCappedForSurface(app: TrackedApp): Boolean {
        val today = LocalDate.now()
        val policy = tracking.capPolicy(app, today)
        val itemLimit = policy.effectiveItemLimit(app) ?: return false
        return currentItemsToday(app, today) >= itemLimit
    }

    private fun canCountContent(app: TrackedApp): Boolean =
        app.counter != null && tracking.active && tracking.contentEnabled && tracking.isSelected(app)

    private fun canTrack(app: TrackedApp): Boolean =
        tracking.active && tracking.isSelected(app) && (canCountContent(app) || tracking.hasAnyCap(app))

    private fun scheduleCheckpoint() {
        handler.removeCallbacks(checkpoint)
        val remaining = CHECKPOINT_MILLIS - (SystemClock.elapsedRealtime() - lastTick)
        handler.postDelayed(checkpoint, remaining.coerceAtLeast(1))
    }

    private fun endSurface() {
        val exitedApp = activeApp
        flushTime(SystemClock.elapsedRealtime())
        resetVideo()
        reactions.clear()
        handler.removeCallbacks(reactionPoll)
        handler.removeCallbacks(timeCapCheck)
        handler.removeCallbacks(watchForeground)
        lastForegroundCheckWallMs = 0L
        rootMissingSince = 0L
        dismissBlocker()
        activeApp = null
        activeUsageApp = null
        feedScrolls.reset()
        feedPosition.reset()
        verifiedFeedSource = null
        if (exitedApp != null) {
            GroupSync.scheduleBackgroundSync(applicationContext)
        }
    }

    private fun onAppEntered(app: TrackedApp) {
        val today = LocalDate.now()
        if (today != capDay) rollCapDay(today)
        if (!itemsSeeded) seedTodayTotals(today)
        activeUsageApp = null
        lastForegroundCheckWallMs = System.currentTimeMillis()
        rootMissingSince = 0L
        loadTodayUsage(app, today)
        evaluateCaps(app)
        if (canCountContent(app) && (app.counter?.isVideo == true || tracking.likesEnabled)) {
            handler.post(inspectLater)
        }
        scheduleForegroundWatch()
    }

    private fun scheduleForegroundWatch() {
        handler.removeCallbacks(watchForeground)
        if (activeApp != null) {
            handler.postDelayed(watchForeground, if (isBlockerShowing) 500L else 1_000L)
        }
    }

    private fun checkForegroundExit() {
        val app = activeApp ?: return
        if (!canTrack(app) || !getSystemService(PowerManager::class.java).isInteractive) {
            endSurface()
            return
        }
        val shadeOpen = isSystemShadeOpen()
        if (::capOverlay.isInitialized && capOverlay.isShowing) {
            capOverlay.setHiddenForShade(shadeOpen)
        }
        val nowWall = System.currentTimeMillis()
        val checkSince = if (lastForegroundCheckWallMs > 0L) lastForegroundCheckWallMs else nowWall
        lastForegroundCheckWallMs = nowWall
        if (AppUsage(this).isAppInForeground(app, checkSince, nowWall, treatPauseAsExit = !shadeOpen) == false) {
            endSurface()
            return
        }
        if (!isBlockerShowing) {
            val rootPkg = rootInActiveWindow?.packageName?.toString()
            if (rootPkg != null && rootPkg != app.packageName && !isTransientSystemWindow(rootPkg, null)) {
                endSurface()
                return
            }
            if (rootPkg == null) {
                val nowElapsed = SystemClock.elapsedRealtime()
                if (rootMissingSince == 0L) rootMissingSince = nowElapsed
                // Unknown controls are not evidence of a new viewing session. Stop
                // timing, but retain the current page until an actual exit is observed.
                if (onSurface) pauseSurface(nowElapsed)
            } else {
                val recovered = rootMissingSince != 0L
                rootMissingSince = 0L
                if (recovered && rootPkg == app.packageName && !inspectionPending) {
                    inspectionPending = true
                    handler.postDelayed(inspectLater, SETTLE_MILLIS)
                }
            }
        }
        scheduleForegroundWatch()
    }

    private fun rollCapDay(today: LocalDate) {
        capDay = today
        seededItems.clear()
        sessionItems.clear()
        itemsSeeded = false
        activeUsageApp = null
    }

    private fun seedTodayTotals(day: LocalDate) {
        val db = StatsDatabase.get(this)
        writer.execute {
            val totals = try {
                db.totals(day, day)
            } catch (failure: android.database.SQLException) {
                android.util.Log.w("ContentTracking", "Could not load daily totals", failure)
                emptyMap()
            }
            handler.post {
                if (day != capDay) return@post
                for (entry in TrackedApp.entries) {
                    seededItems[entry] = totals[entry]?.let { entry.capItemCount(it.content) } ?: 0L
                }
                itemsSeeded = true
                activeApp?.let(::evaluateCaps)
            }
        }
    }

    private fun loadTodayUsage(app: TrackedApp, day: LocalDate) {
        val zone = ZoneId.systemDefault()
        writer.execute {
            val now = System.currentTimeMillis()
            val summarized = try {
                AppUsage(this).summarize(listOf(day), zone, now, tracking)?.get(day)?.get(app)?.milliseconds
            } catch (_: SecurityException) {
                null
            }
            val ms = summarized ?: try {
                StatsDatabase.get(this).totals(day, day)[app]?.usage?.milliseconds ?: 0L
            } catch (_: android.database.SQLException) {
                0L
            }
            val elapsed = SystemClock.elapsedRealtime()
            handler.post {
                if (activeApp == app && day == capDay) {
                    activeUsageApp = app
                    activeUsageBaseMs = ms
                    activeUsageBaseElapsed = elapsed
                    evaluateCaps(app)
                }
            }
        }
    }

    private fun currentItemsToday(app: TrackedApp, day: LocalDate): Long {
        if (day != capDay) rollCapDay(day)
        return (seededItems[app] ?: 0L) + (sessionItems[app] ?: 0L)
    }

    private fun currentUsageToday(app: TrackedApp): Long {
        if (activeUsageApp != app) return 0L
        return activeUsageBaseMs + (SystemClock.elapsedRealtime() - activeUsageBaseElapsed).coerceAtLeast(0L)
    }

    private fun evaluateCaps(app: TrackedApp): CapEvaluation {
        val today = LocalDate.now()
        if (today != capDay) {
            rollCapDay(today)
            seedTodayTotals(today)
        }
        val policy = tracking.capPolicy(app, today)
        if (!policy.hasAnyLimit) {
            if (blockerShowingApp == app) dismissBlocker()
            handler.removeCallbacks(timeCapCheck)
            return CapEvaluation()
        }
        val usedItems = currentItemsToday(app, today)
        val usedMillis = currentUsageToday(app)
        val evaluation = AppCaps.evaluate(app, policy, usedItems, usedMillis, onSurface)
        CapNotifier.notifyIfNeeded(this, tracking, app, evaluation, today)

        if (evaluation.blockAppNow && SystemClock.elapsedRealtime() >= suppressOverlayUntil) {
            val surfaceOnly = app.hasSurfaceOnlyOption() &&
                policy.scope == CapBlockScope.SURFACE_ONLY &&
                evaluation.triggeredKind == CapKind.ITEMS
            val spec = CapPromptSpec(
                app = app,
                evaluation = evaluation,
                surfaceOnly = surfaceOnly,
                onExitSurface = {
                    dismissBlocker()
                    suppressOverlayUntil = SystemClock.elapsedRealtime() + 550L
                    pauseSurface(SystemClock.elapsedRealtime())
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.removeCallbacks(inspectLater)
                    handler.postDelayed(inspectLater, 600L)
                },
                onExitApp = {
                    dismissBlocker()
                    suppressOverlayUntil = SystemClock.elapsedRealtime() + 1_200L
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    endSurface()
                },
                onExtend = { kind ->
                    when (kind) {
                        CapKind.ITEMS -> tracking.addItemBonus(app, AppCaps.ITEM_EXTENSION_STEP, today)
                        CapKind.TIME -> tracking.addTimeBonusMinutes(app, AppCaps.TIME_EXTENSION_MINUTES, today)
                    }
                    CapNotifier.cancel(this, app, kind)
                    dismissBlocker()
                    evaluateCaps(app)
                    if (canCountContent(app)) handler.post(inspectLater)
                },
                onUnlockToday = {
                    tracking.setUnlockedToday(app, true, today)
                    CapNotifier.cancel(this, app)
                    dismissBlocker()
                    evaluateCaps(app)
                    if (canCountContent(app)) handler.post(inspectLater)
                }
            )
            showBlocker(spec)
        } else if (blockerShowingApp == app) {
            dismissBlocker()
        }
        scheduleTimeCapCheck(app, evaluation.timeProgress, usedMillis)
        return evaluation
    }

    private fun showBlocker(spec: CapPromptSpec) {
        if (::capOverlay.isInitialized) {
            capOverlay.show(spec, hiddenForShade = isSystemShadeOpen())
        }
    }

    private fun dismissBlocker() {
        if (::capOverlay.isInitialized) capOverlay.dismiss()
    }

    private fun syncOverlayShadeVisibility() {
        if (::capOverlay.isInitialized && capOverlay.isShowing) {
            capOverlay.setHiddenForShade(isSystemShadeOpen())
        }
    }

    private fun isSystemShadeOpen(): Boolean {
        val activeWindows = try {
            windows
        } catch (_: SecurityException) {
            return false
        } ?: return false
        val metrics = resources.displayMetrics
        val minWidth = (metrics.widthPixels * 0.75f).toInt()
        val minHeight = (metrics.heightPixels * 0.25f).toInt()
        val bounds = Rect()
        return activeWindows.any { window ->
            if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
            window.getBoundsInScreen(bounds)
            bounds.width() >= minWidth && bounds.height() >= minHeight
        }
    }

    private fun scheduleTimeCapCheck(app: TrackedApp, timeProgress: CapProgress?, usedMillis: Long) {
        handler.removeCallbacks(timeCapCheck)
        if (activeApp != app || activeUsageApp != app || timeProgress == null || timeProgress.reached) return
        val limit = timeProgress.limit
        val warnAt = (limit * 4L) / 5L
        val nextTarget = if (usedMillis < warnAt) warnAt else limit
        val delay = (nextTarget - usedMillis).coerceAtLeast(1_000L)
        handler.postDelayed(timeCapCheck, delay)
    }

    private fun resetVideo() {
        onSurface = false
        missingSince = 0L
        pendingKey = null
        videoMotionAt = 0L
        lastTick = 0L
        lastIndex = null
        lastFbPage = null
        currentVideoVisit = null
        lastIgLikeCount = null
        igFallbackLikedReels.clear()
        pages.reset()
        video.reset()
        inspectionPending = false
        handler.removeCallbacks(inspectLater)
        handler.removeCallbacks(checkStay)
        handler.removeCallbacks(checkpoint)
    }

    private fun flushTime(now: Long) {
        val app = activeApp ?: return
        if (!onSurface || now <= lastTick) return
        val end = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var start = end - (now - lastTick)
        lastTick = now
        while (start < end) {
            val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
            val boundary = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val sliceEnd = minOf(boundary, end)
            record(app, ContentTotal(milliseconds = sliceEnd - start), day)
            start = sliceEnd
        }
    }

    private fun record(app: TrackedApp, count: ContentTotal, day: LocalDate = LocalDate.now()) {
        if (count == ContentTotal()) return
        val itemDelta = app.capItemCount(count)
        if (itemDelta > 0L) {
            if (day != capDay) rollCapDay(day)
            sessionItems[app] = (sessionItems[app] ?: 0L) + itemDelta
            if (app == activeApp) evaluateCaps(app)
        }
        val db = StatsDatabase.get(this)
        writer.execute {
            try {
                db.addContent(day, app, count)
            } catch (failure: android.database.SQLException) {
                android.util.Log.w("ContentTracking", "Could not save activity totals", failure)
            }
        }
    }

    override fun onInterrupt() = endSurface()

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        endSurface()
        if (registered) {
            tracking.unlisten(settingsChanges)
            unregisterReceiver(screenOff)
        }
        PaymentPauseTileService.requestRefresh(this)
        super.onDestroy()
    }

    companion object {
        private const val SETTLE_MILLIS = 400L
        private const val CAPPED_CHECK_MILLIS = 50L
        private const val LIKE_SETTLE_MILLIS = 250L
        private const val CHECKPOINT_MILLIS = 30_000L
        private const val REACTION_POLL_MILLIS = 1_000L
        private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
        @Volatile
        private var activeInstance: ContentTrackingService? = null

        fun isServiceEnabled(context: Context): Boolean {
            val service = ComponentName(context, ContentTrackingService::class.java)
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val info = it.resolveInfo.serviceInfo
                ComponentName(info.packageName, info.name) == service
            }
        }

        fun pauseForPayment(context: Context): Boolean {
            val service = activeInstance ?: return false
            val appContext = context.applicationContext
            TrackingSettings(appContext).setPausedForPayment(true)
            CapNotifier.notifyPausedForPayment(appContext)
            if (Looper.myLooper() == Looper.getMainLooper()) {
                service.endSurface()
                service.disableSelf()
                PaymentPauseTileService.requestRefresh(appContext)
            } else {
                service.handler.post {
                    service.endSurface()
                    service.disableSelf()
                    PaymentPauseTileService.requestRefresh(appContext)
                }
            }
            return true
        }
    }
}
