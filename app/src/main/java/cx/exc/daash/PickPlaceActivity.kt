// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.material.button.MaterialButton
import java.util.Locale
import kotlin.concurrent.thread

/** Home, Work or another saved place: move the map until the pin is on it, and save. */
class PickPlaceActivity : AppCompatActivity() {
    private lateinit var map: GoogleMap
    private val slot by lazy { intent.getIntExtra(EXTRA_SLOT, 0) }
    private val name by lazy { intent.getStringExtra(EXTRA_NAME).orEmpty() }

    /** The rider has moved the map. */
    private var touched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BikeWifi.mapOpened(this)
        setScreen(R.layout.activity_pick_place, name, R.id.pick_remove)
        findViewById<MaterialButton>(R.id.pick_remove).apply {
            iconOnly(R.drawable.ic_trash_2, getString(R.string.dest_clear))
            visibility = if (SavedPlaces.isSet(this@PickPlaceActivity, slot)) View.VISIBLE else View.GONE
            setOnClickListener { save("") }
        }
        setUpSearch()
        findViewById<View>(R.id.pick_save).setOnClickListener {
            val at = map.cameraPosition.target
            RideExtras.lastLocation(this, 60 * 60_000L)?.let { h ->
                val m = FloatArray(1).also { android.location.Location.distanceBetween(h.latitude, h.longitude, at.latitude, at.longitude, it) }[0].toInt()
                LogBus.log("[places] saved a spot $m m from here")
            }
            save(String.format(Locale.US, "%.6f,%.6f", at.latitude, at.longitude))
        }
        // Google's own start is at 0°, 0°, off Africa: it would load that first. After a rotation it is there already.
        if (savedInstanceState == null) {
            val start = start()
            finding(start == null)
            val options = GoogleMapOptions().mapColorScheme(if (resources.getBoolean(R.bool.day)) MapColorScheme.LIGHT else MapColorScheme.DARK)
            if (start != null) options.camera(CameraPosition.fromLatLngZoom(start, STREET_ZOOM))
            supportFragmentManager.beginTransaction().add(R.id.pick_map, SupportMapFragment.newInstance(options)).commitNow()
        }
        (supportFragmentManager.findFragmentById(R.id.pick_map) as SupportMapFragment).getMapAsync { m ->
            map = m
            // After a rotation the map is still where it was.
            setUpMap(moved = savedInstanceState != null)
        }
    }

    /** The saved place, or where the phone last was; null for an address still to be looked up, or if neither is known. */
    private fun start(): LatLng? {
        val at = SavedPlaces.at(this, slot).split(",").mapNotNull { it.toDoubleOrNull() }
        if (at.size == 2) return LatLng(at[0], at[1])
        if (SavedPlaces.query(this, slot).isNotEmpty()) return null
        return RideExtras.lastLocation(this, LAST_SEEN_MS)?.let { LatLng(it.latitude, it.longitude) }
    }

    private fun finding(on: Boolean) { findViewById<View>(R.id.pick_finding).visibility = if (on) View.VISIBLE else View.GONE }

    @SuppressLint("MissingPermission")   // checked where it is used
    private fun setUpMap(moved: Boolean) {
        map.mapColorScheme = if (resources.getBoolean(R.bool.day)) MapColorScheme.LIGHT else MapColorScheme.DARK
        map.uiSettings.isMapToolbarEnabled = false
        map.uiSettings.isZoomControlsEnabled = true
        map.uiSettings.isRotateGesturesEnabled = false
        map.uiSettings.isTiltGesturesEnabled = false
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) map.isMyLocationEnabled = true
        map.setOnCameraMoveStartedListener { why ->
            if (why != GoogleMap.OnCameraMoveStartedListener.REASON_DEVELOPER_ANIMATION) touched = true
            render(moving = true)
        }
        map.setOnCameraIdleListener { render() }
        if (moved) return render()
        val at = SavedPlaces.at(this, slot).split(",").mapNotNull { it.toDoubleOrNull() }
        val typed = SavedPlaces.query(this, slot)
        when {
            at.size == 2 -> {}   // it opened there
            typed.isNotEmpty() -> find(typed)
            else -> showHere()
        }
        render()
    }

    /** Where the phone last was, at once, and then where it is, unless the map has been moved meanwhile. */
    private fun showHere() {
        RideExtras.lastLocation(this, LAST_SEEN_MS)?.let { show(LatLng(it.latitude, it.longitude)) }
        Places.locate(this) {
            if (isDestroyed) return@locate
            if (it != null && !touched) show(LatLng(it.latitude, it.longitude)) else finding(false)
        }
    }

    private fun show(at: LatLng) {
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(at, STREET_ZOOM))
        finding(false)
    }
    private fun closeEnough() = map.cameraPosition.zoom >= MIN_ZOOM

    private fun render(moving: Boolean = false) {
        val ready = closeEnough()
        findViewById<TextView>(R.id.pick_hint).setText(if (ready) R.string.pick_move else R.string.pick_zoom)
        findViewById<View>(R.id.pick_save).isEnabled = ready && !moving
    }

    // ── search

    private fun setUpSearch() {
        val text = findViewById<android.widget.EditText>(R.id.pick_text)
        val go = findViewById<View>(R.id.pick_go)
        go.isEnabled = !text.text.isNullOrBlank()
        text.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { go.isEnabled = !s.isNullOrBlank() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        go.setOnClickListener { search(text) }
        text.setOnEditorActionListener { _, _, _ -> search(text); true }
    }

    /** What Android's address service finds near the map first, and then anywhere. The rider sees the pin on it before saving. */
    private fun search(field: android.widget.EditText) {
        val text = field.text.toString().trim()
        if (text.isEmpty() || !::map.isInitialized) return
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
        val near = map.cameraPosition.target
        val asked = ++searches
        thread(name = "pick-search") {
            val coder = Geocoder(this, Locale.getDefault())
            fun look(where: () -> List<android.location.Address>?) =
                try { where()?.firstOrNull() } catch (e: Exception) { LogBus.log("[places] search: ${e.javaClass.simpleName}"); null }
            val (south, west, north, east) = around(near.latitude, near.longitude)
            @Suppress("DEPRECATION")
            val found = look { coder.getFromLocationName(text, 1, south, west, north, east) } ?: look { coder.getFromLocationName(text, 1) }
            LogBus.log("[places] search ${if (found == null) "found nothing" else "found a place"}")
            runOnUiThread {
                if (isDestroyed || asked != searches) return@runOnUiThread
                if (found == null) android.widget.Toast.makeText(this, R.string.pick_not_found, android.widget.Toast.LENGTH_LONG).show()
                else { touched = true; show(LatLng(found.latitude, found.longitude)) }
            }
        }
    }
    private var searches = 0

    /** An address typed before there was a map: it is shown where Android finds it. */
    private fun find(text: String) {
        thread(name = "pick-place") {
            val found = try { @Suppress("DEPRECATION") Geocoder(this).getFromLocationName(text, 1)?.firstOrNull() } catch (e: Exception) { LogBus.log("[places] ${e.message}"); null }
            runOnUiThread {
                when {
                    isDestroyed -> {}
                    touched -> finding(false)
                    found == null -> showHere()
                    else -> show(LatLng(found.latitude, found.longitude))
                }
            }
        }
    }

    private fun save(spot: String) {
        SavedPlaces.set(this, slot, if (spot.isEmpty()) "" else SavedPlaces.name(this, slot), spot, spot)
        setResult(RESULT_OK)
        finish()
    }

    override fun onDestroy() {
        BikeWifi.mapClosed(this)
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_SLOT = "slot"
        private const val EXTRA_NAME = "name"
        private const val STREET_ZOOM = 17f
        /** About 100 km around the map. */
        private const val NEAR_DEG = 1.0
        /** South, west, north, east; the address service refuses anything beyond the poles or the date line. */
        internal fun around(lat: Double, lon: Double) = listOf(
            (lat - NEAR_DEG).coerceIn(-90.0, 90.0), (lon - NEAR_DEG).coerceIn(-180.0, 180.0),
            (lat + NEAR_DEG).coerceIn(-90.0, 90.0), (lon + NEAR_DEG).coerceIn(-180.0, 180.0),
        )
        /** Good enough to open the map near the rider; the real position follows. */
        private const val LAST_SEEN_MS = 30 * 24 * 60 * 60_000L
        /** Farther out than this, the pin covers half a town. */
        private const val MIN_ZOOM = 14f

        /** It takes Google Play services. */
        fun available(ctx: Context) =
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx) == ConnectionResult.SUCCESS

        fun intent(ctx: Context, slot: Int, name: String): Intent =
            Intent(ctx, PickPlaceActivity::class.java).putExtra(EXTRA_SLOT, slot).putExtra(EXTRA_NAME, name)

        fun start(activity: Activity, slot: Int, name: String) = activity.startActivity(intent(activity, slot, name))
    }
}
