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
    fun navigate(context: Context, destination: String, log: (String) -> Unit): Boolean {
        val dest = destination.trim()
        if (dest.isEmpty()) {
            log("[NAV] no destination saved for that button — set one in Button mapping")
            return false
        }
        if (!canLaunchFromBackground(context)) {
            log("[NAV] warning: \"Display over other apps\" is off — Android may block this launch")
        }
        // A spot goes as "lat,lon" with a plain comma, as Google describes it.
        val spot = SPOT.matches(dest)
        val enc = if (spot) dest.replace(" ", "") else Uri.encode(dest)
        if (spot) log("[NAV] to a spot ${away(context, enc)} from here")
        val intents = listOf(
            // Phone + AA: directions UI on the phone, navigate action also feeds Android Auto.
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://www.google.com/maps/dir/?api=1&destination=$enc" +
                        "&travelmode=driving&dir_action=navigate",
                ),
            ).setPackage(MAPS_PKG),
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$enc&mode=d"))
                .setPackage(MAPS_PKG),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$enc")).setPackage(MAPS_PKG),
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$enc")),
        )
        return startFirst(context, intents, log)
    }

    /**
     * Navigate to lat/lng. Query is bare "lat,lon" (Maps ignores "lat,lon (Label)" and opens empty).
     * Label is only used in the geo: fallback as the pin title.
     */
    fun navigateLatLon(
        context: Context,
        lat: Double,
        lon: Double,
        label: String? = null,
        log: (String) -> Unit,
    ): Boolean {
        val coord = String.format(java.util.Locale.US, "%.6f,%.6f", lat, lon)
        val pin = if (!label.isNullOrBlank()) {
            Uri.encode("$coord (${label.trim()})")
        } else {
            Uri.encode(coord)
        }
        val intents = listOf(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://www.google.com/maps/dir/?api=1&destination=$coord" +
                        "&travelmode=driving&dir_action=navigate",
                ),
            ).setPackage(MAPS_PKG),
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$coord&mode=d"))
                .setPackage(MAPS_PKG),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:$coord?q=$pin")).setPackage(MAPS_PKG),
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$coord")),
        )
        return startFirst(context, intents, log)
    }

    /** What Google Maps finds for [text], to choose from there. No directions yet, so the dash stays as it is. */
    fun search(context: Context, text: String, log: (String) -> Unit): Boolean {
        val link = Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(text.trim())}")
        for (intent in listOf(Intent(Intent.ACTION_VIEW, link).setPackage(MAPS_PKG), Intent(Intent.ACTION_VIEW, link))) try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            log("[NAV] → search opened in Google Maps")
            return true
        } catch (_: Exception) { /* try next */ }
        return false
    }

    /** Directions as Google Maps shows them before setting off ([RideAgain]). */
    fun open(context: Context, link: String, log: (String) -> Unit): Boolean =
        startFirst(context, listOf(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(MAPS_PKG), Intent(Intent.ACTION_VIEW, Uri.parse(link))), log)

    private val SPOT = Regex("-?\\d{1,2}(\\.\\d+)?\\s*,\\s*-?\\d{1,3}(\\.\\d+)?")

    /** How far, as the crow flies: tells in the log whether Google Maps goes to the same place, without saying where. */
    private fun away(context: Context, spot: String): String {
        val here = RideExtras.lastLocation(context, 60 * 60_000L) ?: return "?"
        val (lat, lon) = spot.split(",").map { it.toDouble() }
        return "${FloatArray(1).also { android.location.Location.distanceBetween(here.latitude, here.longitude, lat, lon, it) }[0].toInt()} m"
    }

    private const val END_MAX_MS = 2_500L
    private const val END_LOOK_MS = 100L

    /**
     * The first of [intents] that opens. A route that is on is ended first: Google Maps would make the new place one more stop
     * on it, after asking on its own screen for ten seconds.
     */
    private fun startFirst(context: Context, intents: List<Intent>, log: (String) -> Unit): Boolean {
        val end = AaVideoBridge.endRoute
        if (!NextTurn.guiding || end == null) return start(context, intents, log)
        log("[NAV] a route is on: ending it first")
        try { end() } catch (e: Exception) { log("[NAV] can't end it: ${e.javaClass.simpleName}"); return start(context, intents, log) }
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        var waited = 0L
        fun look() {
            if (NextTurn.guiding && waited < END_MAX_MS) {
                waited += END_LOOK_MS
                main.postDelayed(::look, END_LOOK_MS)
                return
            }
            log(if (NextTurn.guiding) "[NAV] the route didn't end" else "[NAV] ended after $waited ms")
            if (!start(context, intents, log)) android.widget.Toast.makeText(context, R.string.main_no_google_maps, android.widget.Toast.LENGTH_SHORT).show()
        }
        main.postDelayed(::look, END_LOOK_MS)
        return true
    }

    private fun start(context: Context, intents: List<Intent>, log: (String) -> Unit): Boolean {
        // This one guides at once, without the page about the route first. It leaves the phone's own screen nearly empty ("showing
        // on car display"), which doesn't matter when the app comes back over it.
        val direct = intents.filter { it.data?.scheme == "google.navigation" && it.`package` != null }
        val order = if (PhoneBack.willReturn(context) && PhoneBack.allowed(context)) direct + (intents - direct.toSet()) else intents
        for (intent in order) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                // The route is drawn by Android Auto: bring it back if our dashboard is covering it.
                Dashboard.stepAside(context)
                PhoneBack.sent(context)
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
