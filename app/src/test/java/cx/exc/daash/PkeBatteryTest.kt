package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PkeBatteryTest {
    @Test fun cleanCodeKeepsDigits() {
        assertEquals("123456789012345", PkeBattery.cleanCode(" 1234 5678-9012345 "))
        assertEquals("", PkeBattery.cleanCode(null))
    }

    @Test fun onlyAsksForTheVoltage() = assertEquals("*BT,1234,10,008#", String(PkeBattery.frame("1234")))

    @Test fun parsesVoltage() {
        assertEquals(12.9f, PkeBattery.voltsFrom("*AT,1234,10,008,A1B2C3D4,129#")!!, 0.01f)
        assertEquals(13.4f, PkeBattery.voltsFrom("*AT,x,y,008,CHAL,134")!!, 0.01f)
        assertNull(PkeBattery.voltsFrom("*AT,x,y,008,CHAL,999#")) // out of range
        assertNull(PkeBattery.voltsFrom("*BT,1234,10,008#"))      // our own request, not a reply
        assertNull(PkeBattery.voltsFrom("garbage"))
    }

    @Test fun matchesBoxByCodeOrName() {
        val pke = "123456789012345"
        // Two digits to a byte, somewhere in the advertisement.
        val adv = "0201060aff${pke}0c09".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertTrue(PkeBattery.matches(adv, null, pke))
        assertTrue(PkeBattery.matches(null, "PKE-2345", pke))
        assertFalse(PkeBattery.matches(null, "SomeEarbuds", pke))
        assertFalse(PkeBattery.matches(null, null, "1234")) // too short to match on
    }

    @Test fun masksCodeAndChallenge() {
        val m = PkeBattery.masked("*AT,123456789012345,10,008,SECRETCHAL,129#", "123456789012345")
        assertFalse(m.contains("123456789012345"))
        assertFalse(m.contains("SECRETCHAL"))
        assertTrue(m.contains("2345"))
        assertTrue(m.contains("129"))

        val m2 = PkeBattery.masked("*BT,123456789012345,10,001,2,DEADBEEF0123456789ABCDEF01234567#", "123456789012345")
        assertFalse(m2.contains("123456789012345"))
        assertFalse(m2.contains("DEADBEEF"))
        assertTrue(m2.contains("…2345"))
        assertTrue(m2.contains(",001,2,"))
        assertTrue(m2.endsWith("#"))
    }
}
