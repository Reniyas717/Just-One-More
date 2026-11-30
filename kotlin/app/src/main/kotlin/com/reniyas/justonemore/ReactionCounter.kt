package com.reniyas.justonemore

/** Counts a confirmed off-to-on change following a click or state change, with a baseline for each visible control. */
internal class ReactionCounter<K> {
    private val states = linkedMapOf<K, Boolean>()
    private val pending = mutableMapOf<K, Boolean?>()

    fun observe(key: K, active: Boolean, countTransition: Boolean = false): Boolean {
        if (key in pending) return false
        val previous = states.put(key, active)
        if (states.size > 256) states.remove(states.keys.first())
        return countTransition && previous == false && active
    }

    fun begin(key: K): Boolean {
        if (key in pending) return false
        pending[key] = states[key]
        return true
    }

    fun complete(key: K, active: Boolean): Boolean {
        if (key !in pending) return false
        val before = pending.remove(key)
        states[key] = active
        return before == false && active
    }

    fun cancel(key: K) { pending.remove(key) }

    fun clear() {
        states.clear()
        pending.clear()
    }
}
