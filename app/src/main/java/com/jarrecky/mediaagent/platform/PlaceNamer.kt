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

    /**
     * Name for a group of photo locations: the most significant town near them (see [PlacePicker]),
     * in the phone's language when the geocoder knows it. Falls back to the geocoder's answer for
     * the centre point when no town of 5,000+ is within 30 km (remote mountains, at sea).
     */
    suspend fun placeName(points: List<LatLon>): String? {
        if (points.isEmpty()) return null
        val city = withContext(Dispatchers.Default) { PlacePicker.forEvent(points, cities) }
        if (city != null) return PlacePicker.localizedOrDefault(city, geocode(city.location)?.locality)
        return geocode(Geo.centroid(points))?.let { it.locality ?: it.subAdminArea ?: it.adminArea ?: it.countryName }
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
