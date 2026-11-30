package com.reniyas.justonemore

/** Counts a confirmed off-to-on change following a click, with a baseline for each visible control. */
internal class ReactionCounter<K> {
    private val states = linkedMapOf<K, Boolean>()
    private val pending = mutableMapOf<K, Boolean?>()

    fun observe(key: K, active: Boolean) {
        if (key !in pending) states[key] = active
        if (states.size > 256) states.remove(states.keys.first())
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
