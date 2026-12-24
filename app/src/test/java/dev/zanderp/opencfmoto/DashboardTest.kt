package dev.zanderp.opencfmoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DashboardTest {
    private val files by lazy { File("src/main/assets/" + DashDesign.ASSET).inputStream().use { DashDesign.unzip(it) } }

    @Test fun bundledDesignIsValidAndComplete() {
        val pack = DashPack.parse(String(files.getValue(DashPack.MANIFEST)))
        assertEquals("terminal", pack.id)
        assertTrue(pack.day != null)
        assertEquals(emptySet<String>(), pack.images - files.keys)
    }

    @Test fun averageNeedsSomeMovement() {
        assertNull(Dashboard.averageKmh(10.0, 1_000))
        assertEquals(60.0, Dashboard.averageKmh(1_000.0, 60_000)!!, 0.001)
    }

    @Test fun standstillJitterIsZero() {
        assertEquals(0.0, Dashboard.cleanSpeed(1.4), 0.0)
        assertEquals(42.0, Dashboard.cleanSpeed(42.0), 0.0)
    }

    @Test fun redrawsOnlyWhenSomethingVisibleChanges() {
        fun sig(kmh: Double?, day: Boolean = false) = Dashboard.signatureOf(Dashboard.Data(speedKmh = kmh), day)
        assertEquals(sig(50.1), sig(50.4))
        assertNotEquals(sig(50.0), sig(51.0))
        assertNotEquals(sig(0.0), sig(null))
        assertNotEquals(sig(50.0), sig(50.0, day = true))
    }
}
