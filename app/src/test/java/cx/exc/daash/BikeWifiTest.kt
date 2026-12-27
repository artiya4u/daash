package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeWifiTest {
    @Test fun asksAnewWhileTheBikeMayComeOn() {
        assertTrue(WifiAsk.anew(true, 0)); assertTrue(WifiAsk.anew(true, 299_000))
        assertFalse("parked", WifiAsk.anew(true, 300_000))
        assertFalse("Android's question may be on the screen", WifiAsk.anew(false, 5_300))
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
