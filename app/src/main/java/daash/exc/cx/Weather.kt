// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package daash.exc.cx

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Outside temperature for the [Dashboard]: one Open-Meteo request (free, no account) every 45 minutes while it is on
 * the dash, for the phone's position rounded to about 1 km.
 */
object Weather {
    private const val EVERY_MS = 45 * 60_000L
    private const val RETRY_MS = 2 * 60_000L
    private const val GOOD_FOR_MS = 60 * 60_000L

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "weather").apply { isDaemon = true } }
    @Volatile private var nextAt = 0L
    @Volatile private var checkedAt = 0L
    @Volatile private var tempC: Double? = null

    private fun fresh() = System.currentTimeMillis() - checkedAt < GOOD_FOR_MS

    fun outsideC(): Double? = tempC?.takeIf { fresh() }

    /** Called with every reading of the dashboard; asks only when it is time. */
    fun keepFresh(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now < nextAt) return
        nextAt = now + RETRY_MS   // also when it fails, or the position isn't known yet
        val app = ctx.applicationContext
        io.execute {
            try {
                if (check(app)) nextAt = System.currentTimeMillis() + EVERY_MS
            } catch (e: Exception) {
                LogBus.log("[WEATHER] check failed: ${e.message}")
            }
        }
    }

    private fun check(ctx: Context): Boolean {
        val loc = RideExtras.lastLocation(ctx, 30 * 60_000L) ?: return false
        val lat = String.format(Locale.ROOT, "%.2f", loc.latitude)
        val lon = String.format(Locale.ROOT, "%.2f", loc.longitude)
        val root = JSONObject(
            AppHttp.getText(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m",
            ),
        )
        tempC = root.optJSONObject("current")?.optDouble("temperature_2m")?.takeIf { !it.isNaN() }
        checkedAt = System.currentTimeMillis()
        return true
    }
}
