package com.reniyas.justonemore

import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs

internal data class ContentSignal(val onSurface: Boolean, val videoKey: Int? = null)

internal object ContentSignals {
    private val reelsContainers = listOf(
        "clips_viewer", "clips_video_container", "reels_viewer", "clips_playback"
    )
    private val reelsIdentity = listOf(
        "clips_caption", "clips_author", "clips_viewer_username", "clips_video_description",
        "clips_viewer_video", "clips_item"
    )
    private val shortsContainers = listOf("reel_watch", "shorts_player", "reel_player")
    private val shortsIdentity = listOf("reel_title", "reel_channel_bar", "reel_video", "shorts_title")

    fun inspect(root: AccessibilityNodeInfo, counter: Counter, scrollIndex: Int?): ContentSignal {
        val rootBounds = Rect().also(root::getBoundsInScreen)
        val center = rootBounds.centerY()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val identity = mutableMapOf<String, Pair<Int, Int>>()
        var onSurface = false
        var forYou = false
        var following = false
        val containers = if (counter == Counter.REELS) reelsContainers else shortsContainers
        val identityIds = if (counter == Counter.REELS) reelsIdentity else shortsIdentity
        var inspected = 0

        while (queue.isNotEmpty() && inspected++ < 280) {
            val node = queue.removeFirst()
            val id = node.viewIdResourceName?.substringAfterLast('/')?.lowercase(Locale.ROOT).orEmpty()
            if (node.isVisibleToUser) {
                if (counter == Counter.FEED) {
                    val label = (node.text ?: node.contentDescription)?.toString()?.trim()
                    forYou = forYou || label.equals("For you", ignoreCase = true)
                    following = following || label.equals("Following", ignoreCase = true)
                } else {
                    onSurface = onSurface || containers.any(id::contains)
                    if (identityIds.any(id::contains)) {
                        val label = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
                        if (label.isNotEmpty()) {
                            val bounds = Rect().also(node::getBoundsInScreen)
                            val distance = abs(bounds.centerY() - center)
                            if (distance < (identity[id]?.first ?: Int.MAX_VALUE)) {
                                identity[id] = distance to label.hashCode()
                            }
                        }
                    }
                }
            }
            for (child in 0 until node.childCount) {
                if (inspected + queue.size >= 280) break
                node.getChild(child)?.let(queue::addLast)
            }
        }
        if (counter == Counter.FEED) return ContentSignal(forYou && following)
        if (!onSurface) return ContentSignal(false)
        val labelHash = identity.toSortedMap().values.map { it.second }.takeIf { it.isNotEmpty() }?.hashCode()
        return ContentSignal(true, labelHash ?: scrollIndex)
    }

    fun pageIndex(event: AccessibilityEvent): Int? =
        event.fromIndex.takeIf { it >= 0 && it == event.toIndex }
}
