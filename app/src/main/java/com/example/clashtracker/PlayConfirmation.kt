package com.example.clashtracker

/** Suppresses repeat deductions for a single deployment that spans several frames. */
internal class PlayConfirmation {
    private var previous: String? = null
    private var consecutiveFrames = 0
    private val active = mutableMapOf<String, Long>()

    fun observe(detection: Pair<String, Double>?, nowMs: Long): Pair<String, Double>? {
        active.entries.removeAll { nowMs - it.value >= 1_500L }
        val name = detection?.first
        if (name != previous) consecutiveFrames = 0
        previous = name
        if (detection == null || name == null) return null

        consecutiveFrames = (consecutiveFrames + 1).coerceAtMost(2)
        val wasVisible = active.containsKey(name)
        if (wasVisible || consecutiveFrames == 2) active[name] = nowMs
        return if (!wasVisible && consecutiveFrames == 2) detection else null
    }

    fun reset() {
        previous = null
        consecutiveFrames = 0
        active.clear()
    }
}
