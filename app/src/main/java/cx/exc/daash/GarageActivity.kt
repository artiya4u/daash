// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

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
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The garage: manage every remembered motorcycle. Pick the active bike (one-tap Connect uses it),
 * rename it, or remove it. Each bike carries its own projection + button settings
 * (see [BikeScope]); switching the active bike here switches those too.
 */
class GarageActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private lateinit var empty: TextView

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
        for (bike in bikes) container.addView(buildCard(bike, bike.raw == selected?.raw))
    }

    private fun buildCard(bike: SavedBike, isActive: Boolean): View {
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            radius = dp(20).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@GarageActivity, R.color.surface))
            setContentPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            strokeWidth = 0
            cardElevation = 0f
            if (isActive) {
                strokeWidth = dp(2)
                strokeColor = ContextCompat.getColor(this@GarageActivity, R.color.accent)
            }
            setOnClickListener { showActions(bike, isActive) }
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        row.addView(iconView(this, R.drawable.ic_motorbike, getColor(R.color.accent)), LinearLayout.LayoutParams(dp(24), dp(24)))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(16) }
        }
        col.addView(TextView(this).apply {
            text = bike.name
            setTextColor(ContextCompat.getColor(this@GarageActivity, R.color.text_primary))
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = if (isActive) str(R.string.bike_active) else (bike.qr?.ssid ?: str(R.string.bike_tap))
            setTextColor(
                ContextCompat.getColor(
                    this@GarageActivity,
                    if (isActive) R.color.accent else R.color.text_secondary
                )
            )
            textSize = 13f
        })
        batteryText(bike)?.let { battery ->
            col.addView(TextView(this).apply {
                text = battery
                setTextColor(ContextCompat.getColor(this@GarageActivity, R.color.text_secondary))
                textSize = 13f
            })
        }
        row.addView(col)

        card.addView(row)
        return card
    }

    private fun showActions(bike: SavedBike, isActive: Boolean) {
        val items = buildList {
            if (!isActive) add(str(R.string.bike_use))
            add(str(R.string.bike_rename))
            add(getString(R.string.bike_picker_menu))
            add(getString(R.string.pke_menu))
            add(str(R.string.bike_remove))
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(bike.name)
            .setItems(items) { _, which ->
                when (items[which]) {
                    str(R.string.bike_use) -> {
                        RideStop.forget(this)   // still connected to the other one, or trying to
                        BikeMemory.select(this, bike.raw)
                        Toast.makeText(this, str(R.string.bike_using, bike.name), Toast.LENGTH_SHORT).show()
                        refresh()
                    }
                    str(R.string.bike_rename) -> promptRename(bike)
                    getString(R.string.bike_picker_menu) -> BikePicker.show(this, bike.raw) { refresh() }
                    getString(R.string.pke_menu) -> askKeylessCode(bike)
                    str(R.string.bike_remove) -> confirmRemove(bike)
                }
            }
            .show()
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
        val pad = dp(20)
        val wrap = LinearLayout(this).apply {
            setPadding(pad, dp(8), pad, 0)
            addView(input)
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
                PkeBattery.setCode(this, "", bike.raw)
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
