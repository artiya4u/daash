// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context

/**
 * How far a bike's speed and rev gauges go: a little over the top speed its own speedometer shows, and over the
 * revs of its peak power, so the whole gauge is used and never runs out.
 */
enum class BikeScale(val speedMax: Int, val rpmMax: Int) {
    /** 125 and 150 scooters: 115 to 125 km/h shown, peak power at 8,250 to 8,700 rpm. */
    ZONTES_125(140, 10_000),
    /** 350D and 350E: about 155 km/h, 7,500 rpm. 368G, 368K and 368E: 140 to 160 km/h shown, 7,500 rpm; owners see 7,800 flat out. */
    ZONTES_350_SCOOTER(180, 9_000),
    /** T350X and the other 350 motorcycles: 150 to 170 km/h, 9,500 rpm. */
    ZONTES_350(180, 11_000),
    /** 703F: 10,000 rpm. Its top speed is only quoted by one catalogue (250 km/h). */
    ZONTES_703F(240, 12_000),
    /** 703T: 11,200 to 11,500 rpm, no top speed published; taken as the 703F's. */
    ZONTES_703T(240, 13_000),
    /** 703RR: 230 to 257 km/h, 11,200 to 11,500 rpm. */
    ZONTES_703RR(260, 13_000),
    /** Any other bike. */
    OTHER(240, 14_000);

    companion object {
        /** The bike in use: the model the rider picked, else what its name says, else what its dash is known as. */
        fun of(ctx: Context): BikeScale = try {
            of(BikePicker.selected(ctx)?.label, BikeMemory.lastBikeName(ctx), KnownDashes.nameOf(ctx))
        } catch (_: Exception) { OTHER }

        /** The first of [names] that says which model it is. */
        internal fun of(vararg names: String?): BikeScale = names.firstNotNullOfOrNull { it?.let(::named) } ?: OTHER

        private val MODEL = Regex("(125|150)[xvdem]|350[de]|t350x?|350[tx]|368[a-z]?|703(f|t|rr)")

        private fun named(name: String): BikeScale? {
            val words = SupportedBikes.plain(name).split(" ")
            // Without the brand only a whole model name counts: "125" or "350" alone could be any bike.
            val model = words.firstOrNull { MODEL.matches(it.removePrefix("zt")) }?.removePrefix("zt")
                ?: words.joinToString("").takeIf { "zontes" in it || it.startsWith("zt") }
                ?: return null
            return when {
                "703" in model -> when {
                    "703rr" in model -> ZONTES_703RR
                    "703t" in model -> ZONTES_703T
                    else -> ZONTES_703F
                }
                "368" in model || "350d" in model || "350e" in model -> ZONTES_350_SCOOTER
                "350" in model -> ZONTES_350
                "125" in model || "150" in model -> ZONTES_125
                else -> null
            }
        }
    }
}
