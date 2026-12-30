// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The garage: manage every remembered motorcycle. Pick the active bike (one-tap Connect uses it),
 * rename it, or remove it. Each bike carries its own projection + button settings
 * (see [BikeScope]); switching the active bike here switches those too.
 */
class GarageActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private lateinit var empty: View

    private val scanLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val raw = result.data?.getStringExtra(QrScanActivity.RESULT_QR)
        if (result.resultCode != RESULT_OK || raw == null) return@registerForActivityResult
        val qr = QrData.parse(raw)
        if (qr == null) {
            Toast.makeText(this, str(R.string.bike_not_supported), Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        BikeMemory.save(this, raw, qr)
        Toast.makeText(this, str(R.string.bike_added, BikeMemory.lastBikeName(this).orEmpty()), Toast.LENGTH_SHORT).show()
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_garage, getString(R.string.garage_garage))
        container = findViewById(R.id.garage_container)
        empty = findViewById(R.id.garage_empty)
        findViewById<View>(R.id.garage_scan).setOnClickListener {
            scanLauncher.launch(Intent(this, QrScanActivity::class.java))
        }
        findViewById<View>(R.id.garage_manual).setOnClickListener {
            ManualWifiPairing.show(this) { raw, qr ->
                BikeMemory.save(this, raw, qr)
                Toast.makeText(this, str(R.string.bike_added, BikeMemory.lastBikeName(this).orEmpty()), Toast.LENGTH_SHORT)
                    .show()
                refresh()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        container.removeAllViews()
        val bikes = BikeMemory.devices(this)
        val selected = BikeMemory.selected(this)
        empty.visibility = if (bikes.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.garage_scroll).visibility = if (bikes.isEmpty()) View.GONE else View.VISIBLE
        for (bike in bikes) container.addView(buildCard(bike, bike.raw == selected?.raw))
    }

    /** Tap to use it, as the choices on the Dash tab; everything else is under its dots. */
    private fun buildCard(bike: SavedBike, isActive: Boolean): View = LinearLayout(this).apply {
        fun line(s: String, size: Float, color: Int) = TextView(context).apply { text = s; textSize = size; setTextColor(getColor(color)) }
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(72)
        setPadding(dp(16), dp(10), dp(4), dp(10))
        setBackgroundResource(R.drawable.bg_choice)
        isSelected = isActive   // read out by TalkBack
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
        addView(iconView(context, R.drawable.ic_motorbike, getColor(R.color.accent)), LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(line(bike.name, 16f, R.color.text_primary).apply { typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.aun_sans_semibold) })
            (batteryText(bike) ?: bike.qr?.ssid?.takeIf { it != bike.name })?.let { addView(line(it, 14f, R.color.text_secondary)) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16); marginEnd = dp(8) })
        addView(MaterialRadioButton(context).apply {
            isChecked = isActive
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            minimumWidth = 0; minWidth = 0
        })
        addView(MaterialButton(context, null, com.google.android.material.R.attr.materialIconButtonStyle).apply {
            iconOnly(R.drawable.ic_more_vertical, getString(R.string.bike_more, bike.name))
            setOnClickListener { showActions(it, bike) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        setOnClickListener { if (!isActive) use(bike) }
    }

    private fun use(bike: SavedBike) {
        RideStop.forget(this)   // still connected to the other one, or trying to
        BikeMemory.select(this, bike.raw)
        refresh()
    }

    private fun showActions(dots: View, bike: SavedBike) {
        val actions = mutableListOf<Pair<Int, () -> Unit>>(
            R.string.bike_rename to { promptRename(bike) },
            R.string.bike_picker_menu to {
                BikePicker.show(this, bike.raw) {
                    refresh()
                    if (Dashboard.shown && bike.raw == BikeMemory.lastRaw(this)) Dashboard.show(this, true)
                }
            },
            R.string.gauges_menu to { askGauges(bike) },
            R.string.pke_menu to { askKeylessCode(bike) },
        )
        // The Bluetooth keyless remote is Zontes-only (its PKE protocol); also keep it reachable if a key is saved.
        if (BikePicker.isZontes(this, bike.raw) || PkeRemote.hasKey(this, bike.raw)) {
            actions.add(R.string.pke_remote_menu to { PkeRemoteActivity.start(this, bike.raw, bike.name) })
        }
        actions.add(R.string.bike_remove to { confirmRemove(bike) })
        ChoiceMenu.show(dots, actions.map { getString(it.first) }, current = -1) { actions[it].second() }
    }

    // ── how far the speed and rev gauges go

    /** Empty follows the model, whose figures show as hints. */
    private fun askGauges(bike: SavedBike) {
        val model = BikeScale.modelOf(this, bike)
        val pad = dp(24)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(8), pad, 0)
        }
        fun field(label: Int, own: Int?, auto: Int, digits: Int): EditText {
            val input = EditText(this).apply {
                id = View.generateViewId()
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(android.text.InputFilter.LengthFilter(digits))
                hint = getString(R.string.gauges_auto, auto)
                own?.let { setText(it.toString()) }
                setSelection(text.length)
            }
            wrap.addView(TextView(this).apply {
                setText(label); textSize = 14f; setTextColor(getColor(R.color.text_secondary)); labelFor = input.id
                setPadding(0, dp(8), 0, 0)
            })
            wrap.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return input
        }
        val speed = field(R.string.gauges_speed, BikeScale.ownSpeed(this, bike.raw), model.speedMax, 3)
        val revs = field(R.string.gauges_revs, BikeScale.ownRevs(this, bike.raw), model.rpmMax, 5)
        fun save(s: Int?, r: Int?) {
            BikeScale.setOwn(this, bike.raw, s, r)
            if (Dashboard.shown) Dashboard.show(this, true)   // drawn again with the new gauges
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.gauges_menu)
            .setMessage(R.string.gauges_body)
            .setView(wrap)
            .setPositiveButton(R.string.dest_save, null)
            .setNeutralButton(R.string.fit_shape_auto) { _, _ -> save(null, null) }
            .setNegativeButton(R.string.dash_cancel, null)
            .show()
        // Stays open on a figure that can't be, with why under it.
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            fun read(input: EditText, range: IntRange) = BikeScale.typed(input.text.toString(), range)
                .onFailure { input.error = getString(R.string.gauges_range, range.first, range.last) }
            val s = read(speed, BikeScale.SPEEDS)
            val r = read(revs, BikeScale.REVS)
            if (s.isSuccess && r.isSuccess) { save(s.getOrNull(), r.getOrNull()); dialog.dismiss() }
        }
    }

    // ── battery voltage, from the bike's keyless box

    /** What the test after entering a code is doing, or why it failed; by bike. */
    private val batteryNote = HashMap<String, Int>()

    private fun batteryText(bike: SavedBike): String? {
        if (PkeBattery.code(this, bike.raw).length < 8) return null
        batteryNote[bike.raw]?.let { return getString(it) }
        val last = PkeBattery.last(this, bike.raw) ?: return getString(R.string.pke_ready)
        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(last.atMs, System.currentTimeMillis(), 60_000L)
        return getString(R.string.pke_last, "%.1f".format(last.volts), ago)
    }

    /** The code once, then a first reading to show that it works. Empty removes it. */
    private fun askKeylessCode(bike: SavedBike) {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(PkeBattery.code(this@GarageActivity, bike.raw))
            setSelection(text.length)
        }
        val pad = dp(24)
        val wrap = LinearLayout(this).apply {
            setPadding(pad, dp(8), pad, 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pke_code_title)
            .setMessage(R.string.pke_code_body)
            .setView(wrap)
            .setPositiveButton(R.string.dest_save) { _, _ ->
                val code = PkeBattery.cleanCode(input.text.toString())
                if (code.length in 1..7) {
                    Toast.makeText(this, R.string.pke_code_invalid, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                PkeBattery.setCode(this, code, bike.raw)
                batteryNote.remove(bike.raw)
                if (code.isEmpty()) { PkeBattery.stopPolling(); refresh() } else testKeylessBox(bike)
            }
            .setNegativeButton(R.string.dash_cancel, null)
            .show()
    }

    private fun testKeylessBox(bike: SavedBike) {
        batteryNote[bike.raw] = R.string.pke_reading
        refresh()
        val app = applicationContext
        Thread({
            val failure = try { PkeBattery.read(app, bike.raw).failure } catch (_: Exception) { PkeBattery.Failure.NO_LINK }
            if (Dashboard.shown) PkeBattery.startPolling(app)
            runOnUiThread {
                when (failure) {
                    null -> batteryNote.remove(bike.raw)
                    PkeBattery.Failure.NO_PERMISSION -> batteryNote[bike.raw] = R.string.pke_need_nearby
                    PkeBattery.Failure.BLUETOOTH_OFF -> batteryNote[bike.raw] = R.string.pke_bt_off
                    PkeBattery.Failure.NO_ANSWER -> batteryNote[bike.raw] = R.string.pke_fail_no_answer
                    else -> batteryNote[bike.raw] = R.string.pke_fail_not_found
                }
                if (!isFinishing && !isDestroyed) refresh()
            }
        }, "pke-test").start()
    }

    private fun promptRename(bike: SavedBike) {
        val input = EditText(this).apply {
            setText(bike.name)
            setSelection(text.length)
            hint = str(R.string.bike_name)
        }
        val pad = dp(24)
        val wrap = LinearLayout(this).apply {
            setPadding(pad, dp(8), pad, 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(str(R.string.bike_rename_title))
            .setView(wrap)
            .setPositiveButton(R.string.dest_save) { _, _ ->
                BikeMemory.rename(this, bike.raw, input.text.toString())
                refresh()
            }
            .setNegativeButton(R.string.dash_cancel, null)
            .show()
    }

    private fun confirmRemove(bike: SavedBike) {
        MaterialAlertDialogBuilder(this)
            .setTitle(str(R.string.bike_remove_ask, bike.name))
            .setMessage(str(R.string.bike_remove_about))
            .setPositiveButton(R.string.dest_clear) { _, _ ->
                if (BikeMemory.lastRaw(this) == bike.raw) RideStop.forget(this)
                PkeRemote.clearKey(this, bike.raw)
                PkeBattery.setCode(this, "", bike.raw)
                BikeScale.setOwn(this, bike.raw, null, null)
                BikeCluster.forget(this, bike.raw)
                BikeMemory.remove(this, bike.raw)
                refresh()
            }
            .setNegativeButton(R.string.dash_cancel, null)
            .show()
    }


    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, GarageActivity::class.java))
        }
    }
}
