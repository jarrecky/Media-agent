package com.jarrecky.mediaagent.domain.places

import com.jarrecky.mediaagent.domain.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/** Uses the real town list shipped with the app. */
class PlacePickerTest {
    private val index = GZIPInputStream(File("src/main/assets/geo/cities5000.tsv.gz").inputStream()).bufferedReader().useLines {
        CityIndex.parse(it)
    }

    private val wroclawRynek = LatLon(51.1100, 17.0320)
    private val wroclawPsiePole = LatLon(51.1460, 17.1100)
    private val zakopaneCentre = LatLon(49.2992, 19.9496)
    private val koscielisko = LatLon(49.2900, 19.8870)
    private val wieliczka = LatLon(49.9871, 20.0647)

    @Test
    fun `geocoder answers vote, junk answers are ignored`() {
        assertEquals("Wrocław", PlacePicker.vote(listOf("Wrocław", "IIIp", "Wrocław", null, "III p.", "Wrocław")))
        assertEquals("Zakopane", PlacePicker.vote(listOf("Zakopane", "Kościelisko", "Zakopane")))
        assertNull(PlacePicker.vote(listOf("IIIp", "12", null)))
    }

    @Test
    fun `plausible place names`() {
        assertTrue(PlacePicker.isPlausibleName("Wrocław"))
        assertTrue(PlacePicker.isPlausibleName("Bielsko-Biała"))
        assertTrue(PlacePicker.isPlausibleName("Łódź"))
        assertFalse(PlacePicker.isPlausibleName("IIIp"))
        assertFalse(PlacePicker.isPlausibleName("III p."))
        assertFalse(PlacePicker.isPlausibleName("Lok. 12"))
        assertFalse(PlacePicker.isPlausibleName("XI"))
    }

    @Test
    fun `offline, Wrocław districts map to Wrocław`() {
        assertEquals("Wrocław", PlacePicker.nearestPlace(wroclawRynek, index)?.name)
        assertEquals("Wrocław", PlacePicker.nearestPlace(wroclawPsiePole, index)?.name)
        assertEquals("Wrocław", PlacePicker.offline(List(5) { wroclawRynek } + List(2) { wroclawPsiePole }, index)?.name)
    }

    @Test
    fun `offline, places are precise rather than the biggest nearby`() {
        assertEquals("Wieliczka", PlacePicker.nearestPlace(wieliczka, index)?.name) // not Kraków
        assertEquals("Zakopane", PlacePicker.offline(List(6) { zakopaneCentre } + List(3) { koscielisko }, index)?.name)
    }

    @Test
    fun `offline, far from any town there is no pick`() {
        assertNull(PlacePicker.offline(listOf(LatLon(0.5, -30.0)), index)) // middle of the Atlantic
    }

    @Test
    fun `samples are spread over the event`() {
        val points = List(100) { LatLon(it.toDouble() / 100, 0.0) }
        val s = PlacePicker.samples(points)
        assertEquals(PlacePicker.MAX_SAMPLES, s.size)
        assertEquals(points.first(), s.first())
        assertTrue(s.last().lat > 0.9)
    }

    @Test
    fun `localized names are used only when they are the same town`() {
        val warsaw = City("Warsaw", LatLon(52.23, 21.01), 1_700_000)
        assertEquals("Warszawa", PlacePicker.localizedOrDefault(warsaw, "Warszawa"))
        assertEquals("Warsaw", PlacePicker.localizedOrDefault(warsaw, "Śródmieście"))
        assertEquals("Warsaw", PlacePicker.localizedOrDefault(warsaw, null))
    }
}
