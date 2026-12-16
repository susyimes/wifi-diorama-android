package dev.wifidiorama

import dev.wifidiorama.radio.WifiSurvey
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingsCompatTest {
    @Test
    fun decodesLegacy3FieldAndEnriched6FieldRecords() {
        val plan = FloorPlan.showroom()
        val legacy = "2.5,5.5,-52;8.5,2.0,-74;99.0,99.0,-50;1.0,1.0,-127;broken;"
        val decoded = Readings.decodePoints(legacy, plan)
        assertEquals(2, decoded.size)
        assertEquals(-52, decoded[0].rssi)
        assertEquals(0, decoded[0].frequencyMHz)
        assertEquals(0, decoded[0].speedMbps)

        val enriched = listOf(
            Readings.Point(3.1f, 5.2f, -48, 5180, 866, 1700000001000L),
            Readings.Point(9.0f, 6.1f, -78, 2437, 144, 1700000002000L)
        )
        val raw = Readings.encodePoints(enriched)
        val roundTrip = Readings.decodePoints(raw, plan)
        assertEquals(2, roundTrip.size)
        assertEquals(5180, roundTrip[0].frequencyMHz)
        assertEquals(866, roundTrip[0].speedMbps)
        assertEquals(1700000001000L, roundTrip[0].timestampMs)
        assertEquals(2437, roundTrip[1].frequencyMHz)
        assertEquals(144, roundTrip[1].speedMbps)
    }

    @Test
    fun mapsWifiFrequenciesToChannelsAcrossBands() {
        assertEquals(1, WifiSurvey.frequencyToChannel(2412))
        assertEquals(6, WifiSurvey.frequencyToChannel(2437))
        assertEquals(11, WifiSurvey.frequencyToChannel(2462))
        assertEquals(14, WifiSurvey.frequencyToChannel(2484))
        assertEquals(36, WifiSurvey.frequencyToChannel(5180))
        assertEquals(149, WifiSurvey.frequencyToChannel(5745))
        assertEquals(1, WifiSurvey.frequencyToChannel(5955))
        assertEquals(0, WifiSurvey.frequencyToChannel(0))
    }
}
