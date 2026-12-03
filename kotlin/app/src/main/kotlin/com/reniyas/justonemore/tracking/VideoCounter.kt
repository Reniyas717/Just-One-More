package com.reniyas.justonemore

internal data class VideoChange(val seen: Int = 0, val stayed: Int = 0)

internal class VideoCounter {
    private var current: Int? = null
    private var since = 0L
    private var countedStay = false
    private var paused = false

    fun observe(key: Int, now: Long, firstScroll: Boolean = false): VideoChange {
        if (key == current) {
            if (paused) since = now
            paused = false
            return tick(now)
        }
        val scrolled = firstScroll || (current != null && !paused)
        val previous = tick(now)
        paused = false
        current = key
        since = now
        countedStay = false
        return previous.copy(seen = if (scrolled) 1 else 0)
    }

    fun tick(now: Long): VideoChange {
        if (paused || current == null || countedStay || now - since < STAY_MILLIS) return VideoChange()
        countedStay = true
        return VideoChange(stayed = 1)
    }

    fun pause() { paused = true }

    fun reset() {
        paused = false
        current = null
        countedStay = false
    }

    companion object {
        const val STAY_MILLIS = 3_000L
    }
}
/** Joins title and pager hints for one viewer session. Only the visit number reaches VideoCounter. */
internal class VideoPages {
    private var title: Int? = null
    private var index: Int? = null
    private var visit = 0

    fun observe(newTitle: Int?, newIndex: Int?, movedWithoutAnchor: Boolean = false): Int {
        val indexChanged = newIndex != null && if (index == null) movedWithoutAnchor else index != newIndex
        val titleChanged = index == null && newIndex == null && title != null &&
            newTitle != null && title != newTitle
        if (visit == 0 || indexChanged || titleChanged) visit++
        if (indexChanged && newTitle == title) {
            // The pager can settle before its title updates.
            title = null
        } else if (newTitle != null) {
            title = newTitle
        }
        if (newIndex != null) index = newIndex
        return visit
    }

    fun reset() {
        title = null
        index = null
        visit = 0
    }
}
