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
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/**
 * Google's place suggestions and petrol stations, with the same key as the map of saved rides (Places API (New)).
 *
 * It asks only for the cheapest fields: names, addresses and positions. Opening hours and prices cost several times
 * more, so Google Maps shows those once a station is chosen. Call it from a background thread.
 */
object Places {
    /** [meters] is as the crow flies from here, if known. */
    data class Place(val id: String, val name: String, val detail: String, val meters: Int? = null, val lat: Double? = null, val lon: Double? = null) {
        /** What Google Maps is asked for; [id] says which one it is. */
        val query get() = listOf(name, detail).filter { it.isNotBlank() }.joinToString(", ")
    }

    const val MIN_LETTERS = 3
    private const val URL = "https://places.googleapis.com/v1/places"
    private const val STATIONS = 10
    private const val STATIONS_WITHIN_M = 30_000.0
    private const val BIAS_M = 50_000.0
    private const val FRESH_MS = 2 * 60_000L

    /** False in a build without a key: then there are no suggestions, and searching goes straight to Google Maps. */
    fun available(ctx: Context): Boolean = key(ctx).isNotEmpty()

    fun suggest(ctx: Context, text: String, near: Location?): List<Place> {
        val body = JSONObject().put("input", text).put("languageCode", Locale.getDefault().language)
        if (near != null) body.put("locationBias", circle(near, BIAS_M)).put("origin", point(near))
        return parseSuggestions(post(ctx, "autocomplete", "suggestions.placePrediction(placeId,structuredFormat,distanceMeters)", body))
    }

    fun petrol(ctx: Context, near: Location): List<Place> {
        val body = JSONObject().put("includedPrimaryTypes", JSONArray().put("gas_station")).put("maxResultCount", STATIONS)
            .put("rankPreference", "DISTANCE").put("languageCode", Locale.getDefault().language).put("locationRestriction", circle(near, STATIONS_WITHIN_M))
        return parseStations(post(ctx, "searchNearby", "places(id,displayName,shortFormattedAddress,location,businessStatus)", body)) { lat, lon ->
            FloatArray(1).also { Location.distanceBetween(near.latitude, near.longitude, lat, lon, it) }[0].toInt()
        }
    }

    /** Where a suggestion is: latitude and longitude. */
    fun position(ctx: Context, id: String): Pair<Double, Double> =
        JSONObject(again { AppHttp.getText("$URL/${AppHttp.encode(id)}", headers = headers(ctx, "location")) }).getJSONObject("location")
            .let { it.optDouble("latitude", 0.0) to it.optDouble("longitude", 0.0) }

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

    internal fun parseStations(json: String, distance: (Double, Double) -> Int): List<Place> = JSONObject(json).optJSONArray("places").objects().mapNotNull { p ->
        val at = p.optJSONObject("location") ?: return@mapNotNull null
        val name = p.optJSONObject("displayName")?.optString("text").orEmpty()
        if (name.isEmpty() || p.optString("businessStatus").startsWith("CLOSED")) return@mapNotNull null
        val lat = at.optDouble("latitude", 0.0)
        val lon = at.optDouble("longitude", 0.0)   // left out by Google when it is exactly 0
        Place(p.optString("id"), name, p.optString("shortFormattedAddress"), distance(lat, lon), lat, lon)
    }.sortedBy { it.meters }

    /** Where the phone is now: its last position if it is fresh, or else a new one, which can take a few seconds. Null if it can't tell. */
    @SuppressLint("MissingPermission")   // checked on the first line
    fun locate(ctx: Context, done: (Location?) -> Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return done(null)
        RideExtras.lastLocation(ctx, FRESH_MS)?.let { return done(it) }
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return done(null)
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { try { lm.isProviderEnabled(it) } catch (_: Exception) { false } } ?: return done(null)
        try {
            LocationManagerCompat.getCurrentLocation(lm, provider, null as CancellationSignal?, ContextCompat.getMainExecutor(ctx)) { done(it) }
        } catch (_: Exception) { done(null) }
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
