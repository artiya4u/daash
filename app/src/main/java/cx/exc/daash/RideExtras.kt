// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.core.content.ContextCompat
import java.util.Locale

/** On/off switches for the v1.2 ride extras (Setup → Ride extras). */
object RideExtras {
    private const val PREFS = "ride_extras"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun parking(ctx: Context) = prefs(ctx).getBoolean("parking", true)
    fun setParking(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("parking", on).apply()
        if (!on) Parking.clear(ctx)
    }

    /** Called by RideSession.sync when projection to the dash starts / ends. */
    fun onSession(ctx: Context, active: Boolean) {
        val app = ctx.applicationContext
        if (active) {
            Parking.clear(app)
        } else if (parking(app)) {
            Parking.saveNow(app)
        }
    }

    internal fun lastLocation(ctx: Context, maxAgeMs: Long): Location? {
        val now = System.currentTimeMillis()
        val candidates = ArrayList<Location>()
        TripRecorder.lastSeen?.let { candidates += it }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm != null) {
                for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused")) {
                    try { lm.getLastKnownLocation(p)?.let { candidates += it } } catch (_: Exception) {}
                }
            }
        }
        // Newest first (where the phone is *now*), then the most accurate among fixes ~equally recent.
        return candidates.filter { now - it.time <= maxAgeMs }
            .sortedWith(compareByDescending<Location> { it.time / 15_000 }.thenBy { if (it.hasAccuracy()) it.accuracy else 999f })
            .firstOrNull()
    }
}

/**
 * "Where did I park?": the bike's position when projection to the dash ended. Shown on the Ride tab,
 * with walking directions.
 */
object Parking {
    private const val PREFS = "parking"
    private const val MAX_FIX_AGE_MS = 3 * 60_000L

    data class Spot(val lat: Double, val lon: Double, val accuracyM: Int, val time: Long)

    fun get(ctx: Context): Spot? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.contains("lat")) return null
        return Spot(
            java.lang.Double.longBitsToDouble(p.getLong("lat", 0)),
            java.lang.Double.longBitsToDouble(p.getLong("lon", 0)),
            p.getInt("acc", 0),
            p.getLong("t", 0),
        )
    }

    fun saveNow(ctx: Context) {
        val loc = RideExtras.lastLocation(ctx, MAX_FIX_AGE_MS)
        if (loc == null) {
            LogBus.log("[PARK] no recent GPS fix — parking spot not saved")
            return
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("lat", java.lang.Double.doubleToRawLongBits(loc.latitude))
            .putLong("lon", java.lang.Double.doubleToRawLongBits(loc.longitude))
            .putInt("acc", if (loc.hasAccuracy()) loc.accuracy.toInt() else 0)
            .putLong("t", System.currentTimeMillis())
            .apply()
        LogBus.log("[PARK] saved (±${if (loc.hasAccuracy()) loc.accuracy.toInt() else -1} m)")
    }

    fun clear(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.contains("lat")) return
        p.edit().clear().apply()
    }

    /** Distance in metres from where the phone is now, or null when we don't know where it is. */
    fun distanceFromHere(ctx: Context, spot: Spot): Int? {
        val here = RideExtras.lastLocation(ctx, 10 * 60_000L) ?: return null
        val out = FloatArray(1)
        Location.distanceBetween(here.latitude, here.longitude, spot.lat, spot.lon, out)
        return out[0].toInt()
    }

    fun distanceText(meters: Int): String =
        if (meters < 1000) "$meters m" else String.format(Locale.getDefault(), "%.1f km", meters / 1000.0)

    /** Google Maps (or any maps app) walking directions to the bike. */
    fun walkIntent(spot: Spot): Intent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${spot.lat},${spot.lon}&travelmode=walking"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
