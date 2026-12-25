// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package daash.exc.cx

/**
 * Where a design goes on a dash of [w]×[h] pixels: as big as it fits, and stretched a little ([STRETCH]) to fill what
 * is left, so most dashes have no empty edges. [height] is how much of the design is shown, from the top.
 */
internal class DashFit(w: Int, h: Int, val height: Float) {
    val kx: Float
    val ky: Float
    /** Empty space on each side, and above and below. */
    val dx: Float
    val dy: Float

    init {
        val byWidth = w / DashPack.W
        val byHeight = h / height
        val k = minOf(byWidth, byHeight)
        kx = minOf(byWidth, k * STRETCH)
        ky = minOf(byHeight, k * STRETCH)
        dx = (w - DashPack.W * kx) / 2f
        dy = (h - height * ky) / 2f
    }

    companion object {
        /** More than this and the figures look squashed. */
        const val STRETCH = 1.15f
    }
}
