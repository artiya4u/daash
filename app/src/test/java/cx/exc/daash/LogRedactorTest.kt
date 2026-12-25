package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {
    @Test
    fun redactsUrlPassword() {
        val out = LogRedactor.redact("qr ssid=CFMOTO-x&pwd=supersecret&modelid=1")
        assertTrue(out.contains("pwd=«redacted»"))
        assertFalse(out.contains("supersecret"))
        assertTrue(out.contains("ssid=CFMOTO-x"))
    }

    @Test
    fun masksSerialTail() {
        val out = LogRedactor.redact("""{"HUID":"CRCP230501740"}""")
        assertTrue(out.contains("CRCP"))
        assertFalse(out.contains("CRCP230501740"))
    }

    @Test
    fun updateCheckerVersionCompare() {
        assertTrue(UpdateChecker.isNewer("v1.0.16", "1.0.15"))
        assertFalse(UpdateChecker.isNewer("1.0.15", "1.0.16"))
        assertTrue(UpdateChecker.isNewer("0.1.2.1", "0.1.2"))
    }

    @Test
    fun qrShapeNeverShowsThePassword() {
        for (qr in listOf(
            "http://www.carbit.com.cn/x?ssid=ZT5&pwd=SECRETPW&mac=34%3A28%3A4a%3A04%3Acf%3A3b",
            "http://admin.motomorini.com/app.html?Wifi=ML1#SECRETPW#dc0d30da1b6c",
            "http://g.thinkerride.com?CQKY_5e1c&SECRETPW&ap=1",
            "CQKY_5e1c&SECRETPW&ap=1",
            "WIFI:T:WPA;S:Bike;P:SECRETPW;;",
            "http://user:SECRETPW@host/x",
            "SECRETPW",
        )) assertFalse(qr, LogRedactor.qrShape(qr).contains("SECRETPW"))
        assertEquals("http://h.com/‹3›?ssid=‹3›&pwd=‹8›", LogRedactor.qrShape("http://h.com/app?ssid=ZT5&pwd=SECRETPW"))
    }

    @Test
    fun keepsOnlyTheEndOfAddresses() {
        assertEquals("dash ZT (…1b:6c)", LogRedactor.redact("dash ZT (dc:0d:30:da:1b:6c)"))
        assertEquals("mac=…1b6c x", LogRedactor.redact("mac=dc0d30da1b6c x"))
        assertEquals("15:16:00.213  fps=30", LogRedactor.redact("15:16:00.213  fps=30"))
    }

    @Test
    fun sharingCleansOldLogs() {
        val old = """
            1  [search] AA: resolved → Home (13.746001,100.534002)
            2  [NAV] → navigating to "Home" — phone Maps + dash (AA)
            3  [NAV] next: TURN_LEFT exit 2 Home
            4  [NAV] next: STRAIGHT Home
            5  QR raw: http://x?Home#Home
            6  kept
        """.trimIndent()
        val out = LogRedactor.forSharing(old, includeSecrets = false)
        assertFalse(out, out.contains("Home") || out.contains("13.7"))
        assertEquals(6, out.lines().size)
        assertTrue(out.contains("6  kept") && out.contains("TURN_LEFT exit 2"))
    }

    @Test
    fun searchPositionIsRounded() = assertEquals(13.746, NominatimSearch.rounded(13.74649), 1e-9)
}
