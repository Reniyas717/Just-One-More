package com.reniyas.justonemore

internal data class VideoChange(val seen: Int = 0, val stayed: Int = 0)

internal object VideoPageIndex {
    val shortsPagers = setOf("reel_recycler", "shorts_recycler")

    fun selected(counter: Counter, id: String, from: Int, to: Int, selectedItem: Int = -1): Int? {
        val supported = when (counter) {
            Counter.REELS -> id in setOf("clips_viewer_view_pager", "reels_viewer_view_pager", "direct_reel_viewer_view_pager")
            Counter.SHORTS -> id in shortsPagers
            else -> false
        }
        if (!supported) return null
        if (counter == Counter.SHORTS && selectedItem >= 0) return selectedItem
        return from.takeIf { it >= 0 && (to < 0 || it == to) }
    }
}

internal class VideoCounter {
    private var current: Int? = null
    private var since = 0L
    private var countedStay = false
    private var paused = false

    fun observe(key: Int, now: Long): VideoChange {
        if (key == current) {
            if (paused) since = now
            paused = false
            return tick(now)
        }
        val previous = tick(now)
        paused = false
        current = key
        since = now
        countedStay = false
        return previous.copy(seen = 1)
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

    fun observe(newTitle: Int?, newIndex: Int?, movedWithoutAnchor: Boolean = false, allowTitleChange: Boolean = true): Int {
        val indexChanged = newIndex != null && if (index == null) movedWithoutAnchor else index != newIndex
        val titleChanged = allowTitleChange && index == null && newIndex == null && title != null &&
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
