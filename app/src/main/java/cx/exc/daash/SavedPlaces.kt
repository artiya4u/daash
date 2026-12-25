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
    private val LANGUAGES = listOf("en", "es", "ca", "it", "th")

    fun name(context: Context, slot: Int): String =
        prefs(context).getString("name$slot", "") ?: ""

    /** What to call it: the rider's own name for it, or else [usual]. */
    fun label(context: Context, slot: Int): String = ownName(context, slot).ifEmpty { usual(context, slot) }

    /** Home, Work or just a place, in the language the app is in now. */
    fun usual(context: Context, slot: Int): String = context.getString(usualRes(slot))
    private fun usualRes(slot: Int) = when (slot) { 0 -> R.string.dest_home; 1 -> R.string.dest_work; else -> R.string.pick_place }

    /** Empty if the rider hasn't named it. Older versions saved the word "Home" itself, in the language of that moment. */
    fun ownName(context: Context, slot: Int): String =
        name(context, slot).takeUnless { n -> LANGUAGES.any { n.equals(context.inLanguage(it).getString(usualRes(slot)), ignoreCase = true) } }.orEmpty()

    private fun Context.inLanguage(tag: String) =
        createConfigurationContext(android.content.res.Configuration().apply { setLocale(java.util.Locale.forLanguageTag(tag)) })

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
        if (!isSet(context, slot)) return str(R.string.act_place_unset, slot + 1)
        return str(R.string.act_place_named, label(context, slot))
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
