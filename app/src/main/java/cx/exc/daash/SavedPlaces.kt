// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
// Ported from the ionutradu252/open-cfmoto fork.
package cx.exc.daash

import android.content.Context

/**
 * Destinations you can start turn-by-turn to from a handlebar button, without touching the phone.
 * Three slots, each a name ("Home") and whatever Google Maps accepts as a query (an address, a
 * place name, or `lat,lng`). Mapped to a gesture via [ButtonAction.NAV_1]/`NAV_2`/`NAV_3`.
 */
object SavedPlaces {
    const val COUNT = 3
    private const val PREF = "saved_places"

    fun name(context: Context, slot: Int): String =
        prefs(context).getString("name$slot", "") ?: ""

    fun query(context: Context, slot: Int): String =
        prefs(context).getString("query$slot", "") ?: ""

    /** What to navigate to: the exact spot if it was picked on the map, or else the address as it was typed. */
    fun destination(context: Context, slot: Int): String = at(context, slot).ifBlank { query(context, slot) }

    /** "13.756331,100.501762" if it was picked on the map. */
    fun at(context: Context, slot: Int): String =
        prefs(context).getString("at$slot", "") ?: ""

    /** Without [at], the spot on the map stays only as long as the address is the same. */
    fun set(context: Context, slot: Int, name: String, query: String, at: String? = null) {
        val spot = at ?: if (query.trim() == query(context, slot)) at(context, slot) else ""
        prefs(context).edit()
            .putString("name$slot", name.trim())
            .putString("query$slot", query.trim())
            .putString("at$slot", spot)
            .apply()
    }

    fun isSet(context: Context, slot: Int): Boolean = query(context, slot).isNotBlank()

    /** How this slot reads in the action picker — its own name once there is one. */
    fun actionLabel(context: Context, slot: Int): String {
        if (!isSet(context, slot)) return "Navigate to saved place ${slot + 1} (not set yet)"
        val n = name(context, slot)
        return "Navigate: ${n.ifBlank { query(context, slot) }}"
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
