// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package daash.exc.cx

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Outside temperature and minutes to the rain, for the [Dashboard]: one Open-Meteo request (free, no account) every
 * 45 minutes while it is on the dash, for the phone's position rounded to about 1 km.
 */
object Weather {
    private const val EVERY_MS = 45 * 60_000L
    private const val RETRY_MS = 2 * 60_000L
    private const val GOOD_FOR_MS = 60 * 60_000L
    private const val RAIN_MM = 0.2          // per 15 min
    private const val RAIN_PROBABILITY = 60  // %

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "weather").apply { isDaemon = true } }
    @Volatile private var nextAt = 0L
    @Volatile private var checkedAt = 0L
    @Volatile private var tempC: Double? = null
    @Volatile private var rainAt = 0L

    private fun fresh() = System.currentTimeMillis() - checkedAt < GOOD_FOR_MS

    fun outsideC(): Double? = tempC?.takeIf { fresh() }

    /** 0 = now; null when no rain is expected in the next 3 hours, or when that isn't known. */
    fun minutesToRain(): Int? =
        if (rainAt == 0L || !fresh()) null else ((rainAt - System.currentTimeMillis()) / 60_000).toInt().coerceAtLeast(0)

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
                    "&minutely_15=precipitation&forecast_minutely_15=12" +
                    "&hourly=precipitation_probability&forecast_hours=3&current=temperature_2m&timezone=auto",
            ),
        )
        val now = System.currentTimeMillis()
        val slot = firstRainSlot(root)
        tempC = root.optJSONObject("current")?.optDouble("temperature_2m")?.takeIf { !it.isNaN() }
        rainAt = if (slot == null) 0L else now + slot * 15 * 60_000L
        checkedAt = now
        LogBus.log("[WEATHER] updated, rain in ${slot?.let { "${it * 15} min" } ?: "more than 3 h"}")
        return true
    }

    /** The first quarter of an hour with rain: by the amount, or else by a high probability in that hour. */
    internal fun firstRainSlot(root: JSONObject): Int? {
        val mm = root.optJSONObject("minutely_15")?.optJSONArray("precipitation")
        for (i in 0 until (mm?.length() ?: 0)) if (mm!!.optDouble(i, 0.0) >= RAIN_MM) return i
        val prob = root.optJSONObject("hourly")?.optJSONArray("precipitation_probability")
        for (h in 0 until (prob?.length() ?: 0)) if (prob!!.optInt(h, 0) >= RAIN_PROBABILITY) return h * 4
        return null
    }
}
