package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeWifiTest {
    @Test fun asksAgainOnlyWhenItHelps() {
        fun ask(allowed: Boolean = true, joining: Boolean = false, seen: Int? = 6, since: Int? = null, n: Int = 0) = WifiNudge.due(allowed, joining, seen, since, n)
        assertTrue(ask())
        assertFalse("not on the air", ask(seen = null))
        assertFalse("Android gets a moment first", ask(seen = 5))
        assertFalse("its question may be on the screen", ask(allowed = false))
        assertFalse("already joining", ask(joining = true))
        assertFalse(ask(seen = 20, since = 14, n = 1)); assertTrue(ask(seen = 21, since = 15, n = 1))
        assertFalse("not for ever", ask(seen = 60, since = 40, n = 2))
    }

    @Test fun the368GHasTheBiggerScreen() {
        val shared = KnownDashes.panelFor("21334")
        assertEquals(1024 to 425, shared)
        assertEquals(1280 to 535, KnownDashes.panelOf(shared, BikePicker.Model.Z368G))
        assertEquals("the 368K shares its QR code", shared, KnownDashes.panelOf(shared, BikePicker.Model.Z368K))
        assertEquals(800 to 416, KnownDashes.panelOf(KnownDashes.panelFor("21340"), BikePicker.Model.Z368G))
        assertNull(KnownDashes.panelOf(null, BikePicker.Model.Z368G))
    }
}
