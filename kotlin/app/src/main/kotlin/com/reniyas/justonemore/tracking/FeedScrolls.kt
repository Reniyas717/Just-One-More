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
