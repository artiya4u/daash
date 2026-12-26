// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import java.util.Locale

/** Ride tab: where to go, this ride's numbers, where the bike is parked, and the saved rides. */
class RideFragment : Fragment(R.layout.fragment_ride) {
    private val main get() = requireActivity() as MainActivity
    private val ui = Handler(Looper.getMainLooper())
    private var rides: List<Trip> = emptyList()
    private var loadGen = 0
    private lateinit var search: PlaceSearch
    /** Back closes the list first. Only on this tab: the others are on top of this one, not instead of it. */
    private val closeList = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            requireView().findViewById<EditText>(R.id.et_destination).setText("")
            search.clear()
        }
    }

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
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, closeList)
        val field = view.findViewById<EditText>(R.id.et_destination)
        search = PlaceSearch(view.findViewById(R.id.place_results), { closeList.isEnabled = it && isResumed }) {
            hideKeyboard(field)
            field.setText("")
            main.navigateTo(it)
        }
        field.isSaveEnabled = false   // typed text coming back would search again
        val clear = view.findViewById<MaterialButton>(R.id.btn_clear)
        clear.iconOnly(R.drawable.ic_x, getString(R.string.bikes_clear))
        clear.setOnClickListener { field.setText("") }
        field.doAfterTextChanged {
            search.typed(it.toString())
            clear.visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        fun go() {
            val dest = field.text.toString().trim()
            if (dest.isEmpty()) return toast(R.string.main_type_place)
            hideKeyboard(field)
            field.setText("")
            search.clear()
            main.navigateTo(dest)
        }
        field.setOnEditorActionListener { _, _, _ -> go(); true }

        view.findViewById<MaterialButton>(R.id.parked_forget).iconOnly(R.drawable.ic_x, getString(R.string.parked_delete))
        view.findViewById<View>(R.id.parked_card).setOnClickListener {
            val spot = Parking.get(requireContext()) ?: return@setOnClickListener
            try { startActivity(Parking.walkIntent(spot)) } catch (_: Exception) { toast(R.string.open_failed) }
        }
        view.findViewById<View>(R.id.parked_forget).setOnClickListener {
            Parking.clear(requireContext())
            toast(R.string.parked_cleared)
            renderParked()
        }
        view.findViewById<MaterialButton>(R.id.ride_stop).apply {
            icon(R.drawable.ic_stop)
            setOnClickListener { onRecordTapped() }
        }
        view.findViewById<MaterialButton>(R.id.rides_map).apply {
            icon(R.drawable.ic_map)
            contentDescription = getString(R.string.all_rides_title)
            setOnClickListener { TripMapActivity.startAll(context) }
        }
        view.findViewById<MaterialButton>(R.id.rides_import).apply {
            icon(R.drawable.ic_download)
            contentDescription = getString(R.string.trips_import)
            setOnClickListener { try { importLauncher.launch(arrayOf("*/*")) } catch (_: Exception) { toast(R.string.open_failed) } }
        }
        view.findViewById<View>(R.id.rides_more).setOnClickListener { RidesActivity.start(requireContext()) }
    }

    override fun onResume() {
        super.onResume()
        startRow = -1
        closeList.isEnabled = search.shown
        renderDestinations()
        renderParked()
        loadRides()
        ui.post(tick)
    }

    override fun onPause() {
        closeList.isEnabled = false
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

    // ── where to

    private fun renderDestinations() {
        val row = requireView().findViewById<LinearLayout>(R.id.quick_dest)
        QuickDestinations.render(requireActivity(), row, { hideKeyboard(row); if (search.showsPetrol) search.clear() else search.petrol() }) { to, name -> main.navigateTo(to, name) }
    }

    // ── parked bike

    private fun renderParked() {
        val card = requireView().findViewById<View>(R.id.parked_card)
        val spot = Parking.get(requireContext())
        if (spot == null || main.sessionAlive() || TripLogger.current?.recording == true) { card.visibility = View.GONE; return }
        val dist = Parking.distanceFromHere(requireContext(), spot)
        val ago = DateUtils.getRelativeTimeSpanString(spot.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }
        card.findViewById<TextView>(R.id.parked_sub).text =
            listOfNotNull(dist?.let { Parking.distanceText(it) }, getString(R.string.home_parked_sub, ago)).joinToString(" · ")
        card.visibility = View.VISIBLE
    }

    // ── this ride

    private var wasRecording = false
    /** What the row that starts a ride says now; 0 = it isn't there. */
    private var startRow = -1

    private fun renderRide() {
        val v = view ?: return
        val s = TripLogger.current?.snapshot()?.takeIf { it.recording }
        val onDash = main.sessionAlive()
        v.keepScreenOn = s != null && !onDash
        v.findViewById<View>(R.id.ride_now).visibility = if (s != null) View.VISIBLE else View.GONE
        if (s != null) {
            fun set(id: Int, text: String) { v.findViewById<TextView>(id).text = text }
            val avg = if (s.movingTimeMs > 0) s.distanceMeters / (s.movingTimeMs / 1000.0) * 3.6 else 0.0
            set(R.id.ride_speed, if (s.hasFix) s.speedKmh.toString() else "--")
            set(R.id.ride_distance, String.format(Locale.getDefault(), "%.1f", s.distanceMeters / 1000.0))
            set(R.id.ride_time, DateUtils.formatElapsedTime(s.movingTimeMs / 1000))
            set(R.id.ride_avg, avg.toInt().toString())
            set(R.id.ride_max, (s.maxSpeedMs * 3.6f).toInt().toString())
        }
        v.findViewById<View>(R.id.ride_hint).visibility = if (s != null && !s.hasFix) View.VISIBLE else View.GONE
        val saving = AppSettings.logTrips(requireContext())
        // On the dash the ride is saved by itself: nothing to press.
        v.findViewById<View>(R.id.ride_stop).visibility = if (onDash && saving) View.GONE else View.VISIBLE
        renderStart(if (s != null || (onDash && saving)) 0 else if (saving) R.string.ride_record else R.string.ride_hint_off)
        if (wasRecording && s == null) ui.postDelayed({ if (view != null) loadRides() }, 1_500L)   // just saved
        if (wasRecording != (s != null)) renderParked()
        wasRecording = s != null
    }

    /** Only when it changes: this runs every second. */
    private fun renderStart(title: Int) {
        if (title == startRow) return
        startRow = title
        SettingsList(requireView().findViewById(R.id.ride_start)).run {
            clear()
            if (title == R.string.ride_record) group { row(R.drawable.ic_circle, title, getString(R.string.ride_record_sub)) { onRecordTapped() } }
            if (title == R.string.ride_hint_off) group { row(R.drawable.ic_alert_triangle, title, getString(R.string.ride_turn_on), R.color.status_busy) { onRecordTapped() } }
        }
    }

    private fun onRecordTapped() {
        val recording = TripLogger.current?.takeIf { it.recording }
        when {
            recording != null -> if (!recording.stopAndSave()) toast(R.string.ride_too_short)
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

    /** The last few; the rest are a screen of their own ([RidesActivity]). */
    private fun renderRides() {
        val v = requireView()
        v.findViewById<View>(R.id.rides_empty).visibility = if (rides.isEmpty()) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.rides_map).visibility = if (rides.isEmpty() || !Places.hasKey(requireContext())) View.GONE else View.VISIBLE
        v.findViewById<MaterialButton>(R.id.rides_more).run {
            visibility = if (rides.size > LAST) View.VISIBLE else View.GONE
            text = getString(R.string.rides_all, rides.size)
        }
        SettingsList(v.findViewById(R.id.rides_list)).run {
            clear()
            if (rides.isNotEmpty()) group { for (ride in rides.take(LAST)) add(RideRow.create(v.findViewById(R.id.rides_list)).also { RideRow.bind(it, ride) }) }
        }
    }

    // ── helpers

    private fun inputMethod() = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    private fun hideKeyboard(v: View) { inputMethod()?.hideSoftInputFromWindow(v.windowToken, 0) }
    private fun toast(res: Int) { context?.let { Toast.makeText(it, res, Toast.LENGTH_SHORT).show() } }

    private companion object {
        /** How many rides the tab shows. */
        const val LAST = 3
        /** How many get the names of their places, which come from the network. */
        const val PAGE = 10
    }
}
