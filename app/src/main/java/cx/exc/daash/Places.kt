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
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/**
 * Google's place suggestions, with the same key as the map of saved rides (Places API (New)).
 *
 * It asks only for the cheapest fields: names, addresses and distances. Call it from a background thread.
 */
object Places {
    /** [meters] is as the crow flies from here, if known. */
    data class Place(val id: String, val name: String, val detail: String, val meters: Int? = null, val lat: Double? = null, val lon: Double? = null) {
        /** What Google Maps is asked for; [id] says which one it is. */
        val query get() = listOf(name, detail).filter { it.isNotBlank() }.joinToString(", ")
    }

    const val MIN_LETTERS = 3
    private const val URL = "https://places.googleapis.com/v1/places"
    private const val BIAS_M = 50_000.0
    private const val FRESH_MS = 15_000L   // 400 m at 100 km/h
    private const val USABLE_MS = 2 * 60_000L
    private const val WAIT_MS = 4_000L
    private const val GIVE_UP_MS = 20_000L
    private const val GOOD_M = 500f

    /** False in the published app, and in a build without a key: then there are no suggestions, and searching goes straight to Google Maps. */
    fun available(ctx: Context): Boolean = BuildConfig.PLACES && hasKey(ctx)

    /** For Google's maps too. The published app's is for those only: anyone can read it there, and use it at our cost. */
    fun hasKey(ctx: Context): Boolean = key(ctx).isNotEmpty()

    // Google's terms let an app store place ids, but not names and addresses: these stay in memory, for a short while.
    private val suggested = Recent<String, List<Place>>(100, 60 * 60_000L, SystemClock::elapsedRealtime)
    /** The same words, however they are typed, from about the same place (1 km). */
    internal fun askedAs(text: String, lat: Double?, lon: Double?): String =
        text.trim().lowercase().replace(Regex("\\s+"), " ") + "|" + Locale.getDefault().language +
            if (lat == null || lon == null) "" else String.format(Locale.US, "|%.2f,%.2f", lat, lon)

    /** The answer to [text] if it was asked a short while ago. */
    fun known(text: String, near: Location?): List<Place>? = suggested[askedAs(text, near?.latitude, near?.longitude)]

    fun suggest(ctx: Context, text: String, near: Location?): List<Place> {
        known(text, near)?.let { return it }
        val body = JSONObject().put("input", text).put("languageCode", Locale.getDefault().language)
        if (near != null) body.put("locationBias", circle(near, BIAS_M)).put("origin", point(near))
        val found = parseSuggestions(post(ctx, "autocomplete", "suggestions.placePrediction(placeId,structuredFormat,distanceMeters)", body))
        suggested[askedAs(text, near?.latitude, near?.longitude)] = found
        return found
    }

    /**
     * Google Cloud has a daily limit set for this key, so it stays free. Google refuses some calls long before a
     * limit this small is reached (1 in 8, seen on 25 December 2026), and the same call a moment later is fine.
     */
    internal fun <T> again(waitMs: Long = 250, call: () -> T): T {
        for (i in 1..3) try { return call() } catch (e: AppHttp.HttpError) {
            if (!e.busy) throw e
            Thread.sleep(waitMs * i)
        }
        return call()
    }

    /** Refused even then: the limit really is used up, and it starts again tomorrow. */
    fun usedUp(e: Exception): Boolean = e is AppHttp.HttpError && e.code == 429

    internal fun parseSuggestions(json: String): List<Place> = JSONObject(json).optJSONArray("suggestions").objects().mapNotNull { s ->
        val p = s.optJSONObject("placePrediction") ?: return@mapNotNull null
        val f = p.optJSONObject("structuredFormat") ?: return@mapNotNull null
        val name = f.optJSONObject("mainText")?.optString("text").orEmpty()
        if (name.isEmpty()) return@mapNotNull null
        Place(p.optString("placeId"), name, f.optJSONObject("secondaryText")?.optString("text").orEmpty(), if (p.has("distanceMeters")) p.getInt("distanceMeters") else null)
    }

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

    /** Rounded to about 100 m: enough to search around, and no more than that leaves the phone. */
    private fun point(l: Location) = JSONObject().put("latitude", round(l.latitude)).put("longitude", round(l.longitude))
    internal fun round(v: Double) = Math.round(v * 1000) / 1000.0
    private fun circle(l: Location, radius: Double) = JSONObject().put("circle", JSONObject().put("center", point(l)).put("radius", radius))
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun post(ctx: Context, method: String, fields: String, body: JSONObject): String = again { AppHttp.postJson("$URL:$method", body.toString(), headers(ctx, fields)) }

    /** The key only works for this app: the last two say which one is asking. */
    private fun headers(ctx: Context, fields: String) =
        mapOf("X-Goog-Api-Key" to key(ctx), "X-Goog-FieldMask" to fields, "X-Android-Package" to ctx.packageName, "X-Android-Cert" to certificate(ctx))

    private fun key(ctx: Context): String = try {
        ctx.packageManager.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA).metaData?.getString("com.google.android.geo.API_KEY").orEmpty()
    } catch (_: Exception) { "" }

    private fun certificate(ctx: Context): String = try {
        val signer = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners[0]
        MessageDigest.getInstance("SHA-1").digest(signer.toByteArray()).joinToString("") { "%02X".format(it) }
    } catch (_: Exception) { "" }
}
