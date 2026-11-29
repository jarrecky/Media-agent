package com.jarrecky.mediaagent.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class GeoTest {
    @Test
    fun `krakow to berlin is about 530 km`() {
        assertEquals(531.0, Geo.distanceKm(LatLon(50.0614, 19.9366), LatLon(52.52, 13.405)), 10.0)
    }

    @Test
    fun `zero zero is not a location`() {
        assertFalse(Geo.isValid(0.0, 0.0))
    }

    @Test
    fun `parses ISO 6709 video locations`() {
        assertEquals(LatLon(52.52, 13.405), Geo.parseIso6709("+52.5200+013.4050/"))
        assertEquals(LatLon(-33.8688, 151.2093), Geo.parseIso6709("-33.8688+151.2093+012.000/"))
        assertNull(Geo.parseIso6709(null))
        assertNull(Geo.parseIso6709("+00.0000+000.0000/"))
    }
}
