package com.jarrecky.mediaagent.domain

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

object Geo {
    private const val EARTH_RADIUS_KM = 6371.0088

    fun distanceKm(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Simple mean; fine for points that are within a few hundred km of each other. */
    fun centroid(points: List<LatLon>): LatLon {
        require(points.isNotEmpty())
        return LatLon(points.sumOf { it.lat } / points.size, points.sumOf { it.lon } / points.size)
    }

    /** Grid cell of roughly [cellDeg] degrees (0.01° ≈ 1.1 km of latitude). */
    fun cellOf(p: LatLon, cellDeg: Double = 0.01): Pair<Long, Long> =
        floor(p.lat / cellDeg).toLong() to floor(p.lon / cellDeg).toLong()

    /**
     * Treats (0,0) and out-of-range values as "no location": phones without a GPS fix,
     * and photos whose location was redacted, report exactly 0/0.
     */
    fun isValid(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null &&
            lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(lat == 0.0 && lon == 0.0)

    private val ISO6709 = Regex("""([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""")

    /** Videos store their location like "+52.5200+013.4050/" (ISO 6709). */
    fun parseIso6709(value: String?): LatLon? {
        val m = value?.let { ISO6709.find(it) } ?: return null
        val lat = m.groupValues[1].toDoubleOrNull()
        val lon = m.groupValues[2].toDoubleOrNull()
        return if (isValid(lat, lon)) LatLon(lat!!, lon!!) else null
    }
}
