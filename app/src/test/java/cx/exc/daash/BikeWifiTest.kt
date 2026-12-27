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

    /** Android forgot that the bike was allowed: a new request every 5 s would close its question before the rider can answer. */
    @Test fun leavesAndroidsQuestionUp() {
        WifiAsk.Question().run {
            assertTrue("over the app at once", paused(1, 300, allowed = false)); assertTrue(up)
            assertFalse("told once", paused(1, 400, allowed = false))
        }
        WifiAsk.Question().run {
            assertFalse("Android Auto comes on after 3 s", paused(1, 3_300, allowed = false))
            assertFalse("not the first request: the rider left the app", paused(2, 300, allowed = true))
            assertFalse(up)
        }
        assertTrue("never allowed: any request can bring it", WifiAsk.Question().paused(2, 300, allowed = false))
        WifiAsk.Question().run {
            assertFalse(look(seen = false, joining = false, nowMs = 5_000)); assertFalse("a moment", look(seen = true, joining = false, nowMs = 6_000))
            assertFalse(look(seen = true, joining = false, nowMs = 7_900)); assertFalse(up)
            assertTrue("seen and not joined", look(seen = true, joining = false, nowMs = 8_000)); assertTrue(up)
            assertFalse("told once", look(seen = true, joining = false, nowMs = 9_000))
        }
        WifiAsk.Question().run {
            look(seen = true, joining = false, nowMs = 1_000); look(seen = true, joining = true, nowMs = 2_000)
            assertFalse("it was joining in between", look(seen = true, joining = false, nowMs = 3_500)); assertFalse(up)
        }
    }

    @Test fun the368GHasTheBiggerScreen() {
        val shared = KnownDashes.panelFor("21334")
        assertEquals(1024 to 425, shared)
        assertEquals(1280 to 535, KnownDashes.panelOf(shared, BikePicker.Model.Z368G))
        assertEquals("the 368K shares its QR code", shared, KnownDashes.panelOf(shared, BikePicker.Model.Z368K))
        assertEquals(800 to 416, KnownDashes.panelOf(KnownDashes.panelFor("21340"), BikePicker.Model.Z368G))
        assertNull(KnownDashes.panelOf(null, BikePicker.Model.Z368G))
    }

    /** Else the phone says "Incorrect Wi-Fi password" again and again after the bike was switched off. */
    @Test
    fun aBikeThatIsGoneIsNotAskedAgainUntilItIsSeen() {
        org.junit.Assert.assertTrue(WifiAsk.refused(1_020))
        org.junit.Assert.assertFalse(WifiAsk.refused(12_000))
        org.junit.Assert.assertTrue(WifiAsk.hold(500, seenSince = false))
        org.junit.Assert.assertTrue(WifiAsk.hold(29_000, seenSince = false))
        org.junit.Assert.assertFalse("back on the air", WifiAsk.hold(500, seenSince = true))
        org.junit.Assert.assertFalse("the old scans are forgotten", WifiAsk.hold(30_000, seenSince = false))
    }
}
