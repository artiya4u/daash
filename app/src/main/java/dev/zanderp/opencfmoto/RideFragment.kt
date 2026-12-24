// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package dev.zanderp.opencfmoto

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import java.util.Locale

/** Ride tab: where to go, this ride's numbers, where the bike is parked, and the saved rides. */
class RideFragment : Fragment(R.layout.fragment_ride) {
    private val main get() = requireActivity() as MainActivity
    private val ui = Handler(Looper.getMainLooper())
    private var rides: List<Trip> = emptyList()
    private var shownRides = PAGE
    private var loadGen = 0

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) TripGpx.import(requireContext(), uri) { message, saved ->
            context?.let { Toast.makeText(it, message, Toast.LENGTH_LONG).show() }
            if (saved && view != null) loadRides()
        }
    }
    private val locationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startRecording() else toast(R.string.ride_need_location)
    }

    private val tick = object : Runnable {
        override fun run() {
            renderRide()
            ui.postDelayed(this, 1_000L)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val field = view.findViewById<EditText>(R.id.et_destination)
        fun go() {
            val dest = field.text.toString().trim()
            if (dest.isEmpty()) return toast(R.string.main_type_place)
            hideKeyboard(field)
            field.setText("")
            main.navigateTo(dest)
        }
        view.findViewById<View>(R.id.btn_navigate).setOnClickListener { go() }
        field.setOnEditorActionListener { _, _, _ -> go(); true }
        // Suggestions on the dash while typing on the phone, but only while our own map is on it.
        val suggest = Runnable {
            val q = field.text.toString().trim()
            if (q.length >= 2 && GpxSession.active && DashRemote.isAvailable) DashRemote.submit(q)
        }
        field.doAfterTextChanged { ui.removeCallbacks(suggest); ui.postDelayed(suggest, 350) }

        view.findViewById<TextView>(R.id.parked_title).icon(R.drawable.ic_map_pin)
        view.findViewById<View>(R.id.parked_walk).setOnClickListener {
            val spot = Parking.get(requireContext()) ?: return@setOnClickListener
            try { startActivity(Parking.walkIntent(spot)) } catch (_: Exception) { toast(R.string.open_failed) }
        }
        view.findViewById<View>(R.id.parked_forget).setOnClickListener {
            Parking.clear(requireContext())
            toast(R.string.parked_cleared)
            renderParked()
        }
        view.findViewById<View>(R.id.ride_record).setOnClickListener { onRecordTapped() }
        view.findViewById<MaterialButton>(R.id.rides_map).apply {
            iconOnly(R.drawable.ic_map, getString(R.string.all_rides_title))
            setOnClickListener { TripMapActivity.startAll(context) }
        }
        view.findViewById<MaterialButton>(R.id.rides_import).apply {
            iconOnly(R.drawable.ic_download, getString(R.string.trips_import))
            setOnClickListener { try { importLauncher.launch(arrayOf("*/*")) } catch (_: Exception) { toast(R.string.open_failed) } }
        }
        view.findViewById<View>(R.id.rides_more).setOnClickListener { shownRides += PAGE; renderRides() }
    }

    override fun onResume() {
        super.onResume()
        renderDestinations()
        renderParked()
        loadRides()
        ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        requireView().keepScreenOn = false
        super.onPause()
    }

    override fun onDestroy() {
        // A ride recorded by hand ends with the app; one on the dash goes on in its service.
        if (!requireActivity().isChangingConfigurations && !AndroidAutoService.isRunning) {
            TripLogger.current?.takeIf { it.recording }?.stopAndSave()
        }
        super.onDestroy()
    }

    /** From the dash's own search box, which has no keyboard: type here, results show there. */
    fun focusSearch() {
        val field = view?.findViewById<EditText>(R.id.et_destination) ?: return
        field.setText("")
        field.hint = getString(R.string.main_bike_search_hint)
        view?.findViewById<NestedScrollView>(R.id.ride_scroll)?.scrollTo(0, 0)
        field.requestFocus()
        field.post { inputMethod()?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT) }
        toast(R.string.ride_type_for_dash)
    }

    // ── where to

    private fun renderDestinations() {
        val row = requireView().findViewById<LinearLayout>(R.id.quick_dest)
        QuickDestinations.render(requireActivity(), row) { main.navigateTo(it) }
    }

    // ── parked bike

    private fun renderParked() {
        val card = requireView().findViewById<View>(R.id.parked_card)
        val spot = Parking.get(requireContext())
        if (spot == null || main.sessionAlive()) { card.visibility = View.GONE; return }
        val dist = Parking.distanceFromHere(requireContext(), spot)
        card.findViewById<TextView>(R.id.parked_title).text =
            if (dist != null) getString(R.string.home_parked_title_dist, Parking.distanceText(dist)) else getString(R.string.home_parked_title)
        card.findViewById<TextView>(R.id.parked_sub).text = getString(
            R.string.home_parked_sub,
            DateUtils.getRelativeTimeSpanString(spot.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
        )
        card.visibility = View.VISIBLE
    }

    // ── this ride

    private var wasRecording = false

    private fun renderRide() {
        val v = view ?: return
        val s = TripLogger.current?.snapshot()?.takeIf { it.recording }
        val onDash = main.sessionAlive()
        v.keepScreenOn = s != null && !onDash
        v.findViewById<View>(R.id.ride_numbers).visibility = if (s != null) View.VISIBLE else View.GONE
        if (s != null) {
            fun set(id: Int, text: String) { v.findViewById<TextView>(id).text = text }
            val avg = if (s.movingTimeMs > 0) s.distanceMeters / (s.movingTimeMs / 1000.0) * 3.6 else 0.0
            set(R.id.ride_speed, if (s.hasFix) s.speedKmh.toString() else "--")
            set(R.id.ride_distance, String.format(Locale.getDefault(), "%.1f", s.distanceMeters / 1000.0))
            set(R.id.ride_time, DateUtils.formatElapsedTime(s.movingTimeMs / 1000))
            set(R.id.ride_avg, avg.toInt().toString())
            set(R.id.ride_max, (s.maxSpeedMs * 3.6f).toInt().toString())
        }
        val saving = AppSettings.logTrips(requireContext())
        v.findViewById<TextView>(R.id.ride_hint).apply {
            visibility = if (s != null && s.hasFix) View.GONE else View.VISIBLE
            setText(when {
                s != null -> R.string.ride_waiting_gps
                saving -> R.string.ride_hint
                else -> R.string.ride_hint_off
            })
        }
        v.findViewById<MaterialButton>(R.id.ride_record).apply {
            // On the dash the ride is saved by itself: nothing to press.
            visibility = if (onDash && saving) View.GONE else View.VISIBLE
            setText(when {
                s != null -> R.string.ride_stop
                saving -> R.string.ride_record
                else -> R.string.trips_logging_enable
            })
        }
        if (wasRecording && s == null) ui.postDelayed({ if (view != null) loadRides() }, 1_500L)   // just saved
        wasRecording = s != null
    }

    private fun onRecordTapped() {
        val recording = TripLogger.current?.takeIf { it.recording }
        when {
            recording != null -> recording.stopAndSave()
            !AppSettings.logTrips(requireContext()) -> {
                AppSettings.setLogTrips(requireContext(), true)
                toast(R.string.trips_logging_enabled)
            }
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED -> locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            else -> startRecording()
        }
        renderRide()
    }

    private fun startRecording() {
        if (!TripLogger.get(requireContext()).start()) toast(R.string.ride_gps_off)
        renderRide()
    }

    // ── saved rides

    private fun loadRides() {
        val app = requireContext().applicationContext
        val gen = ++loadGen
        Thread({
            val all = try { TripStore.summaries(app).sortedByDescending { it.start } } catch (_: Exception) { emptyList() }
            ui.post {
                if (view == null || gen != loadGen) return@post
                rides = all
                renderRides()
            }
            // Place names ("Sants → Zona Franca") for the newest ones, a few at a time.
            try {
                val unnamed = all.take(PAGE).filter { TripNames.cached(app, it) == null }.mapNotNull { TripStore.get(app, it.id) }
                TripNames.ensure(app, unnamed) { ui.post { if (view != null && isResumed) renderRides() } }
            } catch (_: Exception) {}
        }, "rides").start()
    }

    private fun renderRides() {
        val v = requireView()
        val list = v.findViewById<LinearLayout>(R.id.rides_list)
        list.removeAllViews()
        v.findViewById<TextView>(R.id.rides_empty).apply {
            visibility = if (rides.isEmpty()) View.VISIBLE else View.GONE
            setText(R.string.rides_none)
        }
        v.findViewById<View>(R.id.rides_map).visibility = if (rides.isEmpty()) View.GONE else View.VISIBLE
        v.findViewById<View>(R.id.rides_more).visibility = if (rides.size > shownRides) View.VISIBLE else View.GONE
        for (ride in rides.take(shownRides)) {
            val row = LayoutInflater.from(requireContext()).inflate(R.layout.row_ride, list, false)
            // "Sants → Zona Franca" once its places have been looked up; the date until then.
            val name = TripNames.cached(requireContext(), ride)
            row.findViewById<TextView>(R.id.ride_title).text = name ?: ride.dateText()
            row.findViewById<TextView>(R.id.ride_when).text =
                if (name == null) ride.timeRangeText() else "${ride.dateText()} · ${ride.timeRangeText()}"
            row.findViewById<TextView>(R.id.ride_numbers_line).text = getString(
                R.string.ride_line, ride.distanceText(), DateUtils.formatElapsedTime(ride.movingTimeMs / 1000), ride.avgKmh, ride.maxKmh,
            )
            row.setOnClickListener { TripMapActivity.start(requireContext(), ride.id) }
            list.addView(row)
        }
    }

    // ── helpers

    private fun inputMethod() = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    private fun hideKeyboard(v: View) { inputMethod()?.hideSoftInputFromWindow(v.windowToken, 0) }
    private fun toast(res: Int) { context?.let { Toast.makeText(it, res, Toast.LENGTH_SHORT).show() } }

    private companion object { const val PAGE = 10 }
}
