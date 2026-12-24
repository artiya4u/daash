// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.io.File
import java.io.FileOutputStream

/**
 * Map hub: free ride, GPX tracks, OSM search/POI, favorites, markers, history —
 * then project to the bike Presentation (no MediaProjection).
 */
class GpxActivity : AppCompatActivity() {

    private lateinit var fileLabel: TextView
    private lateinit var progressLabel: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var projectBtn: MaterialButton
    private lateinit var resultsBox: LinearLayout
    private lateinit var favBox: LinearLayout
    private lateinit var historyBox: LinearLayout
    private lateinit var searchEdit: EditText
    private lateinit var goParkedBtn: MaterialButton
    private lateinit var corridorBtn: MaterialButton
    private lateinit var clearTilesBtn: MaterialButton
    private var cachedFile: File? = null
    private var displayName: String = ""
    private var parsed: GpxTrack? = null
    private var corridorPois: List<MapPlace> = emptyList()

    private val pickLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: Exception) { }
        val name = queryDisplayName(uri) ?: "track.gpx"
        val dest = File(cacheDir, "gpx-import-${System.currentTimeMillis()}.gpx")
        contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        } ?: run {
            Toast.makeText(this, "Couldn't read that file", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        val track = runCatching { GpxParser.parse(dest) }.getOrElse {
            Toast.makeText(this, "That isn't a valid GPX file: ${it.message}", Toast.LENGTH_LONG).show()
            dest.delete()
            return@registerForActivityResult
        }
        if (track.points.isEmpty() && track.waypoints.isEmpty()) {
            Toast.makeText(this, "That GPX file has no route or waypoints", Toast.LENGTH_LONG).show()
            dest.delete()
            return@registerForActivityResult
        }
        cachedFile = dest
        parsed = track
        displayName = track.name.ifBlank { name }
        val nav = GpxNav(track)
        fileLabel.text = buildString {
            append(displayName)
            append("  ·  ${track.points.size} pts · ${track.waypoints.size} wpt")
            if (nav.totalM > 0) {
                append(" · ").append(GpxNav.formatDistance(nav.totalM, MapPrefs.units(this@GpxActivity)))
            }
        }
        projectBtn.isEnabled = true
        findViewById<MaterialButton>(R.id.gpx_open_map).isEnabled = true
        corridorBtn.isEnabled = track.points.isNotEmpty()
        corridorPois = emptyList()
        progressLabel.text = "GPX ready. Open it on the map, or show it on the dash when you're connected."
        progressBar.isVisible = false
        MapPlaces.pushHistory(
            this,
            MapPlace(displayName, track.points.first().lat, track.points.first().lon, "gpx", "GPX track"),
        )
        refreshLists()
        LogBus.log("→ GPX loaded: $displayName (${track.points.size} points)")
        Toast.makeText(this, "GPX ready. Tap Open GPX on map", Toast.LENGTH_LONG).show()
    }

    private val importMapLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val text = runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
        }.getOrNull()
        if (text.isNullOrBlank()) {
            Toast.makeText(this, "Couldn't read that file", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        val result = MapDataBackup.importJson(this, text)
        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
        if (result.ok) {
            refreshSettingsUi()
            refreshLists()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_gpx)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.gpx_activity_root)) { v, insets ->
            val b = insets.getInsets(SafeInsets.BARS)
            v.setPadding(b.left + 16, b.top + 16, b.right + 16, b.bottom + 16)
            insets
        }
        GpxOsmdroid.configure(this)
        fileLabel = findViewById(R.id.gpx_file_label)
        progressLabel = findViewById(R.id.gpx_progress_label)
        progressBar = findViewById(R.id.gpx_progress)
        projectBtn = findViewById(R.id.gpx_project)
        resultsBox = findViewById(R.id.gpx_results)
        favBox = findViewById(R.id.gpx_favorites)
        historyBox = findViewById(R.id.gpx_history)
        searchEdit = findViewById(R.id.gpx_search)
        goParkedBtn = findViewById(R.id.gpx_go_parked)
        corridorBtn = findViewById(R.id.gpx_corridor_poi)
        clearTilesBtn = findViewById(R.id.gpx_clear_tiles)

        findViewById<MaterialButton>(R.id.gpx_free_ride).setOnClickListener { startFreeRide() }
        findViewById<MaterialButton>(R.id.gpx_see_phone).setOnClickListener { seeMapOnPhone() }
        findViewById<MaterialButton>(R.id.gpx_pick).setOnClickListener {
            pickLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*"))
        }
        findViewById<MaterialButton>(R.id.gpx_open_map).setOnClickListener { openGpxOnPhoneMap() }
        projectBtn.setOnClickListener { startGpxProjection() }
        findViewById<MaterialButton>(R.id.gpx_search_btn).setOnClickListener { runSearch() }
        searchEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch(); true
            } else false
        }
        wireSettingsSegments()
        findViewById<MaterialButton>(R.id.gpx_park_here).setOnClickListener { markParkingHere() }
        goParkedBtn.setOnClickListener {
            // Walking back to the bike → navigate on the phone, not the (parked) bike screen.
            val p = MapPlaces.parked(this) ?: return@setOnClickListener
            navigateTo(p, toBike = false)
        }
        findViewById<MaterialButton>(R.id.gpx_clear_parked).setOnClickListener {
            if (MapPlaces.parked(this) == null) return@setOnClickListener
            MapPlaces.clearParked(this)
            refreshSettingsUi()
            refreshLists()
            Toast.makeText(this, "Parking spot cleared", Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.gpx_set_home_hub).setOnClickListener {
            ensureLocationPermission()
            val near = lastKnown()
            if (near == null) {
                Toast.makeText(this, "Waiting for GPS: can't set Home yet", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            MapPlaces.setHome(
                this,
                MapPlace("Home", near.first, near.second, "home", "Set from Map hub"),
            )
            refreshSettingsUi()
            refreshLists()
            Toast.makeText(this, "Home saved", Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.gpx_go_home_hub).setOnClickListener {
            val home = MapPlaces.home(this) ?: return@setOnClickListener
            navigateTo(home, toBike = true)
        }
        corridorBtn.setOnClickListener { downloadCorridorPois() }
        clearTilesBtn.setOnClickListener { clearTiles() }

        val orsKeyEdit = findViewById<EditText>(R.id.gpx_ors_key)
        orsKeyEdit.setText(MapPrefs.orsApiKey(this))
        findViewById<MaterialButton>(R.id.gpx_ors_save).setOnClickListener {
            val key = orsKeyEdit.text?.toString()?.trim().orEmpty()
            MapPrefs.setOrsApiKey(this, key)
            val msg = if (key.isEmpty()) {
                "ORS key cleared — Avoid still works via free Valhalla routing"
            } else {
                "ORS key saved — stricter avoid highways/tolls enabled"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            currentFocus?.let {
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(it.windowToken, 0)
            }
        }
        findViewById<MaterialButton>(R.id.gpx_export_map).setOnClickListener { exportMapData() }
        findViewById<MaterialButton>(R.id.gpx_import_map).setOnClickListener {
            importMapLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }

        val chips = findViewById<ChipGroup>(R.id.gpx_poi_chips)
        for (chip in NominatimSearch.POI_CHIPS) {
            chips.addView(
                Chip(this).apply {
                    text = chip.label
                    isClickable = true
                    isCheckable = false
                    setOnClickListener { runPoi(chip) }
                },
            )
        }
        refreshSettingsUi()
        refreshLists()
        intent.getStringExtra(EXTRA_SEARCH)?.takeIf { it.isNotBlank() }?.let { q ->
            searchEdit.setText(q)
            searchEdit.post { runSearch() }
        }
    }

    private fun wireSettingsSegments() {
        findViewById<MaterialButton>(R.id.gpx_units_metric).setOnClickListener {
            MapPrefs.setUnits(this, MapUnits.METRIC)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_units_imperial).setOnClickListener {
            MapPrefs.setUnits(this, MapUnits.IMPERIAL)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_theme_auto).setOnClickListener {
            NightPrefs.setTheme(this, MapTheme.AUTO)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_theme_day).setOnClickListener {
            NightPrefs.setTheme(this, MapTheme.DAY)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_theme_night).setOnClickListener {
            NightPrefs.setTheme(this, MapTheme.NIGHT)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_voice_on).setOnClickListener {
            MapPrefs.setVoicePrompts(this, true)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_voice_off).setOnClickListener {
            MapPrefs.setVoicePrompts(this, false)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_next_stop_on).setOnClickListener {
            MapPrefs.setShowNextStop(this, true)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_next_stop_off).setOnClickListener {
            MapPrefs.setShowNextStop(this, false)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_auto_finish_on).setOnClickListener {
            MapPrefs.setAutoFinishOnArrive(this, true)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_auto_finish_off).setOnClickListener {
            MapPrefs.setAutoFinishOnArrive(this, false)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_chrome_dark).setOnClickListener {
            MapPrefs.setChrome(this, MapChrome.DARK)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_chrome_black).setOnClickListener {
            MapPrefs.setChrome(this, MapChrome.BLACK)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_chrome_slate).setOnClickListener {
            MapPrefs.setChrome(this, MapChrome.SLATE)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_chrome_forest).setOnClickListener {
            MapPrefs.setChrome(this, MapChrome.FOREST)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_avoid_tolls_on).setOnClickListener {
            MapPrefs.setAvoidTolls(this, true)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_avoid_tolls_off).setOnClickListener {
            MapPrefs.setAvoidTolls(this, false)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_avoid_hwy_on).setOnClickListener {
            MapPrefs.setAvoidHighways(this, true)
            refreshSettingsUi()
        }
        findViewById<MaterialButton>(R.id.gpx_avoid_hwy_off).setOnClickListener {
            MapPrefs.setAvoidHighways(this, false)
            refreshSettingsUi()
        }
    }

    /** Paint the segment matching [selected] in the accent colour; the rest stay neutral. */
    private fun <T> highlight(selected: T, vararg pairs: Pair<Int, T>) {
        val onColor = ContextCompat.getColor(this, R.color.accent)
        val onText = ContextCompat.getColor(this, R.color.on_accent)
        val offColor = ContextCompat.getColor(this, R.color.surface_high)
        val offText = ContextCompat.getColor(this, R.color.text_primary)
        for ((id, value) in pairs) {
            val btn = findViewById<MaterialButton>(id)
            val on = value == selected
            btn.backgroundTintList = ColorStateList.valueOf(if (on) onColor else offColor)
            btn.setTextColor(if (on) onText else offText)
        }
    }

    private fun refreshSettingsUi() {
        highlight(
            MapPrefs.units(this),
            R.id.gpx_units_metric to MapUnits.METRIC,
            R.id.gpx_units_imperial to MapUnits.IMPERIAL,
        )
        highlight(
            NightPrefs.theme(this),
            R.id.gpx_theme_auto to MapTheme.AUTO,
            R.id.gpx_theme_day to MapTheme.DAY,
            R.id.gpx_theme_night to MapTheme.NIGHT,
        )
        highlight(
            MapPrefs.voicePrompts(this),
            R.id.gpx_voice_on to true,
            R.id.gpx_voice_off to false,
        )
        highlight(
            MapPrefs.showNextStop(this),
            R.id.gpx_next_stop_on to true,
            R.id.gpx_next_stop_off to false,
        )
        highlight(
            MapPrefs.autoFinishOnArrive(this),
            R.id.gpx_auto_finish_on to true,
            R.id.gpx_auto_finish_off to false,
        )
        highlight(
            MapPrefs.chrome(this),
            R.id.gpx_chrome_dark to MapChrome.DARK,
            R.id.gpx_chrome_black to MapChrome.BLACK,
            R.id.gpx_chrome_slate to MapChrome.SLATE,
            R.id.gpx_chrome_forest to MapChrome.FOREST,
        )
        highlight(
            MapPrefs.avoidTolls(this),
            R.id.gpx_avoid_tolls_on to true,
            R.id.gpx_avoid_tolls_off to false,
        )
        highlight(
            MapPrefs.avoidHighways(this),
            R.id.gpx_avoid_hwy_on to true,
            R.id.gpx_avoid_hwy_off to false,
        )
        clearTilesBtn.text = getString(R.string.gpx_clear_cached_bike_tiles_mb, GpxOsmdroid.rasterCacheBytes(this) / (1024 * 1024))
        corridorBtn.text = if (corridorPois.isEmpty()) {
            getString(R.string.gpx_download_roadside_poi_track)
        } else {
            getString(R.string.gpx_roadside_poi_ready, corridorPois.size)
        }
        val parked = MapPlaces.parked(this)
        goParkedBtn.isEnabled = parked != null
        goParkedBtn.text = if (parked != null) {
            getString(R.string.gpx_navigate_to_parked_name, parked.name)
        } else {
            getString(R.string.gpx_navigate_to_parked_bike)
        }
        findViewById<MaterialButton>(R.id.gpx_clear_parked).apply {
            isEnabled = parked != null
            text = getString(R.string.gpx_clear_parked_spot)
        }
        findViewById<MaterialButton>(R.id.gpx_park_here).text =
            if (parked != null) getString(R.string.gpx_update_parking_here)
            else getString(R.string.gpx_mark_parking_here)
        val home = MapPlaces.home(this)
        findViewById<MaterialButton>(R.id.gpx_go_home_hub).apply {
            isEnabled = home != null
            text = if (home != null) getString(R.string.gpx_navigate_home_name, home.name)
            else getString(R.string.gpx_navigate_home)
        }
    }

    private fun markParkingHere() {
        ensureLocationPermission()
        val near = lastKnown()
        if (near == null) {
            Toast.makeText(this, getString(R.string.gpx_need_gps_mark_parking), Toast.LENGTH_SHORT).show()
            return
        }
        val replacing = MapPlaces.parked(this) != null
        MapPlaces.setParked(
            this,
            MapPlace("Parked", near.first, near.second, "parking", "Marked from Map hub"),
        )
        refreshSettingsUi()
        refreshLists()
        Toast.makeText(
            this,
            if (replacing) getString(R.string.gpx_parking_spot_updated)
            else getString(R.string.gpx_parking_spot_saved),
            Toast.LENGTH_SHORT,
        ).show()
    }

    /** Session overlays that are not re-read live from [MapPlaces] (corridor POI cache). */
    private fun overlays(): List<MapPlace> = corridorPois

    private fun downloadCorridorPois() {
        val track = parsed ?: return
        corridorBtn.isEnabled = false
        progressLabel.text = getString(R.string.gpx_downloading_roadside_poi)
        OverpassClient.corridorPoisAsync(
            track.points,
            onResult = { list ->
                runOnUiThread {
                    corridorPois = list
                    corridorBtn.isEnabled = true
                    refreshSettingsUi()
                    progressLabel.text = if (list.isEmpty()) {
                        getString(R.string.gpx_no_roadside_poi_in_corridor)
                    } else {
                        getString(R.string.gpx_roadside_poi_count, list.size)
                    }
                    Toast.makeText(this, progressLabel.text, Toast.LENGTH_LONG).show()
                }
            },
            onError = { err ->
                runOnUiThread {
                    corridorBtn.isEnabled = true
                    progressLabel.text = err
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    private fun exportMapData() {
        try {
            val json = MapDataBackup.exportJson(this)
            val dir = File(cacheDir, "map-backup").apply { mkdirs() }
            val file = File(dir, MapDataBackup.suggestedFileName())
            file.writeText(json, Charsets.UTF_8)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file,
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.gpx_export_map_subject))
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(contentResolver, file.name, uri)
            }
            startActivity(Intent.createChooser(send, getString(R.string.gpx_export_map_chooser)))
            LogBus.log("→ Map data exported: ${file.name}")
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.gpx_export_failed, e.toString()), Toast.LENGTH_LONG).show()
        }
    }

    /** Primary Start: free ride projected to the bike (own-content, no Android Auto). */
    private fun startFreeRide() {
        if (DependencyPrompt.showForConnect(this, forScan = false)) return
        ensureLocationPermission()
        ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
        ProjectionHolder.projection = null
        GpxSession.prepareFreeRide(overlays())
        MapPlaces.pushHistory(
            this,
            MapPlace(
                getString(R.string.gpx_free_ride_place),
                0.0,
                0.0,
                "mode",
                getString(R.string.gpx_free_ride_started),
            ),
        )
        launchSession(toBike = true)
    }

    /** See the map on the phone (no bike) — free explore. Never auto-starts a route. */
    private fun seeMapOnPhone() {
        ensureLocationPermission()
        ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
        ProjectionHolder.projection = null
        // Walk-back to the bike is explicit: use "Navigate to parked", not this button.
        GpxSession.prepareFreeRide(overlays())
        launchSession(toBike = false)
    }

    private fun openGpxOnPhoneMap() {
        val file = cachedFile ?: return
        ensureLocationPermission()
        ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
        ProjectionHolder.projection = null
        GpxSession.prepareGpx(file, displayName, overlays())
        launchSession(toBike = false)
    }

    private fun startGpxProjection() {
        val file = cachedFile ?: return
        if (DependencyPrompt.showForConnect(this, forScan = false)) return
        if (BikeMemory.lastQr(this) == null) {
            Toast.makeText(this, getString(R.string.gpx_no_bike_open_phone_map), Toast.LENGTH_LONG).show()
            openGpxOnPhoneMap()
            return
        }
        ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
        ProjectionHolder.projection = null
        GpxSession.prepareGpx(file, displayName, overlays())
        launchSession(toBike = true)
    }

    /** Navigate to a searched place. [toBike] projects to the bike; false keeps it on the phone. */
    private fun navigateTo(place: MapPlace, toBike: Boolean = true) {
        if (toBike && DependencyPrompt.showForConnect(this, forScan = false)) return
        ensureLocationPermission()
        ProjectionHolder.projection?.let { try { it.stop() } catch (_: Exception) {} }
        ProjectionHolder.projection = null
        MapPlaces.pushHistory(this, place)
        GpxSession.prepareNavTo(place, overlays())
        launchSession(toBike = toBike)
    }

    /** Phone Dash preview by default; [toBike] joins the bike when a QR is saved. */
    private fun launchSession(toBike: Boolean) {
        val live = ConnectionState.phase == Phase.STREAMING ||
            ConnectionState.phase == Phase.MIRRORING
        if (!toBike && !live) {
            HudViewActivity.startGpxPreview(this)
            finish()
            return
        }
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_START_GPX, true)
                putExtra(MainActivity.EXTRA_GPX_TO_BIKE, toBike)
            },
        )
        finish()
    }

    private fun clearTiles() {
        GpxOsmdroid.clearRasterCache(this)
        refreshSettingsUi()
        Toast.makeText(this, getString(R.string.gpx_cached_bike_tiles_cleared), Toast.LENGTH_SHORT).show()
    }

    private fun runSearch() {
        val q = searchEdit.text?.toString().orEmpty()
        if (q.isBlank()) {
            Toast.makeText(this, getString(R.string.gpx_type_place_name), Toast.LENGTH_SHORT).show()
            return
        }
        resultsBox.removeAllViews()
        resultsBox.addView(TextView(this).apply {
            text = getString(R.string.gpx_searching)
            setTextColor(ContextCompat.getColor(this@GpxActivity, R.color.text_secondary))
        })
        val near = lastKnown()
        NominatimSearch.searchAsync(
            q, near?.first, near?.second,
            onResult = { list -> runOnUiThread {
                showResults(list)
            } },
            onError = { err -> runOnUiThread {
                resultsBox.removeAllViews()
                Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            } },
        )
    }

    private fun runPoi(chip: NominatimSearch.PoiChip) {
        val near = lastKnown()
        if (near == null) {
            Toast.makeText(this, getString(R.string.gpx_need_gps_nearby_poi), Toast.LENGTH_SHORT).show()
            ensureLocationPermission()
            return
        }
        resultsBox.removeAllViews()
        resultsBox.addView(TextView(this).apply {
            text = getString(R.string.gpx_finding_poi, chip.label)
            setTextColor(ContextCompat.getColor(this@GpxActivity, R.color.text_secondary))
        })
        val units = MapPrefs.units(this)
        fun withDistance(list: List<MapPlace>): List<MapPlace> =
            list.map { p ->
                val dM = OverpassClient.approxMetres(near.first, near.second, p.lat, p.lon)
                val sub = listOf(GpxNav.formatDistance(dM, units), p.subtitle)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                p.copy(category = chip.label, subtitle = sub)
            }.sortedBy { OverpassClient.approxMetres(near.first, near.second, it.lat, it.lon) }
        // Real "around me" tag search (nearest first), not a text search for the word.
        OverpassClient.nearbyByTagAsync(
            chip.query, near.first, near.second,
            onResult = { list -> runOnUiThread { showResults(withDistance(list)) } },
            onError = { err -> runOnUiThread {
                resultsBox.removeAllViews()
                Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            } },
        )
    }

    private fun showResults(list: List<MapPlace>) {
        resultsBox.removeAllViews()
        if (list.isEmpty()) {
            resultsBox.addView(TextView(this).apply {
                text = getString(R.string.gpx_no_results)
                setTextColor(ContextCompat.getColor(this@GpxActivity, R.color.text_secondary))
            })
            return
        }
        for (p in list) {
            resultsBox.addView(placeRow(p, showFav = true, showMarker = true, showGo = true))
        }
    }

    private fun refreshLists() {
        favBox.removeAllViews()
        val favs = MapPlaces.favorites(this)
        val marks = MapPlaces.markers(this)
        if (favs.isEmpty() && marks.isEmpty()) {
            favBox.addView(TextView(this).apply {
                text = getString(R.string.gpx_no_favorites_yet)
                setTextColor(ContextCompat.getColor(this@GpxActivity, R.color.text_secondary))
                textSize = 13f
            })
        } else {
            for (p in favs) favBox.addView(placeRow(p, showFav = false, showMarker = true, showGo = true, unfav = true))
            for (p in marks) {
                favBox.addView(placeRow(p, pin = true, showFav = true, showMarker = false, showGo = true, unmark = true, place = p))
            }
        }
        historyBox.removeAllViews()
        // Parked lives under the parking hub controls, not as a sticky history row.
        val hist = MapPlaces.history(this)
            .filter { it.category != "mode" && it.category != "parking" }
        if (hist.isEmpty()) {
            historyBox.addView(TextView(this).apply {
                text = getString(R.string.gpx_no_history_yet)
                setTextColor(ContextCompat.getColor(this@GpxActivity, R.color.text_secondary))
                textSize = 13f
            })
        } else {
            for (p in hist.take(12)) {
                historyBox.addView(placeRow(p, showFav = true, showMarker = true, showGo = true))
            }
        }
    }

    private fun placeRow(
        display: MapPlace,
        showFav: Boolean,
        showMarker: Boolean,
        showGo: Boolean,
        unfav: Boolean = false,
        unmark: Boolean = false,
        pin: Boolean = false,
        place: MapPlace = display,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }
        row.addView(TextView(this).apply {
            text = display.name
            setTextColor(ContextCompat.getColor(this@GpxActivity, R.color.text_primary))
            textSize = 15f
            if (pin) icon(R.drawable.ic_map_pin)
        })
        if (place.subtitle.isNotBlank()) {
            row.addView(TextView(this).apply {
                text = place.subtitle.take(90)
                setTextColor(ContextCompat.getColor(this@GpxActivity, R.color.text_secondary))
                textSize = 12f
            })
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (showGo && !(place.lat == 0.0 && place.lon == 0.0)) {
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.main_go)
                textSize = 12f
                setOnClickListener { navigateTo(place) }
            })
        }
        if (showFav) {
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                iconOnly(R.drawable.ic_star, getString(R.string.cd_favourite))
                setOnClickListener {
                    MapPlaces.addFavorite(this@GpxActivity, place)
                    Toast.makeText(this@GpxActivity, getString(R.string.gpx_favorite_saved), Toast.LENGTH_SHORT).show()
                    refreshLists()
                }
            })
        }
        if (unfav) {
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.gpx_remove)
                textSize = 12f
                setOnClickListener {
                    MapPlaces.removeFavorite(this@GpxActivity, place)
                    refreshLists()
                }
            })
        }
        if (showMarker) {
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.gpx_marker_label)
                textSize = 12f
                setOnClickListener {
                    MapPlaces.addMarker(this@GpxActivity, place)
                    Toast.makeText(this@GpxActivity, getString(R.string.gpx_marker_saved), Toast.LENGTH_SHORT).show()
                    refreshLists()
                }
            })
        }
        if (unmark) {
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.gpx_delete)
                textSize = 12f
                setOnClickListener {
                    MapPlaces.deletePlace(this@GpxActivity, place)
                    Toast.makeText(this@GpxActivity, getString(R.string.gpx_deleted), Toast.LENGTH_SHORT).show()
                    refreshSettingsUi()
                    refreshLists()
                }
            })
        }
        row.addView(actions)
        return row
    }

    private fun lastKnown(): Pair<Double, Double>? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return null
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        return loc?.let { it.latitude to it.longitude }
    }

    private fun ensureLocationPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 41)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    companion object {
        const val EXTRA_SEARCH = "search_query"

        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, GpxActivity::class.java))
        }

        fun startSearch(ctx: Context, query: String) {
            ctx.startActivity(
                Intent(ctx, GpxActivity::class.java).putExtra(EXTRA_SEARCH, query),
            )
        }
    }
}
