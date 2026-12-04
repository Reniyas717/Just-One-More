package com.reniyas.justonemore

import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs

internal data class ContentSignal(val onSurface: Boolean, val videoKey: Int? = null, val viewerClosed: Boolean = false)

internal object ContentSignals {
    private val redditFeeds = setOf("feed_lazy_column", "feed_recycler_view")
    private val tweets = setOf("tweet", "tweet_row", "tweet_text", "row_tweet", "timeline_post")
    private val redditSkipIds = setOf("post_footer", "post_header", "post_join_button", "post_overflow")
    private val redditNoise = Regex("(?i)\\b[0-9.,km]+\\s+(upvotes?|comments?|shares?)\\b")
    private val xNoise = Regex("(?i)^(?:like|unlike|undo like|reply|repost|retweet|bookmark|share|views?|[0-9.,km]+)$|\\b[0-9.,km]+\\s+(?:likes?|reposts?|retweets?|replies|views?|bookmarks?)\\b")
    private val fbNoise = Regex("(?i)^(?:like|unlike|remove .* reaction|comment|share|send|follow|join|reels?|video|[0-9.,km]+)$|\\b[0-9.,km]+\\s+(?:likes?|reactions?|comments?|shares?|views?|plays?)\\b")
    private val fbSkipIds = setOf("ufi_like", "ufi_reaction", "feedback_like", "like_button")
    private val nonHomeX = setOf("tweet_detail", "conversation_timeline", "conversation_list", "search_timeline", "message_list")
    private val reelsContainers = listOf(
        "clips_viewer", "clips_video_container", "reels_viewer", "clips_playback",
        "direct_reel_viewer", "reel_viewer", "clips_player"
    )
    private val fbReelsContainers = listOf(
        "reels", "fb_shorts", "clips", "video_player", "watch_player"
    )
    private val reelsIdentity = listOf(
        "clips_video_description"
    )
    private val shortsContainers = listOf(
        "reel_watch", "shorts_player", "reel_player", "reel_recycler", "shorts_recycler"
    )
    private val shortsPlayerIds = VideoPageIndex.shortsPagers +
        setOf("reel_player_page_container", "reel_watch_player", "shorts_player")
    private val shortsIdentity = listOf(
        "shorts_video_title", "reel_video_title", "shorts_title", "reel_title", "shorts_video_description"
    )

    fun inspect(root: AccessibilityNodeInfo, counter: Counter): ContentSignal {
        val center = Rect().also(root::getBoundsInScreen).centerY()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var onSurface = false
        var identity: Int? = null
        var identityDistance = Int.MAX_VALUE
        var forYou = false
        var following = false
        var home = false
        var likeButton = false
        var fbAction = false
        var fbScrollable = false
        var timeline = false
        var tweet = false
        var otherXScreen = false
        var reelActions = false
        var messageList = false
        val containers = if (counter == Counter.REELS) reelsContainers else shortsContainers
        val identityIds = if (counter == Counter.REELS) reelsIdentity else shortsIdentity
        var inspected = 0

        while (queue.isNotEmpty() && inspected++ < 350) {
            val node = queue.removeFirst()
            val id = resourceId(node)
            if (node.isVisibleToUser) {
                val label = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
                if (counter == Counter.FEED) {
                    val description = node.contentDescription?.toString()?.trim().orEmpty()
                    forYou = forYou || label.equals("For you", true) || description.equals("For you", true)
                    following = following || label.equals("Following", true) || description.equals("Following", true)
                    home = home || label.equals("Home", true) || description.equals("Home", true)
                    likeButton = likeButton || label.equals("Like", true) || description.equals("Like", true)
                    timeline = timeline || isXTimeline(id)
                    tweet = tweet || id in tweets
                    otherXScreen = otherXScreen || isXSecondaryScreen(id)
                } else if (counter == Counter.FACEBOOK_FEED) {
                    val lower = label.lowercase(Locale.ROOT)
                    if (node.isScrollable) fbScrollable = true
                    if (fbReelsContainers.any(id::contains)) onSurface = true
                    if (LikeActions.isControl(TrackedApp.FACEBOOK, id, label, "")) likeButton = true
                    if (lower == "comment" || lower.startsWith("comment,") || lower == "share" || lower.startsWith("share,") ||
                        lower == "reels" || lower.contains("what's on your mind")
                    ) {
                        fbAction = true
                    }
                } else {
                    if (counter == Counter.REELS && id in setOf(
                            "direct_thread_recycler_view", "direct_message_list", "direct_thread_message_list")) {
                        messageList = true
                    }
                    val hasIdentity = identityIds.any(id::contains)
                    if (counter == Counter.REELS && id == "like_button") reelActions = true
                    onSurface = onSurface || containers.any(id::contains) || (counter == Counter.SHORTS && hasIdentity)
                    if (hasIdentity && label.isNotEmpty()) {
                        val bounds = Rect().also(node::getBoundsInScreen)
                        val distance = abs(bounds.centerY() - center)
                        if (distance < identityDistance) {
                            identityDistance = distance
                            identity = label.hashCode()
                        }
                    }
                }
            }
            for (child in 0 until node.childCount) {
                if (inspected + queue.size >= 350) break
                node.getChild(child)?.let(queue::addLast)
            }
        }
        if (counter == Counter.FEED) return ContentSignal(!otherXScreen && (timeline || (home && (forYou || following) && (tweet || likeButton)) || (forYou && following)))
        if (counter == Counter.FACEBOOK_FEED) return ContentSignal(onSurface || (fbScrollable && (likeButton || fbAction)))
        // DM-launched playback can expose the Reel description and actions without
        // the tab viewer's container. Shared-message thumbnails alone do not qualify.
        if (counter == Counter.REELS && identity != null && reelActions) onSurface = true
        if (counter == Counter.SHORTS && !onSurface) {
            // A large YouTube view tree may exhaust the scan before reaching the player.
            onSurface = shortsPlayerIds.any { id ->
                root.findAccessibilityNodeInfosByViewId("com.google.android.youtube:id/$id")
                    .any { it.isVisibleToUser }
            }
        }
        return ContentSignal(onSurface, identity.takeIf { onSurface }, viewerClosed = !onSurface && messageList)
    }

