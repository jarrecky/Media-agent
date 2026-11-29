package com.jarrecky.mediaagent.domain

import java.time.Instant
import java.time.ZoneId

/** A place where the user took photos, ranked by on how many distinct days they did so. */
data class FrequentPlace(val center: LatLon, val distinctDays: Int, val itemCount: Int)

/**
 * Finds the places the user returns to most often. The top one is assumed to be "home".
 *
 * Counting distinct *days* rather than photos stops a single 800-photo festival from
 * outweighing a home where the user takes a few photos every week.
 */
object HomeDetector {

    fun frequentPlaces(
        samples: List<Pair<LatLon, Long>>, // location, timestamp (ms)
        zone: ZoneId = ZoneId.systemDefault(),
        limit: Int = 5,
    ): List<FrequentPlace> {
        if (samples.isEmpty()) return emptyList()
        // ~2 km cells so a home on a cell border does not get split in two.
        val byCell = samples.groupBy { Geo.cellOf(it.first, cellDeg = 0.02) }
        val ranked = byCell.map { (_, items) ->
            val days = items.map { Instant.ofEpochMilli(it.second).atZone(zone).toLocalDate() }.toSet()
            FrequentPlace(Geo.centroid(items.map { it.first }), days.size, items.size)
        }.sortedWith(compareByDescending<FrequentPlace> { it.distinctDays }.thenByDescending { it.itemCount })

        // Merge places that ended up in neighbouring cells.
        val merged = mutableListOf<FrequentPlace>()
        for (place in ranked) {
            if (merged.none { Geo.distanceKm(it.center, place.center) < 3.0 }) merged += place
            if (merged.size == limit) break
        }
        return merged
    }

    /** Needs a minimum of evidence, otherwise every place would look like an "event". */
    fun detectHome(samples: List<Pair<LatLon, Long>>, minDistinctDays: Int = 5): FrequentPlace? =
        frequentPlaces(samples, limit = 1).firstOrNull()?.takeIf { it.distinctDays >= minDistinctDays }
}
