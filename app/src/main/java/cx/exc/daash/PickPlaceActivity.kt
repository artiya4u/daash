// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.SupportMapFragment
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

    /** How the spot under the pin is called; null until it is known. */
    private var address: String? = null
    /** The rider has moved the map. */
    private var touched = false
    /** Only the last thing looked up may change the screen. */
    private var asked = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_pick_place, name, R.id.pick_remove)
        findViewById<MaterialButton>(R.id.pick_remove).apply {
            iconOnly(R.drawable.ic_trash_2, getString(R.string.dest_clear))
            visibility = if (SavedPlaces.isSet(this@PickPlaceActivity, slot)) View.VISIBLE else View.GONE
            setOnClickListener { save("", "") }
        }
        findViewById<View>(R.id.pick_save).setOnClickListener {
            val at = map.cameraPosition.target
            val spot = String.format(Locale.US, "%.6f,%.6f", at.latitude, at.longitude)
            save(address ?: spot, spot)
        }
        (supportFragmentManager.findFragmentById(R.id.pick_map) as SupportMapFragment).getMapAsync { m ->
            map = m
            // After a rotation the map is still where it was.
            setUpMap(moved = savedInstanceState != null)
        }
    }

    @SuppressLint("MissingPermission")   // checked where it is used
    private fun setUpMap(moved: Boolean) {
        map.mapColorScheme = MapColorScheme.DARK
        map.uiSettings.isMapToolbarEnabled = false
        map.uiSettings.isZoomControlsEnabled = true
        map.uiSettings.isRotateGesturesEnabled = false
        map.uiSettings.isTiltGesturesEnabled = false
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) map.isMyLocationEnabled = true
        map.setOnCameraMoveStartedListener { why ->
            if (why != GoogleMap.OnCameraMoveStartedListener.REASON_DEVELOPER_ANIMATION) { touched = true; address = null; asked++ }
            render(moving = true)
        }
        map.setOnCameraIdleListener {
            render()
            if (address == null && closeEnough()) lookUp(map.cameraPosition.target)
        }
        if (moved) return render()
        val at = SavedPlaces.at(this, slot).split(",").mapNotNull { it.toDoubleOrNull() }
        val typed = SavedPlaces.query(this, slot)
        when {
            at.size == 2 -> { address = typed; show(LatLng(at[0], at[1])) }
            typed.isNotEmpty() -> find(typed)
            else -> showHere()
        }
        render()
    }

    /** Where the phone last was, at once, and then where it is, unless the map has been moved meanwhile. */
    private fun showHere() {
        RideExtras.lastLocation(this, 24 * 60 * 60_000L)?.let { show(LatLng(it.latitude, it.longitude)) }
        Places.locate(this) { if (it != null && !touched && !isDestroyed) { address = null; show(LatLng(it.latitude, it.longitude)) } }
    }

    private fun show(at: LatLng) = map.moveCamera(CameraUpdateFactory.newLatLngZoom(at, STREET_ZOOM))
    private fun closeEnough() = map.cameraPosition.zoom >= MIN_ZOOM

    private fun render(moving: Boolean = false) {
        val ready = closeEnough()
        findViewById<TextView>(R.id.pick_address).apply {
            text = if (!ready) getString(R.string.pick_zoom) else address ?: getString(R.string.pick_move)
            alpha = if (moving) 0.5f else 1f
        }
        findViewById<View>(R.id.pick_save).isEnabled = ready && !moving
    }

    /** An address saved before there was a map: it is shown where Android finds it. */
    private fun find(text: String) = inBackground({
        @Suppress("DEPRECATION") Geocoder(this).getFromLocationName(text, 1)?.firstOrNull()
    }) { found ->
        if (found == null) return@inBackground showHere()
        address = text
        show(LatLng(found.latitude, found.longitude))
        render()
    }

    private fun lookUp(at: LatLng) = inBackground({
        @Suppress("DEPRECATION") Geocoder(this).getFromLocation(at.latitude, at.longitude, 1)?.firstOrNull()?.line()
    }) { found ->
        address = found
        render()
    }

    private fun Address.line(): String? = if (maxAddressLineIndex >= 0) withoutCode(getAddressLine(0).orEmpty()).ifBlank { null } else null

    /** [done] gets null if it failed. */
    private fun <T : Any> inBackground(find: () -> T?, done: (T?) -> Unit) {
        val id = ++asked
        thread(name = "pick-place") {
            val found = try { find() } catch (e: Exception) { LogBus.log("[places] ${e.message}"); null }
            runOnUiThread { if (id == asked && !isDestroyed) done(found) }
        }
    }

    private fun save(address: String, spot: String) {
        SavedPlaces.set(this, slot, if (address.isEmpty()) "" else name, address, spot)
        setResult(RESULT_OK)
        finish()
    }

    companion object {
        /** Where streets have no names, the address starts with a code ("748G+HF7, "), which says nothing to a person. */
        internal fun withoutCode(address: String) = address.replace(Regex("^[23456789CFGHJMPQRVWX]{4,8}\\+[23456789CFGHJMPQRVWX]{2,3},?\\s+"), "")

        private const val EXTRA_SLOT = "slot"
        private const val EXTRA_NAME = "name"
        private const val STREET_ZOOM = 17f
        /** Farther out than this, the pin covers half a town. */
        private const val MIN_ZOOM = 14f

        /** It takes a Google Maps key and Google Play services. */
        fun available(ctx: Context) = Places.available(ctx) &&
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx) == ConnectionResult.SUCCESS

        fun intent(ctx: Context, slot: Int, name: String): Intent =
            Intent(ctx, PickPlaceActivity::class.java).putExtra(EXTRA_SLOT, slot).putExtra(EXTRA_NAME, name)

        fun start(activity: Activity, slot: Int, name: String) = activity.startActivity(intent(activity, slot, name))
    }
}
