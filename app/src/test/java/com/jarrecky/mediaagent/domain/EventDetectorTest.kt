package com.jarrecky.mediaagent.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EventDetectorTest {
    private val hour = EventDetectionConfig.HOUR
    private val day = 24 * hour
    private val krakow = LatLon(50.0614, 19.9366)
    private val berlin = LatLon(52.5200, 13.4050)
    private val friend = LatLon(50.0800, 19.9000) // ~3.3 km from home, same city
    private val t0 = 1_700_000_000_000L
    private var nextId = 1L

    private fun shots(at: Long, where: LatLon?, count: Int, everyMs: Long = 10 * 60_000) =
        (0 until count).map { MediaPoint(nextId++, at + it * everyMs, where) }

    @Test
    fun `weekend festival in another city becomes one event`() {
        val media = shots(t0, krakow, 5) +
            shots(t0 + 1 * day, berlin, 40) + // Friday
            shots(t0 + 2 * day, berlin, 60) + // Saturday
            shots(t0 + 3 * day, berlin, 30) + // Sunday
            shots(t0 + 4 * day, krakow, 3) // back home on Monday
        val events = EventDetector().detect(media, krakow, now = t0 + 5 * day)
        assertEquals(1, events.size)
        assertEquals(130, events[0].mediaIds.size)
        assertTrue(Geo.distanceKm(events[0].center, berlin) < 1)
    }

    @Test
    fun `evening at a friend's place in the same city is an event`() {
        val media = shots(t0, krakow, 3) + shots(t0 + 5 * hour, friend, 15, everyMs = 5 * 60_000) + shots(t0 + 10 * hour, krakow, 2)
        val events = EventDetector().detect(media, krakow, now = t0 + 2 * day)
        assertEquals(1, events.size)
        assertEquals(15, events[0].mediaIds.size)
    }

    @Test
    fun `too few photos away from home is not an event`() {
        val media = shots(t0, berlin, 2) + shots(t0 + day, krakow, 2)
        assertTrue(EventDetector().detect(media, krakow, now = t0 + 3 * day).isEmpty())
    }

    @Test
    fun `three files away from home are enough for an event`() {
        val media = shots(t0, friend, 3) + shots(t0 + 6 * hour, krakow, 1)
        assertEquals(3, EventDetector().detect(media, krakow, now = t0 + 2 * day).single().mediaIds.size)
    }

    @Test
    fun `ignored place is treated like home`() {
        val media = shots(t0, friend, 10) + shots(t0 + 6 * hour, krakow, 1)
        val config = EventDetectionConfig(ignoredPlaces = listOf(friend to 1.0))
        assertTrue(EventDetector(config).detect(media, krakow, now = t0 + 2 * day).isEmpty())
        // A big "whole area" radius also covers a trip to Berlin.
        val trip = shots(t0, berlin, 20) + shots(t0 + day, krakow, 1)
        assertTrue(EventDetector(EventDetectionConfig(ignoredPlaces = listOf(berlin to 25.0))).detect(trip, krakow, now = t0 + 3 * day).isEmpty())
    }

    @Test
    fun `ongoing trip is not reported until it settles`() {
        val media = shots(t0, berlin, 30)
        assertTrue(EventDetector().detect(media, krakow, now = t0 + 6 * hour).isEmpty())
        assertEquals(1, EventDetector().detect(media, krakow, now = t0 + 2 * day).size)
    }

    @Test
    fun `back home closes the event after settling time even within a day`() {
        val media = shots(t0, berlin, 20) + shots(t0 + 8 * hour, krakow, 1)
        // 13 h after the last Berlin photo, user is home again.
        assertEquals(1, EventDetector().detect(media, krakow, now = t0 + 3 * hour + 13 * hour).size)
    }

    @Test
    fun `photos without GPS during the trip are included`() {
        val media = shots(t0, berlin, 10) + shots(t0 + 2 * hour, null, 5) + shots(t0 + 3 * hour, berlin, 10) + shots(t0 + day, krakow, 1)
        val events = EventDetector().detect(media, krakow, now = t0 + 3 * day)
        assertEquals(25, events.single().mediaIds.size)
    }

    @Test
    fun `two separate trips with a long gap are two events`() {
        val media = shots(t0, berlin, 20) + shots(t0 + 5 * day, berlin, 20)
        assertEquals(2, EventDetector().detect(media, krakow, now = t0 + 10 * day).size)
    }

    @Test
    fun `road trip to a far away city splits`() {
        val paris = LatLon(48.8566, 2.3522)
        val media = shots(t0, berlin, 20) + shots(t0 + 10 * hour, paris, 20)
        assertEquals(2, EventDetector().detect(media, krakow, now = t0 + 5 * day).size)
    }

    @Test
    fun `events near the unscanned backlog edge are held back`() {
        val media = shots(t0, berlin, 20)
        assertTrue(EventDetector().detect(media, krakow, now = t0 + 30 * day, unscannedBefore = t0 - day).isEmpty())
        assertEquals(1, EventDetector().detect(media, krakow, now = t0 + 30 * day, unscannedBefore = t0 - 10 * day).size)
    }
}
