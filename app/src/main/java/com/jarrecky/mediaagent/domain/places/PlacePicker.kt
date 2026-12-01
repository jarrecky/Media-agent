package com.jarrecky.mediaagent.domain.places

import com.jarrecky.mediaagent.domain.Geo
import com.jarrecky.mediaagent.domain.LatLon
import kotlin.math.floor
import kotlin.math.pow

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
 * Picks the place an event is named after: the most *significant* town near the photos,
 * rather than whatever village the average of all photo locations happens to land in.
 *
 * For each photo location, every town within [RADIUS_KM] scores population × 1/(1 + (d/[HALF_KM])²):
 * a big town a few km away beats a small one next door, while a far-away city doesn't win
 * just by being big. Each photo votes for its best town; the town with most votes wins.
 *
 * Examples: photos around Zakopane, Kościelisko or Gubałówka → Zakopane (not Nowy Targ, 20 km
 * away); photos in Wieliczka, 13 km from Kraków → Kraków.
 */
object PlacePicker {
    const val RADIUS_KM = 30.0
    const val HALF_KM = 5.0
    private const val MAX_SAMPLES = 25

    fun bestNear(p: LatLon, index: CityIndex): City? =
        index.near(p, RADIUS_KM).maxByOrNull { (city, d) -> city.population / (1 + (d / HALF_KM).pow(2)) }?.first

    fun forEvent(points: List<LatLon>, index: CityIndex): City? {
        if (points.isEmpty()) return null
        val step = maxOf(1, points.size / MAX_SAMPLES)
        val votes = points.indices.step(step).mapNotNull { bestNear(points[it], index) }
        if (votes.isEmpty()) return null
        return votes.groupingBy { it }.eachCount()
            .maxWithOrNull(compareBy<Map.Entry<City, Int>> { it.value }.thenBy { it.key.population })?.key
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
