// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
// Ported from the ionutradu252/open-cfmoto fork.
package cx.exc.daash

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Start Google Maps turn-by-turn to a destination. With Android Auto projecting, the route appears
 * on the dash — no interaction with a touchless dash needed.
 *
 * Shared by the "Navigate to…" box and by the handlebar [ButtonAction.NAV_1]/`2`/`3` actions. The
 * handlebar case starts an Activity while the app is in the background, which Android blocks by
 * default since 10 — see [canLaunchFromBackground].
 *
 * Prefer the maps/dir HTTPS link first: [google.navigation] often parks the full route UI on AA only
 * ("showing on car display"). maps/dir keeps the phone Maps screen populated and still hands
 * guidance to Android Auto when Maps is the AA nav app.
 *
 * And it goes to the exact spot. [google.navigation] searches for "lat,lon" and may settle for the area's name: on 27 December
 * 2026 it went to the middle of the subdistrict, half a kilometre from the spot sent. It wasn't quicker either.
 */
object NavLauncher {

    private const val MAPS_PKG = "com.google.android.apps.maps"

    /**
     * Whether a nav action fired from the handlebars can actually start Maps. A foreground service
     * does NOT exempt us from the background-activity-launch block, so "Display over other apps"
     * (SYSTEM_ALERT_WINDOW) is a real requirement for the handlebar nav buttons. The in-app
     * "Navigate to…" box doesn't need it: we're on screen.
     */
    fun canLaunchFromBackground(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** @return true if we handed the destination to a nav app. */
    fun navigate(context: Context, destination: String, name: String, log: (String) -> Unit): Boolean {
        val dest = destination.trim()
        if (dest.isEmpty()) {
            log("[NAV] no destination saved for that button — set one in Button mapping")
            return false
        }
        if (!canLaunchFromBackground(context)) {
            log("[NAV] warning: \"Display over other apps\" is off — Android may block this launch")
        }
        if (isSpot(dest)) log("[NAV] to a spot ${away(context, dest)} from here")
        return startFirst(context, links(dest).map { Intent(Intent.ACTION_VIEW, Uri.parse(it)).setPackage(MAPS_PKG) }, name, log)
    }

    /**
     * The links to try for [dest], in order. A wrong place can leave a rider lost, so: a spot stays exactly that spot, and text is
     * what the rider wrote, never the name of something else that was found for it. The second link only shows the place.
     */
    internal fun links(dest: String): List<String> {
        val to = if (isSpot(dest)) dest else java.net.URLEncoder.encode(dest, "UTF-8").replace("+", "%20")
        return listOf(
            // Phone + AA: directions UI on the phone, navigate action also feeds Android Auto.
            "https://www.google.com/maps/dir/?api=1&destination=$to&travelmode=driving&dir_action=navigate",
            if (isSpot(dest)) "geo:$to?q=$to" else "geo:0,0?q=$to",
        )
    }

    /** "13.756331,100.501762", as [PickPlaceActivity] saves it. */
    internal fun isSpot(dest: String): Boolean = SPOT.matches(dest)

    /**
     * Google Maps on the phone, to search, choose and set off there. Without a word to search for: with Android Auto on,
     * Google Maps shows what any link finds on the bike, where nothing can be tapped, and leaves the phone as it is.
     */
    fun search(context: Context, log: (String) -> Unit): Boolean {
        // What the search bar of Google Maps' own widget opens: ready to type. Not documented, so it may be gone one day.
        val ready = Intent().setClassName(MAPS_PKG, "$MAPS_PKG.OpenSearchActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        for (intent in listOfNotNull(ready, context.packageManager.getLaunchIntentForPackage(MAPS_PKG))) try {
            context.startActivity(intent)
            NextTurn.name.forgetSent()
            PhoneBack.searching(context)
            log("[NAV] → Google Maps opened, to search there${if (intent === ready) "" else " (without its search open)"}")
            return true
        } catch (_: Exception) { /* try next */ }
        return false
    }

    /** Directions as Google Maps shows them before setting off ([RideAgain]). */
    fun open(context: Context, link: String, log: (String) -> Unit): Boolean =
        startFirst(context, listOf(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(MAPS_PKG), Intent(Intent.ACTION_VIEW, Uri.parse(link))), "", log)

    private val SPOT = Regex("-?\\d{1,2}\\.\\d+,-?\\d{1,3}\\.\\d+")

    /** How far, as the crow flies: tells in the log whether Google Maps goes to the same place, without saying where. */
    private fun away(context: Context, spot: String): String {
        val here = RideExtras.lastLocation(context, 60 * 60_000L) ?: return "?"
        val (lat, lon) = spot.split(",").map { it.toDouble() }
        return "${FloatArray(1).also { android.location.Location.distanceBetween(here.latitude, here.longitude, lat, lon, it) }[0].toInt()} m"
    }

    private const val END_MAX_MS = 2_500L
    private const val END_LOOK_MS = 100L
    /** Counts the destinations: one that still waits for the old route to end gives way to a newer one. */
    private val asked = java.util.concurrent.atomic.AtomicInteger()

    /**
     * The first of [intents] that opens. A route that is on is ended first: Google Maps would make the new place one more stop
     * on it, after asking on its own screen for ten seconds.
     */
    private fun startFirst(context: Context, intents: List<Intent>, name: String, log: (String) -> Unit): Boolean {
        val mine = asked.incrementAndGet()
        if (!canCancel()) return start(context, intents, name, log)
        log("[NAV] a route is on: ending it first")
        return end(mine, log) {
            if (!start(context, intents, name, log)) android.widget.Toast.makeText(context, R.string.main_no_google_maps, android.widget.Toast.LENGTH_SHORT).show()
        } || start(context, intents, name, log)
    }

    /** A route is on, and Android Auto is there to end it. Google Maps takes up an old route again by itself on connecting. */
    fun canCancel(): Boolean = NextTurn.guiding && AaVideoBridge.endRoute != null

    /** Ends the route without a new one. [done] hears whether it did; not called if another place is chosen meanwhile. */
    fun cancel(log: (String) -> Unit, done: (Boolean) -> Unit) {
        val mine = asked.incrementAndGet()      // also a place that still waits to be sent
        log("[NAV] the rider cancels the route")
        NextTurn.forgetName()
        if (!canCancel()) return done(!NextTurn.guiding)
        if (!end(mine, log, done)) done(false)
    }

    /** Asks for the end of the route and waits for it; [then] hears whether it came. False if it can't be asked. */
    private fun end(mine: Int, log: (String) -> Unit, then: (Boolean) -> Unit): Boolean {
        val end = AaVideoBridge.endRoute ?: return false
        try { end() } catch (e: Exception) { log("[NAV] can't end it: ${e.javaClass.simpleName}"); return false }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        var waited = 0L
        fun look() {
            if (asked.get() != mine) return log("[NAV] another place was chosen meanwhile")
            if (NextTurn.guiding && waited < END_MAX_MS) {
                waited += END_LOOK_MS
                main.postDelayed(::look, END_LOOK_MS)
                return
            }
            log(if (NextTurn.guiding) "[NAV] the route didn't end" else "[NAV] ended after $waited ms")
            then(!NextTurn.guiding)
        }
        main.postDelayed(::look, END_LOOK_MS)
        return true
    }

    private fun start(context: Context, intents: List<Intent>, name: String, log: (String) -> Unit): Boolean {
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                // The route is drawn by Android Auto: bring it back if our dashboard is covering it.
                // Without a name it is only shown, not started ([open]): the rider presses Start on Android Auto.
                if (name.isEmpty() && AaVideoBridge.aaSessionLive) PhoneBack.toDashView(context)
                else { Dashboard.stepAside(context); PhoneBack.sent(context) }
                NextTurn.sent(name)
                log("[NAV] → destination sent to Google Maps")
                return true
            } catch (_: Exception) { /* try next */ }
        }
        log("[NAV] navigation failed — is Google Maps installed?")
        return false
    }

    /** Send the user to the system page where "Display over other apps" can be granted. */
    fun overlayPermissionIntent(context: Context) =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
}
