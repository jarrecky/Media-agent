package com.jarrecky.mediaagent.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class HomeDetectorTest {
    private val day = 24 * 60 * 60 * 1000L
    private val home = LatLon(50.0614, 19.9366)
    private val berlin = LatLon(52.52, 13.405)

    @Test
    fun `home wins on distinct days, not on photo count`() {
        val homeShots = (0 until 20).map { LatLon(home.lat + it * 0.0001, home.lon) to it * 7 * day }
        val festival = (0 until 500).map { berlin to 300 * day + it * 60_000L }
        val places = HomeDetector.frequentPlaces(homeShots + festival, ZoneOffset.UTC)
        assertTrue(Geo.distanceKm(places.first().center, home) < 1)
        assertEquals(20, places.first().distinctDays)
    }

    @Test
    fun `not enough evidence gives no home`() {
        assertNull(HomeDetector.detectHome(listOf(home to 0L, home to day)))
    }
}
