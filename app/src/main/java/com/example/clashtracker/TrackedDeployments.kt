package com.example.clashtracker

import kotlin.math.abs

/** Keeps the watch area for a deployment after its clock fades. */
internal class TrackedDeployments {
    internal class Event(var point: DeploymentMarker, var lastSeen: Long) {
        var candidate: String? = null
        var frames = 0
        var recorded = false

        fun confirm(reading: Pair<String, Double>?): Pair<String, Double>? {
            if (recorded) return null
            if (reading?.first != candidate) {
                candidate = reading?.first
                frames = 0
            }
            if (reading == null || ++frames < 2) return null
            recorded = true
            return reading
        }
    }

    private val events = mutableListOf<Event>()

    fun observe(markers: List<DeploymentMarker>, now: Long): List<Event> {
        events.removeAll { now - it.lastSeen > 1_050 }
        for (point in markers) {
            val previous = events.firstOrNull {
                abs(it.point.x - point.x) <= 9 && abs(it.point.y - point.y) <= 9
            }
            if (previous == null) {
                events.add(Event(point, now))
            } else {
                previous.point = point
                previous.lastSeen = now
            }
        }
        return events.filter { !it.recorded }
    }

    fun reset() = events.clear()
}
