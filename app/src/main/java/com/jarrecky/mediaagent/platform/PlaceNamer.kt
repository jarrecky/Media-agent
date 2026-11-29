package com.jarrecky.mediaagent.platform

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.jarrecky.mediaagent.domain.LatLon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Turns coordinates into a city name ("Berlin") with Android's built-in Geocoder. It is free
 * and needs no API key, but it needs a network connection; without one events are simply
 * named by their dates.
 */
class PlaceNamer(private val context: Context) {

    suspend fun cityName(location: LatLon): String? {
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
        } ?: return null
        return address.locality ?: address.subAdminArea ?: address.adminArea ?: address.countryName
    }
}