    fun postIdentity(post: AccessibilityNodeInfo): Int? =
        hashTextTree(post, redditSkipIds, redditNoise, 120)

    fun xPostIdentity(likeNode: AccessibilityNodeInfo): Int? {
        var current: AccessibilityNodeInfo? = likeNode
        var fallback: AccessibilityNodeInfo? = null
        var depth = 0
        while (current != null && depth < 6) {
            val parent = current.parent ?: break
            if (parent.isScrollable) return hashTextTree(current, emptySet(), xNoise, 120)
            if (depth == 3) fallback = current
            current = parent
            depth++
        }
        return fallback?.let { hashTextTree(it, emptySet(), xNoise, 120) }
    }

    fun fbPostIdentity(likeNode: AccessibilityNodeInfo): Int? {
        var current: AccessibilityNodeInfo? = likeNode
        var fallback: AccessibilityNodeInfo? = null
        var depth = 0
        while (current != null && depth < 6) {
            val parent = current.parent ?: break
            if (parent.isScrollable) return hashTextTree(current, fbSkipIds, fbNoise, 120)
            if (depth == 3) fallback = current
            current = parent
            depth++
        }
        return fallback?.let { hashTextTree(it, fbSkipIds, fbNoise, 120) }
    }

    fun instagramLikeCount(root: AccessibilityNodeInfo): Long? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var inspected = 0
        while (queue.isNotEmpty() && inspected++ < 400) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue
            if (resourceId(node) == "like_count") {
                val label = (node.contentDescription ?: node.text)?.toString().orEmpty()
                LikeActions.parseInstagramLikeCount(label)?.let { return it }
            }
            for (index in 0 until node.childCount) {
                if (inspected + queue.size >= 400) break
                node.getChild(index)?.let(queue::addLast)
            }
        }
        return null
    }

    private fun hashTextTree(
        root: AccessibilityNodeInfo,
        skipIds: Set<String>,
        noise: Regex,
        maxNodes: Int
    ): Int? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var key = 1
        var found = false
        var inspected = 0
        while (queue.isNotEmpty() && inspected++ < maxNodes) {
            val node = queue.removeFirst()
            if (skipIds.isNotEmpty() && resourceId(node) in skipIds) continue
            val text = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
                .replace(noise, "")
                .trim()
            if (text.isNotEmpty()) {
                key = 31 * key + text.hashCode()
                found = true
            }
            for (index in 0 until node.childCount) {
                if (queue.size + inspected >= maxNodes) break
                node.getChild(index)?.let(queue::addLast)
            }
        }
        return key.takeIf { found }
    }

    fun isRedditPostUnit(id: String): Boolean =
        id == "post_unit" || id == "promoted_post_unit"

    fun isRedditFeedScroll(id: String): Boolean = id in redditFeeds

    fun pageIndex(
        event: AccessibilityEvent,
        counter: Counter,
        id: String,
        sourceClass: CharSequence?
    ): Int? {
        if (counter.isVideo) {
            val selectedItem = if (event.eventType == AccessibilityEvent.TYPE_VIEW_SELECTED) {
                event.currentItemIndex
            } else -1
            return VideoPageIndex.selected(counter, id, event.fromIndex, event.toIndex, selectedItem)
        }
        val from = event.fromIndex
        if (from < 0 || (event.toIndex >= 0 && from != event.toIndex)) return null

        val type = (sourceClass ?: event.className).toString()
        val pager = type.endsWith("ViewPager") || type.endsWith("ViewPager2")
        if (counter == Counter.FACEBOOK_FEED) {
            return from.takeIf { pager || fbReelsContainers.any(id::contains) }
        }
        return null
    }

    fun resourceId(node: AccessibilityNodeInfo?): String =
        node?.viewIdResourceName?.substringAfterLast('/')?.lowercase(Locale.ROOT).orEmpty()

    fun isXTimeline(id: String): Boolean =
        id == "timeline" || id.startsWith("timeline_recycler") || id.startsWith("home_timeline")

    fun isXSecondaryScreen(id: String): Boolean =
        id in nonHomeX
}
