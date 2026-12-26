// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.PolylineOptions
import com.google.android.gms.maps.model.RoundCap
import com.google.android.gms.maps.model.StrokeStyle
import com.google.android.gms.maps.model.StyleSpan
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Calendar
import java.util.Locale
import kotlin.math.max

/**
 * One saved ride's route (coloured by speed), or "everything I've ridden": every trip as
 * a route, for this month / this year / ever. On Google Maps (key: app/build.gradle.kts).
 */
class TripMapActivity : AppCompatActivity() {

    private lateinit var map: GoogleMap
    private val density get() = resources.displayMetrics.density

    // "All" mode state.
    private var allTrips: List<Trip> = emptyList()
    private var period = Period.ALL
    private var framed = false

    enum class Period { MONTH, YEAR, ALL }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_trip_map, "", R.id.map_delete, R.id.map_share)

        if (intent.getBooleanExtra(EXTRA_ALL, false)) {
            withMap { showAll() }
            return
        }
        val id = intent.getStringExtra(EXTRA_ID)
        val trip = id?.let { TripStore.get(this, it) }
        if (trip == null) {
            Toast.makeText(this, str(R.string.ride_not_found), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        findViewById<TextView>(R.id.screen_title).text = TripNames.title(this, trip)
        findViewById<TextView>(R.id.map_stats).text =
            "${trip.distanceText()} · ${Trip.duration(trip.movingTimeMs)}\n" +
            "${getString(R.string.ride_avg)} ${trip.avgKmh} · ${getString(R.string.ride_max)} ${trip.maxKmh} km/h"
        showScale(trip)

        if (Places.hasKey(this)) withMap { renderRoute(trip) }
        else {
            findViewById<View>(R.id.map).visibility = View.GONE
            findViewById<RouteView>(R.id.map_drawing).run { visibility = View.VISIBLE; showLarge(trip.points) }
        }
        if (trip.points.size > 1) {
            findViewById<View>(R.id.map_again_bar).visibility = View.VISIBLE
            findViewById<MaterialButton>(R.id.map_again).apply {
                icon(R.drawable.ic_navigation)
                setOnClickListener {
                    val link = RideAgain.link(trip.points, here()) ?: return@setOnClickListener
                    if (!NavLauncher.open(this@TripMapActivity, link, LogBus::log)) Toast.makeText(context, R.string.main_no_google_maps, Toast.LENGTH_SHORT).show()
                }
            }
        }
        findViewById<MaterialButton>(R.id.map_share).apply {
            visibility = View.VISIBLE
            iconOnly(R.drawable.ic_upload)
            setOnClickListener { TripGpx.share(this@TripMapActivity, trip) }
        }
        findViewById<MaterialButton>(R.id.map_delete).apply {
            visibility = View.VISIBLE
            iconOnly(R.drawable.ic_trash_2)
            setOnClickListener { confirmDelete(trip) }
        }
    }

    /** Where the phone last was, if it may be known. */
    private fun here(): Pair<Double, Double>? = try {
        val lm = getSystemService(android.location.LocationManager::class.java)
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000L }?.let { it.latitude to it.longitude }
    } catch (_: SecurityException) { null }

    /** Runs [then] once the map is there and has its size, which the framing needs. */
    private fun withMap(then: () -> Unit) {
        (supportFragmentManager.findFragmentById(R.id.map) as SupportMapFragment).getMapAsync { m ->
            map = m
            m.mapColorScheme = if (resources.getBoolean(R.bool.day)) MapColorScheme.LIGHT else MapColorScheme.DARK
            m.uiSettings.isMapToolbarEnabled = false
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            findViewById<View>(R.id.map).post { if (!isDestroyed) then() }
        }
    }

    private fun confirmDelete(trip: Trip) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.trips_delete_trip_title)
            .setMessage("${trip.dateText()} · ${trip.distanceText()}")
            .setPositiveButton(R.string.trips_delete) { _, _ -> TripStore.delete(this, trip.id); finish() }
            .setNegativeButton(R.string.dash_cancel, null)
            .show()
    }

    // ---------------------------------------------------------------- single trip

    /** What the colours mean: slow ▬▬▬ fast, with this ride's speeds. */
    private fun showScale(trip: Trip) {
        if (trip.points.size < 2) return
        val scale = SpeedScale(trip.points)
        findViewById<View>(R.id.map_scale).visibility = View.VISIBLE
        findViewById<View>(R.id.map_scale_bar).background =
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, SpeedScale.RAINBOW).apply { cornerRadius = 4 * density }
        findViewById<TextView>(R.id.map_slow).text = "${getString(R.string.map_slow)} ${scale.low}"
        findViewById<TextView>(R.id.map_fast).text = "${scale.high} km/h ${getString(R.string.map_fast)}"
    }

    /** The route in the colours of its speed ([SpeedScale]). */
    private fun renderRoute(trip: Trip) {
        val pts = trip.points
        if (pts.isEmpty()) {
            return
        }
        val geo = pts.map { LatLng(it.lat, it.lon) }
        casing(geo)
        val scale = SpeedScale(pts)
        // One line whose colour runs from each point to the next. A long ride has more points than can be told apart.
        val step = max(1, pts.size / MAX_POINTS)
        val drawn = pts.indices.filter { it % step == 0 || it == pts.lastIndex }
        if (drawn.size > 1) map.addPolyline(
            PolylineOptions().addAll(drawn.map { geo[it] }).width(LINE_DP * density).startCap(RoundCap()).endCap(RoundCap()).jointType(JointType.ROUND)
                .addAllSpans(drawn.zipWithNext { a, b -> StyleSpan(StrokeStyle.gradientBuilder(scale.color(a), scale.color(b)).build()) }),
        )

        addMarker(geo.first(), str(R.string.ride_start), BitmapDescriptorFactory.HUE_GREEN)
        if (geo.size > 1) addMarker(geo.last(), str(R.string.ride_end), BitmapDescriptorFactory.HUE_RED)
        frame(geo)
    }

    // ---------------------------------------------------------------- everything I've ridden

    private fun showAll() {
        findViewById<TextView>(R.id.screen_title).setText(R.string.all_rides_title)
        findViewById<TextView>(R.id.map_stats).setText(R.string.trips_loading_all)
        findViewById<View>(R.id.map_controls).visibility = View.VISIBLE
        mapOf<Int, () -> Unit>(
            R.id.map_period_month to { period = Period.MONTH; framed = false },
            R.id.map_period_year to { period = Period.YEAR; framed = false },
            R.id.map_period_all to { period = Period.ALL; framed = false },
        ).forEach { (id, action) ->
            findViewById<MaterialButton>(id).setOnClickListener {
                action()
                renderAll()
            }
        }
        Thread({
            val trips = try { TripStore.list(this) } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allTrips = trips
                renderAll()
            }
        }, "all-rides").start()
    }

    private fun filtered(): List<Trip> {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val since = when (period) {
            Period.ALL -> 0L
            Period.YEAR -> cal.apply { set(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
            Period.MONTH -> cal.apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
        }
        return allTrips.filter { it.start >= since && it.points.size >= 2 }
    }

    private fun renderAll() {
        highlight(R.id.map_period_month, period == Period.MONTH)
        highlight(R.id.map_period_year, period == Period.YEAR)
        highlight(R.id.map_period_all, period == Period.ALL)

        val trips = filtered()
        val km = trips.sumOf { it.distanceKm }
        findViewById<TextView>(R.id.map_stats).text =
            getString(R.string.all_rides_stats, trips.size, String.format(Locale.getDefault(), "%.0f", km))

        map.clear()
        val all = ArrayList<LatLng>()
        val accent = ContextCompat.getColor(this, R.color.accent)
        val lines = trips.map { t ->
            val step = maxOf(1, t.points.size / 500)
            t.points.filterIndexed { i, _ -> i % step == 0 || i == t.points.lastIndex }
                .map { LatLng(it.lat, it.lon) }
        }
        lines.forEach { all.addAll(it) }
        lines.forEach { casing(it) } // all casings first so lines sit on top
        lines.forEach { line(it, accent, LINE_DP) }
        if (all.isEmpty()) {
            Toast.makeText(this, R.string.all_rides_none, Toast.LENGTH_SHORT).show()
        } else if (!framed) {
            framed = true
            frame(all)
        }
    }

    private fun highlight(id: Int, on: Boolean) { findViewById<MaterialButton>(id).isSelected = on }

    // ---------------------------------------------------------------- helpers

    private fun casing(points: List<LatLng>) = line(points, getColor(R.color.bg), LINE_DP + 3.5f)

    private fun line(points: List<LatLng>, color: Int, widthDp: Float) {
        map.addPolyline(
            PolylineOptions().addAll(points).color(color).width(widthDp * density)
                .startCap(RoundCap()).endCap(RoundCap()).jointType(JointType.ROUND),
        )
    }

    private fun frame(points: List<LatLng>) {
        val bounds = LatLngBounds.builder().apply { points.forEach { include(it) } }.build()
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, (40 * density).toInt()))
        // A ride around the block would fill the screen with one street.
        if (map.cameraPosition.zoom > MAX_ZOOM) map.moveCamera(CameraUpdateFactory.zoomTo(MAX_ZOOM))
    }

    private fun addMarker(point: LatLng, label: String, hue: Float) {
        map.addMarker(MarkerOptions().position(point).title(label).icon(BitmapDescriptorFactory.defaultMarker(hue)))
    }

    companion object {
        private const val EXTRA_ID = "trip_id"
        private const val EXTRA_ALL = "all_trips"
        private const val LINE_DP = 5f
        private const val MAX_POINTS = 3_000
        private const val MAX_ZOOM = 17f

        fun start(ctx: Context, id: String) {
            ctx.startActivity(Intent(ctx, TripMapActivity::class.java).putExtra(EXTRA_ID, id))
        }

        fun startAll(ctx: Context) {
            ctx.startActivity(Intent(ctx, TripMapActivity::class.java).putExtra(EXTRA_ALL, true))
        }
    }
}
