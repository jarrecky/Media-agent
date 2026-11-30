package com.jarrecky.mediaagent.domain

import kotlin.math.abs

/** The minimal view of a photo/video that event detection needs. */
data class MediaPoint(
    val id: Long,
    val takenAt: Long, // epoch ms
    val location: LatLon?,
)

data class DetectedEvent(
    val mediaIds: List<Long>,
    val start: Long,
    val end: Long,
    val center: LatLon,
)

data class EventDetectionConfig(
    /** Media taken further than this from home counts as "away". */
    val minDistanceFromHomeKm: Double = 1.5,
    /** An event needs at least this many photos + videos. */
    val minItems: Int = 3,
    /** A gap without any media longer than this splits two events. */
    val maxGapMs: Long = 36 * HOUR,
    /** Moving further than this from the event's centre starts a new event (e.g. next city on a road trip). */
    val maxSpreadKm: Double = 150.0,
    /** Media without GPS inherits the location state of a geotagged neighbour this close in time. */
    val untaggedInheritWindowMs: Long = 3 * HOUR,
    /** Places the user asked never to suggest (centre, radius km); treated like home. */
    val ignoredPlaces: List<Pair<LatLon, Double>> = emptyList(),
    /** An event is only reported once nothing new was added to it for this long... */
    val settleMs: Long = 12 * HOUR,
    /** ...and either the user is back home, or this much time passed since the last item. */
    val closeWithoutHomeMs: Long = 24 * HOUR,
) {
    companion object {
        const val HOUR = 60 * 60 * 1000L
    }
}

/**
 * Groups media into "events": runs of media taken away from home, close together in time
 * and in place. A festival weekend in another city, or an evening at a friend's place
 * across town, both become one event each.
 *
 * Pure function, so it can be re-run every time new media is scanned.
 */
class EventDetector(private val config: EventDetectionConfig = EventDetectionConfig()) {

    private enum class Where { HOME, AWAY, UNKNOWN }

    /**
     * @param media media not yet assigned to any event, in any order.
     * @param home the user's home location.
     * @param now current time, used to decide whether an event has finished.
     * @param unscannedBefore media older than this has not been scanned yet (backlog), so
     *   events that start close to it might be missing their beginning and are held back.
     */
    fun detect(
        media: List<MediaPoint>,
        home: LatLon,
        now: Long,
        unscannedBefore: Long? = null,
    ): List<DetectedEvent> {
        val sorted = media.sortedBy { it.takenAt }
        if (sorted.isEmpty()) return emptyList()

        val where = classify(sorted, home)
        val events = mutableListOf<DetectedEvent>()
        val run = mutableListOf<Int>() // indexes into sorted
        val runTagged = mutableListOf<LatLon>()

        fun flush(closedByHome: Boolean) {
            if (run.isNotEmpty()) {
                buildEvent(sorted, run, runTagged, closedByHome, now, unscannedBefore)?.let(events::add)
            }
            run.clear()
            runTagged.clear()
        }

        for (i in sorted.indices) {
            val item = sorted[i]
            when (where[i]) {
                Where.HOME -> flush(closedByHome = true)
                Where.UNKNOWN -> {
                    // Untagged media far from any tagged neighbour: keep it only if it falls
                    // inside an ongoing run (e.g. screenshots in the middle of a trip).
                    if (run.isNotEmpty() && item.takenAt - sorted[run.last()].takenAt <= config.maxGapMs) {
                        run += i
                    }
                }
                Where.AWAY -> {
                    if (run.isNotEmpty()) {
                        val gap = item.takenAt - sorted[run.last()].takenAt
                        val loc = item.location
                        val tooFar = loc != null && runTagged.isNotEmpty() &&
                            Geo.distanceKm(Geo.centroid(runTagged), loc) > config.maxSpreadKm
                        if (gap > config.maxGapMs || tooFar) flush(closedByHome = false)
                    }
                    run += i
                    item.location?.let(runTagged::add)
                }
            }
        }
        flush(closedByHome = false)
        return events
    }

    private fun buildEvent(
        sorted: List<MediaPoint>,
        run: List<Int>,
        tagged: List<LatLon>,
        closedByHome: Boolean,
        now: Long,
        unscannedBefore: Long?,
    ): DetectedEvent? {
        // Trailing untagged items were only tentatively added; drop them.
        val trimmed = run.dropLastWhile { sorted[it].location == null && !hasTaggedNeighbour(sorted, it) }
        if (trimmed.size < config.minItems || tagged.isEmpty()) return null
        val start = sorted[trimmed.first()].takenAt
        val end = sorted[trimmed.last()].takenAt

        val settled = now - end >= config.settleMs
        val finished = closedByHome || now - end >= config.closeWithoutHomeMs
        if (!settled || !finished) return null
        if (unscannedBefore != null && start - unscannedBefore < 3 * 24 * EventDetectionConfig.HOUR) return null

        return DetectedEvent(trimmed.map { sorted[it].id }, start, end, Geo.centroid(tagged))
    }

    private fun hasTaggedNeighbour(sorted: List<MediaPoint>, index: Int): Boolean =
        nearestTagged(sorted, index)?.let { abs(sorted[it].takenAt - sorted[index].takenAt) <= config.untaggedInheritWindowMs } ?: false

    private fun classify(sorted: List<MediaPoint>, home: LatLon): List<Where> {
        val direct = sorted.map { p ->
            p.location?.let { loc ->
                val nearHome = Geo.distanceKm(home, loc) <= config.minDistanceFromHomeKm
                val ignored = config.ignoredPlaces.any { (center, radius) -> Geo.distanceKm(center, loc) <= radius }
                if (nearHome || ignored) Where.HOME else Where.AWAY
            }
        }
        return sorted.indices.map { i ->
            direct[i] ?: run {
                val n = nearestTagged(sorted, i)
                if (n != null && abs(sorted[n].takenAt - sorted[i].takenAt) <= config.untaggedInheritWindowMs) {
                    direct[n]!!
                } else {
                    Where.UNKNOWN
                }
            }
        }
    }

    private fun nearestTagged(sorted: List<MediaPoint>, index: Int): Int? {
        var before = index - 1
        while (before >= 0 && sorted[before].location == null) before--
        var after = index + 1
        while (after < sorted.size && sorted[after].location == null) after++
        val t = sorted[index].takenAt
        val b = before.takeIf { it >= 0 }
        val a = after.takeIf { it < sorted.size }
        return when {
            b == null -> a
            a == null -> b
            t - sorted[b].takenAt <= sorted[a].takenAt - t -> b
            else -> a
        }
    }
}
