package com.jarrecky.mediaagent.platform

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.jarrecky.mediaagent.domain.Geo
import com.jarrecky.mediaagent.domain.LatLon
import com.jarrecky.mediaagent.domain.places.CityIndex
import com.jarrecky.mediaagent.domain.places.PlacePicker
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Names places after the most significant nearby town, using an offline town list, and
 * Android's built-in Geocoder (free, no API key, needs a network connection) for the name in
 * the phone's language. Without a connection the town's GeoNames name is used.
 */
class PlaceNamer(private val context: Context) {

    /** Towns of 5,000+ inhabitants (GeoNames, CC BY 4.0), loaded once on first use (~70k entries). */
    private val cities: CityIndex by lazy {
        GZIPInputStream(context.assets.open("geo/cities5000.tsv.gz")).bufferedReader().useLines { CityIndex.parse(it) }
    }

    /** Geocoder answers per ~1 km square, so nearby photos don't each cost a network call. */
    private val localityCache = HashMap<Pair<Long, Long>, String?>()

    /**
     * Name for a group of photo locations: the place most of the photos were taken in. The
     * geocoder names a sample of the photos' locations (not their average) and the most common
     * plausible answer wins. Offline, or if the geocoder has nothing usable, the nearest town
     * from the bundled list is used, with city districts mapped to their city.
     */
    suspend fun placeName(points: List<LatLon>): String? {
        if (points.isEmpty()) return null
        PlacePicker.vote(PlacePicker.samples(points).map { locality(it) })?.let { return it }
        val city = withContext(Dispatchers.Default) { PlacePicker.offline(points, cities) } ?: return null
        return PlacePicker.localizedOrDefault(city, locality(city.location))
    }

    private suspend fun locality(p: LatLon): String? {
        val key = Math.round(p.lat * 100) to Math.round(p.lon * 100)
        if (localityCache.containsKey(key)) return localityCache[key]
        val a = geocode(p)
        // Prefer the town (locality); outside town limits fall back to the area around it.
        val name = listOfNotNull(a?.locality, a?.subAdminArea).firstOrNull(PlacePicker::isPlausibleName)
        localityCache[key] = name
        return name
    }

    suspend fun cityName(location: LatLon): String? = placeName(listOf(location))

    private suspend fun geocode(location: LatLon): Address? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        val address = withTimeoutOrNull(10_000) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(location.lat, location.lon, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) { cont.resume(addresses.firstOrNull()) }
                        override fun onError(errorMessage: String?) { cont.resume(null) }
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    runCatching { geocoder.getFromLocation(location.lat, location.lon, 1)?.firstOrNull() }.getOrNull()
                }
            }
        }
        return address
    }
}
