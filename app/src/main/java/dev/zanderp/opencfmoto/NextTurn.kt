// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.content.Context

/**
 * The next turn of Android Auto's route, from its navigation-status channel
 * ([dev.zanderp.opencfmoto.aa.AapControlNav]), for the [Dashboard].
 */
object NextTurn {
    enum class Kind { NONE, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, UTURN, ROUNDABOUT, DESTINATION }

    // Name kept from when this drove the watch's vibrations, so the rider's choice survives the update.
    private const val PREFS = "turn_haptics"
    private const val KEY_ON = "on"

    /** Read by ServiceDiscoveryResponse: the nav channel is only advertised when this is on. */
    @Volatile var enabled = false
        private set

    private var kind = Kind.NONE
    private var exit = 0
    private var road = ""
    private var distance = -1

    fun load(ctx: Context) {
        enabled = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)
        if (enabled) LogBus.log("[NAV] next turn ON: advertising the navigation-status service")
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        load(ctx)
    }

    /** Null when not navigating, or when this option is off. */
    @Synchronized
    fun meters(): Int? = distance.takeIf { kind != Kind.NONE && it >= 0 }

    @Synchronized
    fun onNavActive(active: Boolean) {
        LogBus.log("[NAV] guidance ${if (active) "active" else "stopped"}")
        if (!active) clear()
    }

    @Synchronized
    fun onManeuver(k: Kind, exitNumber: Int, roadName: String) {
        if (k == kind && exitNumber == exit && roadName == road) return
        LogBus.log("[NAV] next: ${k.name}${if (exitNumber > 0) " exit $exitNumber" else ""} ${roadName.take(40)}")
        kind = k
        exit = exitNumber
        road = roadName
    }

    @Synchronized
    fun onDistance(meters: Int) {
        if (meters >= 0) distance = meters
    }

    /** AA session ended (or nav channel reopened): forget any manoeuvre left over from before. */
    @Synchronized
    fun clear() {
        kind = Kind.NONE
        exit = 0
        road = ""
        distance = -1
    }
}
