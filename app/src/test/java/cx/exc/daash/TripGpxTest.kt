package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripGpxTest {
    @Test
    fun writesValidTrack() {
        val trip = Trip(
            id = "1",
            start = 1_700_000_000_000L,
            end = 1_700_000_360_000L,
            distanceMeters = 12_500.0,
            movingTimeMs = 360_000L,
            maxSpeedMs = 25f,
            points = listOf(
                TrackPoint(45.0, 25.0, 1_700_000_000_000L, 10f),
                TrackPoint(45.01, 25.01, 1_700_000_180_000L, 12f),
            ),
        )
        val xml = TripGpx.toXml(trip)
        assertTrue(xml.contains("<gpx"))
        assertTrue(xml.contains("trkpt lat=\"45.000000\""))
        assertTrue(xml.contains("<time>"))

        // Well-formed, with both points (the app's own reader needs Android).
        val points = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(xml.byteInputStream()).getElementsByTagName("trkpt")
        assertEquals(2, points.length)
        assertEquals("25.010000", points.item(1).attributes.getNamedItem("lon").nodeValue)
        assertTrue(TripGpx.suggestedFileName(trip).endsWith(".gpx"))
    }
}
