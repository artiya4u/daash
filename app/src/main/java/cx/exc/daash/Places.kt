// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat

/** The maps inside the app, which are free, and where the phone is. */
object Places {
    private const val FRESH_MS = 15_000L   // 400 m at 100 km/h
    private const val USABLE_MS = 2 * 60_000L
    private const val WAIT_MS = 4_000L
    private const val GIVE_UP_MS = 20_000L
    private const val GOOD_M = 500f

    /** Whether this build has a key for Google's maps. */
    fun hasKey(ctx: Context): Boolean = key(ctx).isNotEmpty()

    /**
     * Where the phone is now: its last position if it is fresh, or else a new one. If that takes more than [WAIT_MS], one
     * from the last minutes will do. Null if it can't tell. On the main thread.
     */
    @SuppressLint("MissingPermission")   // checked on the first line
    fun locate(ctx: Context, done: (Location?) -> Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return done(null)
        RideExtras.lastLocation(ctx, FRESH_MS)?.let { return done(it) }
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return done(null)
        val timer = Handler(Looper.getMainLooper())
        val asking = CancellationSignal()
        var answered = false
        fun answer(l: Location?) {
            if (answered) return
            answered = true
            timer.removeCallbacksAndMessages(null)
            asking.cancel()
            done(l)
        }
        // All of them at once: which one is quick depends on the phone, and on being indoors.
        for (provider in listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) try {
            if (lm.isProviderEnabled(provider)) LocationManagerCompat.getCurrentLocation(lm, provider, asking, ContextCompat.getMainExecutor(ctx)) {
                if (it != null && it.accuracy < GOOD_M) answer(it)
            }
        } catch (_: Exception) {}
        timer.postDelayed({ RideExtras.lastLocation(ctx, USABLE_MS)?.let { answer(it) } }, WAIT_MS)
        timer.postDelayed({ answer(null) }, GIVE_UP_MS)
    }

    private fun key(ctx: Context): String = try {
        ctx.packageManager.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA).metaData?.getString("com.google.android.geo.API_KEY").orEmpty()
    } catch (_: Exception) { "" }
}
