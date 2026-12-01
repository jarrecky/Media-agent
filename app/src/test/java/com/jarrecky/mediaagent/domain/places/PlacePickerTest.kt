package com.jarrecky.mediaagent.domain.places

import com.jarrecky.mediaagent.domain.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/** Uses the real town list shipped with the app. */
class PlacePickerTest {
    private val index = GZIPInputStream(File("src/main/assets/geo/cities5000.tsv.gz").inputStream()).bufferedReader().useLines {
        CityIndex.parse(it)
    }

    private val zakopaneCentre = LatLon(49.2992, 19.9496)
    private val koscielisko = LatLon(49.2900, 19.8870) // village west of Zakopane
    private val gubalowka = LatLon(49.3070, 19.9300) // hill above Zakopane
    private val morskieOko = LatLon(49.2013, 20.0713) // lake in the Tatras, ~15 km from Zakopane
    private val wieliczka = LatLon(49.9871, 20.0647) // 13 km from Kraków

    @Test
    fun `a trip around Zakopane is named Zakopane`() {
        val trip = List(10) { zakopaneCentre } + List(6) { koscielisko } + List(4) { gubalowka } + List(3) { morskieOko }
        assertEquals("Zakopane", PlacePicker.forEvent(trip, index)?.name)
    }

    @Test
    fun `surrounding villages and the mountains map to the town`() {
        assertEquals("Zakopane", PlacePicker.bestNear(koscielisko, index)?.name)
        assertEquals("Zakopane", PlacePicker.bestNear(morskieOko, index)?.name)
    }

    @Test
    fun `a small town next to a big city takes the city's name`() {
        assertEquals("Kraków", PlacePicker.bestNear(wieliczka, index)?.name)
    }

    @Test
    fun `far from any town there is no pick`() {
        assertNull(PlacePicker.forEvent(listOf(LatLon(0.5, -30.0)), index)) // middle of the Atlantic
    }

    @Test
    fun `localized names are used only when they are the same town`() {
        val warsaw = City("Warsaw", LatLon(52.23, 21.01), 1_700_000)
        assertEquals("Warszawa", PlacePicker.localizedOrDefault(warsaw, "Warszawa"))
        assertEquals("Warsaw", PlacePicker.localizedOrDefault(warsaw, "Śródmieście"))
        assertEquals("Łódź", PlacePicker.localizedOrDefault(City("Lodz", LatLon(51.77, 19.46), 680_000), "Łódź"))
        assertEquals("Warsaw", PlacePicker.localizedOrDefault(warsaw, null))
    }
}
