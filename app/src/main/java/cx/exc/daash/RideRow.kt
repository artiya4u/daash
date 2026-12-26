// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

/** A saved ride as a row: its route, where it went, when, and how far. On the Ride tab and in [RidesActivity]. */
internal object RideRow {
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    fun create(into: ViewGroup): View = LayoutInflater.from(into.context).inflate(R.layout.row_ride, into, false)

    fun bind(row: View, ride: Trip) {
        val ctx = row.context
        val route = row.findViewById<RouteView>(R.id.ride_route)
        row.tag = ride.id
        route.shape = RouteView.cached(ride.id) ?: RouteView.Shape(FloatArray(0), IntArray(0)).also {
            val app = ctx.applicationContext
            io.execute {
                val shape = try { RouteView.load(app, ride.id) } catch (_: Exception) { return@execute }
                ui.post { if (row.tag == ride.id) route.shape = shape }   // it may show another ride by now
            }
        }
        // "Sants → Zona Franca" once its places have been looked up; the day until then.
        val name = TripNames.cached(ctx, ride)
        row.findViewById<TextView>(R.id.ride_title).text = name ?: ride.dayText()
        row.findViewById<TextView>(R.id.ride_when).text = if (name == null) ride.timeRangeText() else "${ride.dayText()} · ${ride.timeRangeText()}"
        row.findViewById<TextView>(R.id.ride_numbers_line).text = numbers(listOf(ride))
        row.setOnClickListener { TripMapActivity.start(ctx, ride.id) }
    }

    /** How far and how long, all together. */
    fun numbers(rides: List<Trip>): String {
        val meters = rides.sumOf { it.distanceMeters }
        return String.format(Locale.getDefault(), if (meters < 100_000) "%.1f km" else "%.0f km", meters / 1000) + " · " + Trip.duration(rides.sumOf { it.movingTimeMs })
    }
}
