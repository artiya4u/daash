// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Test

class PickPlaceTest {
    @Test
    fun theSearchAreaStaysOnTheMap() {
        assertEquals(listOf(12.0, 99.0, 14.0, 101.0), PickPlaceActivity.around(13.0, 100.0))
        assertEquals("date line", listOf(-18.5, 178.8, -16.5, 180.0), PickPlaceActivity.around(-17.5, 179.8))
        assertEquals("pole", listOf(88.5, -180.0, 90.0, -178.5), PickPlaceActivity.around(89.5, -179.5))
    }
}
