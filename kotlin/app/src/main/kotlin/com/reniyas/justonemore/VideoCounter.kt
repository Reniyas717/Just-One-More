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
