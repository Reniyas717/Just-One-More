package com.reniyas.justonemore

import kotlin.math.abs

/** Android reports scroll updates, including fling frames, rather than one event per gesture. */
internal class FeedScrolls(private val idleMillis: Long = 240L) {
    private var lastEvent: Long? = null
    private var direction = 0

    fun continues(time: Long, deltaY: Int): Boolean {
        val previous = lastEvent ?: return false
        val nextDirection = directionOf(deltaY)
        return time >= previous && time - previous < idleMillis &&
            (nextDirection == 0 || direction == 0 || nextDirection == direction)
    }

    private fun directionOf(deltaY: Int) = if (deltaY == -1) 0 else deltaY.compareTo(0)

    fun observe(time: Long, deltaY: Int): Boolean {
        val previous = lastEvent
        if (previous != null && time <= previous) return false
        val nextDirection = directionOf(deltaY)
        val newBurst = !continues(time, deltaY)
        lastEvent = time
        if (newBurst || nextDirection != 0) direction = nextDirection
        return newBurst
    }

    fun reset() {
        lastEvent = null
        direction = 0
    }

    companion object {
        fun isVertical(deltaX: Int, deltaY: Int): Boolean {
            // AccessibilityRecord uses -1 for an unspecified delta. Pagers may publish only indices.
            val horizontal = if (deltaX == -1) 0L else abs(deltaX.toLong())
            val vertical = if (deltaY == -1) 0L else abs(deltaY.toLong())
            return vertical > horizontal || (horizontal == 0L && deltaY == -1)
        }
    }
}

/** Fallback for feeds that publish list positions but omit per-frame pixel deltas. */
internal class FeedPosition {
    private var source: Pair<Int, Int>? = null
    private var offset: Int? = null
    private var item: Int? = null

    fun observe(key: Pair<Int, Int>?, scrollY: Int, fromIndex: Int): Int? {
        val nextOffset = scrollY.takeIf { it >= 0 }
        val nextItem = fromIndex.takeIf { it >= 0 }
        val movement = if (key != null && key == source) {
            val pixels = if (nextOffset != null && offset != null) nextOffset.toLong() - offset!! else 0L
            val rows = if (nextItem != null && item != null) nextItem.toLong() - item!! else 0L
            when {
                pixels != 0L -> pixels.compareTo(0L)
                rows != 0L -> rows.compareTo(0L)
                else -> null
            }
        } else null
        source = key
        offset = nextOffset
        item = nextItem
        return movement
    }

    fun reset() { source = null; offset = null; item = null }
}
