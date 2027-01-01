// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context

/**
 * How far a bike's speed and rev gauges go: a little over the top speed its own speedometer shows, and over the
 * revs of its peak power, so the whole gauge is used and never runs out. The rider can set others for each bike
 * (Bikes ▸ its dots ▸ Speed and rev gauges).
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

    /** Has gears, and a dash whose readings [BikeCluster] knows: the previews show one. On a ride the bike itself decides. */
    val givesGear: Boolean get() = this == ZONTES_703F || this == ZONTES_703T || this == ZONTES_703RR

    companion object {
        private const val PREFS = "bike_scale"
        val SPEEDS = 60..400
        val REVS = 3_000..20_000

        /** Top speed and top revs of the gauges, for the bike in use: the rider's own, else its model's. */
        fun of(ctx: Context): Pair<Int, Int> = try {
            BikeMemory.selected(ctx)?.let { bike ->
                val model = modelOf(ctx, bike)
                (ownSpeed(ctx, bike.raw) ?: model.speedMax) to (ownRevs(ctx, bike.raw) ?: model.rpmMax)
            }
        } catch (_: Exception) { null } ?: (OTHER.speedMax to OTHER.rpmMax)

        /** Whether the bike in use is one that [givesGear]. */
        fun givesGear(ctx: Context): Boolean = try { BikeMemory.selected(ctx)?.let { modelOf(ctx, it).givesGear } == true } catch (_: Exception) { false }

        /** The model the rider picked, else what its name says, else what its dash is known as. */
        fun modelOf(ctx: Context, bike: SavedBike): BikeScale =
            of(BikePicker.modelFor(ctx, bike.raw)?.label, bike.name, KnownDashes.nameOf(bike.qr?.modelId))

        private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private fun own(ctx: Context, key: String, raw: String, range: IntRange) =
            prefs(ctx).getInt(key + BikeScope.idFor(raw), 0).takeIf { it in range }

        /** What the rider set for this bike; null while it follows the model. */
        fun ownSpeed(ctx: Context, raw: String): Int? = own(ctx, "speed#", raw, SPEEDS)
        fun ownRevs(ctx: Context, raw: String): Int? = own(ctx, "revs#", raw, REVS)

        /** Null goes back to the model's. */
        fun setOwn(ctx: Context, raw: String, speed: Int?, revs: Int?) {
            val id = BikeScope.idFor(raw)
            prefs(ctx).edit().apply {
                if (speed == null) remove("speed#$id") else putInt("speed#$id", speed)
                if (revs == null) remove("revs#$id") else putInt("revs#$id", revs)
            }.apply()
        }

        /** What was typed: a number in [range], null when empty (automatic), or a failure. */
        internal fun typed(text: String, range: IntRange): Result<Int?> {
            val t = text.trim()
            if (t.isEmpty()) return Result.success(null)
            return t.toIntOrNull()?.takeIf { it in range }?.let { Result.success(it) } ?: Result.failure(IllegalArgumentException(t))
        }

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
