package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeClusterTest {
    private val page = 0x07ea8000L
    private val len = 4 * 4096

    /** A dump buffer with one little-endian int32 written at each field's real address. The buffer
     *  starts at the dump page, and this build's field index into it is (address − PAGE). */
    private fun dump(fields: Map<Long, Int>): ByteArray {
        val b = ByteArray(len)
        for ((va, v) in fields) {
            val o = (va - page).toInt()
            b[o] = (v and 0xFF).toByte()
            b[o + 1] = ((v ushr 8) and 0xFF).toByte()
            b[o + 2] = ((v ushr 16) and 0xFF).toByte()
            b[o + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        return b
    }

    @Test fun readsTheDashReadings() {
        val s = BikeCluster.parse(dump(mapOf(
            0x07ea8ce8L to 5200,   // rpm
            0x07ea8cd4L to 33299,  // odo
            0x07ea8d00L to 69,     // trip ×0.1 → 6.9 km
            0x07ea8d0cL to 6,      // fuel /8
            0x07eab1dcL to 62,     // economy ×0.1 → 6.2 L/100km
            0x07ea8da4L to 198,    // front kPa → 28.7 psi
            0x07ea8da8L to 203,    // rear kPa  → 29.4 psi
            0x07ea8db4L to 76,     // front temp +50 → 26 °C
            0x07ea8db8L to 76,     // rear temp  +50 → 26 °C
            0x07ea8dfcL to 0,      // engine running
        )))!!
        assertEquals(5200.0, s.rpm!!, 0.0)
        assertEquals(33299.0, s.odoKm!!, 0.0)
        assertEquals(6.9, s.tripKm!!, 0.001)
        assertEquals(6, s.fuelBars)
        assertEquals(6.2, s.econL100!!, 0.001)
        assertEquals(28.7, s.tpmsFrontPsi!!, 0.05)
        assertEquals(29.4, s.tpmsRearPsi!!, 0.05)
        assertEquals(26.0, s.tpmsFrontTempC!!, 0.0)
        assertEquals(26.0, s.tpmsRearTempC!!, 0.0)
        assertTrue(s.engineOn!!)
    }

    @Test fun engineOffWhenFlagSet() {
        val s = BikeCluster.parse(dump(mapOf(0x07ea8ce8L to 0, 0x07ea8dfcL to 256)))!!
        assertEquals(false, s.engineOn)
    }

    @Test fun rejectsGarbageBlock() {
        // Every byte is 0xFF, so every field reads −1 and none passes a sanity check: not our struct.
        assertNull(BikeCluster.parse(ByteArray(len) { 0xFF.toByte() }))
    }

    @Test fun rejectsShortBuffer() {
        assertNull(BikeCluster.parse(ByteArray(100)))
    }

    @Test fun absentTyreStaysNull() {
        // Only a plausible odometer; tyres absent (zero kPa fails the 1..600 check), so neither the
        // pressure nor the temperature is reported.
        val s = BikeCluster.parse(dump(mapOf(0x07ea8cd4L to 12000)))!!
        assertEquals(12000.0, s.odoKm!!, 0.0)
        assertNull(s.tpmsFrontPsi)
        assertNull(s.tpmsFrontTempC)
    }
}
