package com.jarrecky.mediaagent.domain.places

import com.jarrecky.mediaagent.domain.Geo
import com.jarrecky.mediaagent.domain.LatLon
import kotlin.math.floor

data class City(val name: String, val location: LatLon, val population: Int)

/** Towns of 5,000+ inhabitants (GeoNames), bucketed in a coarse grid for fast nearby lookups. */
class CityIndex(cities: List<City>) {
    private val buckets: Map<Pair<Int, Int>, List<City>> = cities.groupBy { key(it.location) }

    /** Cities within [radiusKm], with their distance. */
    fun near(p: LatLon, radiusKm: Double): List<Pair<City, Double>> {
        val (bx, by) = key(p)
        val span = 1 // 0.5° buckets: one ring of neighbours covers ~30 km everywhere but near the poles
        return (bx - span..bx + span).flatMap { x -> (by - span..by + span).flatMap { y -> buckets[x to y].orEmpty() } }
            .map { it to Geo.distanceKm(p, it.location) }
            .filter { it.second <= radiusKm }
    }

    private fun key(p: LatLon) = floor(p.lat / CELL).toInt() to floor(p.lon / CELL).toInt()

    companion object {
        private const val CELL = 0.5

        /** Lines of "lat \t lon \t population \t name". */
        fun parse(lines: Sequence<String>): CityIndex = CityIndex(
            lines.mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 4) return@mapNotNull null
                val lat = f[0].toDoubleOrNull() ?: return@mapNotNull null
                val lon = f[1].toDoubleOrNull() ?: return@mapNotNull null
                City(f[3], LatLon(lat, lon), f[2].toIntOrNull() ?: 0)
            }.toList(),
        )
    }
}

/**
 * Decides which place an event is named after, as precisely as possible: where the photos were
 * actually taken, not the nearest big city and not the average of all locations (which for a
 * trip around a town often lands in a neighbouring village).
 *
 * Main path: the geocoder names up to [MAX_SAMPLES] photo locations and the most common
 * plausible answer wins. Offline path: the nearest place in the town list, where a city
 * district is replaced by its city.
 */
object PlacePicker {
    const val MAX_SAMPLES = 12
    /** Offline: places further than this from every photo are not considered. */
    const val NEAREST_RADIUS_KM = 15.0
    /** Offline: a place this close to one at least [CITY_FACTOR] times bigger is treated as its district. */
    const val DISTRICT_RADIUS_KM = 12.0
    const val CITY_FACTOR = 5

    /** Up to [MAX_SAMPLES] locations spread evenly over the event. */
    fun samples(points: List<LatLon>): List<LatLon> {
        if (points.size <= MAX_SAMPLES) return points
        return List(MAX_SAMPLES) { i -> points[i * points.size / MAX_SAMPLES] }
    }

    /** The most common plausible name (ties: the one seen first). */
    fun vote(names: List<String?>): String? =
        names.filterNotNull().map { it.trim() }.filter(::isPlausibleName)
            .groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.key

    /**
     * Geocoders sometimes answer with address fragments instead of a place: floor numbers
     * ("III p."), house numbers, codes. A place name has at least 3 letters and no digits, and
     * isn't just a Roman numeral with an abbreviation.
     */
    fun isPlausibleName(name: String): Boolean {
        val letters = name.count { it.isLetter() }
        if (letters < 3 || name.any { it.isDigit() }) return false
        return !Regex("""^[IVXLCivxlc]+\s*[pP]?\.?$""").matches(name.trim())
    }

    /** Offline fallback: the nearest listed place to each photo, districts mapped to their city; most votes wins. */
    fun offline(points: List<LatLon>, index: CityIndex): City? {
        val votes = samples(points).mapNotNull { nearestPlace(it, index) }
        if (votes.isEmpty()) return null
        return votes.groupingBy { it }.eachCount()
            .maxWithOrNull(compareBy<Map.Entry<City, Int>> { it.value }.thenBy { it.key.population })?.key
    }

    fun nearestPlace(p: LatLon, index: CityIndex): City? {
        val nearest = index.near(p, NEAREST_RADIUS_KM).minByOrNull { it.second }?.first ?: return null
        // "Psie Pole" or "Śródmieście" are listed separately but belong to Wrocław.
        val city = index.near(nearest.location, DISTRICT_RADIUS_KM)
            .map { it.first }
            .filter { it.population >= nearest.population * CITY_FACTOR }
            .maxByOrNull { it.population }
        return city ?: nearest
    }

    /**
     * Android's geocoder gives the town's name in the phone's language ("Kraków", "Warszawa"),
     * but at a town's centre point it may answer with a district. Accept its answer only if it
     * starts like the GeoNames name (ignoring accents), so "Warszawa" replaces "Warsaw" but a
     * district name doesn't replace the town.
     */
    fun localizedOrDefault(city: City, geocoded: String?): String {
        if (geocoded.isNullOrBlank()) return city.name
        val a = fold(geocoded).take(3)
        val b = fold(city.name).take(3)
        return if (a.length == 3 && a == b) geocoded else city.name
    }

    private fun fold(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace("ł", "l").replace("Ł", "L").lowercase().filter { it.isLetter() }

}
