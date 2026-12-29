// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context

/**
 * The next turn of Android Auto's route, from its navigation-status channel
 * ([cx.exc.daash.aa.AapControlNav]), for the [Dashboard].
 */
object NextTurn {
    /** The order is the one the dash designs use ("turn", docs/design/dashes): add new ones at the end. */
    enum class Kind { NONE, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, UTURN, ROUNDABOUT, DESTINATION, UTURN_RIGHT }

    // Name kept from when this drove the watch's vibrations, so the rider's choice survives the update.
    private const val PREFS = "turn_haptics"
    private const val KEY_ON = "on"
    private const val KEY_PLACE = "place"
    private const val KEY_SINCE = "place_since"

    /** Read by ServiceDiscoveryResponse: the nav channel is only advertised when this is on. */
    @Volatile var enabled = false
        private set

    private var kind = Kind.NONE
    private var exit = 0
    private var road = ""
    private var distance = -1

    /** How much Android Auto has said about the route: tells "nothing new" from "nothing comes". */
    @Volatile internal var heard = 0
        private set

    private var app: Context? = null

    /** A route is being guided right now. */
    @Volatile internal var guiding = false
        private set

    /** The place as the rider calls it, for when Google Maps doesn't tell ([goingTo]). */
    internal val name = RouteName { System.currentTimeMillis() }
    private fun saveName() {
        val (place, since) = name.saved()
        app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString(KEY_PLACE, place)?.putLong(KEY_SINCE, since)?.apply()
    }
    internal fun sent(place: String) {
        if (AaVideoBridge.endRoute == null) { name.sentAlone(place); saveName() } else name.sent(place, guiding)
    }
    internal fun forgetName() { name.forget(); saveName() }

    fun load(ctx: Context) {
        if (app == null) ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).let { name.restore(it.getString(KEY_PLACE, "").orEmpty(), it.getLong(KEY_SINCE, 0L)) }
        app = ctx.applicationContext
        // On unless the rider turned it off: the designs show the turn, and it tells the dashboard when to come back (Dashboard.stepAside).
        enabled = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)
        if (enabled) LogBus.log("[NAV] next turn ON: advertising the navigation-status service")
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        load(ctx)
    }

    /** Null when not navigating, or when this option is off. */
    @Synchronized
    fun meters(): Int? = distance.takeIf { kind != Kind.NONE && it >= 0 }

    /** Which turn it is, for the arrow. */
    @Synchronized
    fun kind(): Kind? = kind.takeIf { meters() != null }

    /** Which exit of a roundabout, once Google Maps says it. */
    @Synchronized
    fun exit(): Int? = exit.takeIf { kind == Kind.ROUNDABOUT && it > 0 && meters() != null }

    /** The road it goes into, if Google Maps says it; cut to what fits. */
    @Synchronized
    fun road(): String? = road.trim().takeIf { it.isNotEmpty() && meters() != null }?.let { if (it.length > 28) it.take(27).trimEnd() + "…" else it }

    @Synchronized
    fun onNavActive(active: Boolean) {
        heard++
        LogBus.log("[NAV] guidance ${if (active) "active" else "stopped"}")
        if (!active) { clear(); name.stopped(); Dashboard.onGuidanceStopped(); PhoneBack.onGuidanceStopped() } else {
            guiding = true
            val was = name.saved()
            name.active()
            if (name.saved() != was) saveName()
            app?.let { Dashboard.onGuidance(it) }
            PhoneBack.onGuidance()
        }
    }

    /** Where the route goes, in Google Maps' words: another one means that the new route is on. Never logged. */
    @Synchronized
    fun onDestination(where: String, last: String = where) {
        if (where.isBlank()) return     // while another way is worked out; the end of the route clears it
        if (last.trim() != goingTo) goingToName = ""
        goingTo = last.trim()
        val was = destination
        destination = where
        if (was == null) LogBus.log("[NAV] Google Maps ${if (goingTo.isEmpty()) "doesn't say" else "says"} where the route goes")
        if (was == null || where.isEmpty() || where == was) return
        LogBus.log("[NAV] the route goes somewhere else now")
        app?.let { Dashboard.onGuidance(it) }
        PhoneBack.onGuidance()
    }
    private var destination: String? = null

    /** The last place of the route as Google Maps calls it, for the rider to see; "" if it doesn't say. */
    @Volatile var goingTo = ""
        private set
    /** Its name, once the last step tells it: a place with only a location code for an address has none until then. */
    @Volatile var goingToName = ""
        private set

    @Synchronized
    fun onDestinationNamed(texts: List<String>) {
        val found = PlaceText.name(texts, goingTo)
        if (found == goingToName) return
        if (goingToName.isEmpty()) LogBus.log("[NAV] Google Maps names the place${if (toGo >= 0) ", $toGo m before it" else ""}")
        if (found.isNotEmpty()) goingToName = found
    }
    /** Metres left to there, -1 while not known. */
    @Volatile var toGo = -1
        private set

    /** The first word on how long the route is, for the log: against [NavLauncher]'s "from here". */
    @Synchronized
    fun onToGo(meters: Int, places: Int) {
        toGo = meters
        if (toldLength) return
        toldLength = true
        LogBus.log("[NAV] the route is $meters m long, with $places place(s) on it")
    }
    private var toldLength = false

    @Synchronized
    fun onManeuver(k: Kind, exitNumber: Int, roadName: String) {
        heard++
        if (k == kind && exitNumber == exit && roadName == road) return
        LogBus.log("[NAV] next turn: ${k.name}${if (exitNumber > 0) " exit $exitNumber" else ""}${if (roadName != road) ", another road" else ""}")
        kind = k
        exit = exitNumber
        road = roadName
    }

    @Synchronized
    fun onDistance(meters: Int) {
        heard++
        if (meters >= 0) distance = meters
    }

    /** AA session ended (or nav channel reopened): forget any manoeuvre left over from before. */
    @Synchronized
    fun clear() {
        guiding = false
        destination = null
        goingTo = ""
        goingToName = ""
        toGo = -1
        toldLength = false
        kind = Kind.NONE
        exit = 0
        road = ""
        distance = -1
    }
}
