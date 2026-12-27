// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A wrong destination can leave a rider lost. */
class NavLauncherTest {
    @Test
    fun aSpotGoesOutExactlyAsSaved() {
        for (spot in listOf("13.756331,100.501762", "-33.868820,151.209290", "0.000001,-0.000001")) {
            val links = NavLauncher.links(spot)
            assertEquals("https://www.google.com/maps/dir/?api=1&destination=$spot&travelmode=driving&dir_action=navigate", links[0])
            assertEquals("geo:$spot?q=$spot", links[1])
        }
    }

    /** It searches for the coordinates, and went to the middle of the subdistrict. */
    @Test
    fun neverTheLinkThatSearches() {
        for (dest in listOf("13.756331,100.501762", "Grand Palace")) assertTrue(NavLauncher.links(dest).none { it.startsWith("google.navigation") })
    }

    @Test
    fun textGoesOutAsWritten() {
        val link = NavLauncher.links("วัดพระแก้ว 1/2 & Co")[0]
        val to = link.substringAfter("destination=").substringBefore("&")
        assertFalse(to.contains("+"))
        assertEquals("วัดพระแก้ว 1/2 & Co", java.net.URLDecoder.decode(to, "UTF-8"))
    }

    @Test
    fun anAddressWithNumbersIsNoSpot() {
        for (text in listOf("12,5", "99, 4 Main Road", "13.75", "13.756331,100.501762 (Work)")) assertFalse(text, NavLauncher.isSpot(text))
    }
}
