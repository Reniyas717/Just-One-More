package com.reniyas.justonemore

internal data class VideoChange(val seen: Int = 0, val stayed: Int = 0)

internal class VideoCounter {
    private var current: Int? = null
    private var since = 0L
    private var countedStay = false

    fun observe(key: Int, now: Long): VideoChange {
        if (key == current) return tick(now)
        val previous = tick(now)
        current = key
        since = now
        countedStay = false
        return previous.copy(seen = 1)
    }

    fun tick(now: Long): VideoChange {
        if (current == null || countedStay || now - since < STAY_MILLIS) return VideoChange()
        countedStay = true
        return VideoChange(stayed = 1)
    }

    fun reset() {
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

    fun observe(newTitle: Int?, newIndex: Int?): Int {
        val indexChanged = visit > 0 && newIndex != null && index != newIndex &&
            (index != null || title == null)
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
