// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * BYOK offline emergency remote for Zontes PKE 3.0 bikes (lock, unlock, seat, fuel cap).
 * Talks directly to the bike's keyless box over Bluetooth LE using the owner's locally stored key.
 */
class PkeRemoteActivity : AppCompatActivity() {

    private var bikeRaw: String? = null
    private var bikeName: String = ""
    private var busy = false
    private var pendingAction: PkeRemote.Action? = null

    private lateinit var bikeLabel: TextView
    private lateinit var statusView: TextView
    private lateinit var progress: View
    private lateinit var setupCard: View
    private lateinit var controlsGroup: View
    private lateinit var actionViews: List<View>

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        val action = pendingAction
        pendingAction = null
        if (granted.values.all { it }) {
            if (action != null) runAction(action)
        } else {
            statusView.text = getString(R.string.pke_need_nearby)
        }
    }

    private val qrLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        val raw = res.data?.getStringExtra(QrScanActivity.RESULT_QR)
        if (res.resultCode != RESULT_OK || raw.isNullOrBlank()) return@registerForActivityResult
        val parsed = PkeRemote.parsePairingQr(raw)
        if (parsed == null) {
            LogBus.log("[PKE] unrecognized pairing QR shape: ${PkeRemote.qrShape(raw)}")
            Toast.makeText(this, R.string.pke_remote_qr_unknown, Toast.LENGTH_LONG).show()
            showSetupDialog()
            return@registerForActivityResult
        }
        val msg = when {
            parsed.pkeCode != null && parsed.mcuId != null -> R.string.pke_remote_qr_filled_both
            parsed.pkeCode != null -> R.string.pke_remote_qr_filled_pke
            else -> R.string.pke_remote_qr_filled_mcu
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        showSetupDialog(prefillPke = parsed.pkeCode, prefillMcu = parsed.mcuId)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_pke_remote, getString(R.string.pke_remote_title))

        val selected = BikeMemory.selected(this)
        bikeRaw = intent.getStringExtra(EXTRA_BIKE_RAW) ?: selected?.raw
        bikeName = intent.getStringExtra(EXTRA_BIKE_NAME)
            ?: BikeMemory.devices(this).firstOrNull { it.raw == bikeRaw }?.name
            ?: selected?.name
            ?: getString(R.string.pke_remote_title)

        bikeLabel = findViewById(R.id.pke_remote_bike)
        statusView = findViewById(R.id.pke_remote_status)
        progress = findViewById(R.id.pke_remote_progress)
        setupCard = findViewById(R.id.pke_remote_setup_card)
        controlsGroup = findViewById(R.id.pke_remote_controls)

        val btnUnlock = findViewById<View>(R.id.pke_btn_unlock)
        val btnLock = findViewById<View>(R.id.pke_btn_lock)
        val btnSeat = findViewById<View>(R.id.pke_btn_seat)
        val btnFuel = findViewById<View>(R.id.pke_btn_fuel)
        actionViews = listOf(btnUnlock, btnLock, btnSeat, btnFuel)

        btnUnlock.setOnClickListener { trigger(PkeRemote.Action.UNLOCK) }
        btnLock.setOnClickListener { trigger(PkeRemote.Action.LOCK) }
        btnSeat.setOnClickListener { trigger(PkeRemote.Action.SEAT) }
        btnFuel.setOnClickListener { trigger(PkeRemote.Action.FUEL) }

        findViewById<View>(R.id.pke_remote_btn_scan).setOnClickListener { launchQrScan() }
        findViewById<View>(R.id.pke_remote_btn_setup).setOnClickListener { showSetupDialog() }
        findViewById<View>(R.id.pke_remote_btn_change).setOnClickListener { showSetupDialog() }
        findViewById<View>(R.id.pke_remote_btn_remove).setOnClickListener { confirmRemoveKey() }

        bikeLabel.text = bikeName
        render(resetStatus = true)
    }

    private fun render(resetStatus: Boolean = false) {
        val ready = PkeRemote.isConfigured(this, bikeRaw)
        setupCard.visibility = if (ready) View.GONE else View.VISIBLE
        controlsGroup.visibility = if (ready) View.VISIBLE else View.GONE
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        for (v in actionViews) v.isEnabled = ready && !busy
        if (resetStatus) {
            statusView.text = if (ready) {
                val tail = PkeBattery.code(this, bikeRaw).takeLast(4)
                getString(R.string.pke_remote_ready, tail)
            } else {
                getString(R.string.pke_remote_not_set)
            }
        }
    }

    private fun trigger(action: PkeRemote.Action) {
        if (busy) return
        if (Build.VERSION.SDK_INT >= 31) {
            val needed = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            val missing = needed.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
            if (missing) {
                pendingAction = action
                permLauncher.launch(needed)
                return
            }
        }
        runAction(action)
    }

    private fun runAction(action: PkeRemote.Action) {
        busy = true
        statusView.text = getString(R.string.pke_remote_sending, actionLabel(action))
        render()
        val app = applicationContext
        val raw = bikeRaw
        Thread({
            val res = try {
                PkeRemote.send(app, action, raw)
            } catch (_: Exception) {
                PkeRemote.Result(ok = false, failure = PkeRemote.Failure.NO_LINK)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                busy = false
                statusView.text = resultText(action, res)
                render()
            }
        }, "pke-remote").start()
    }

    private fun actionLabel(action: PkeRemote.Action): String = getString(
        when (action) {
            PkeRemote.Action.UNLOCK -> R.string.pke_remote_unlock
            PkeRemote.Action.LOCK -> R.string.pke_remote_lock
            PkeRemote.Action.SEAT -> R.string.pke_remote_seat
            PkeRemote.Action.FUEL -> R.string.pke_remote_fuel
        },
    )

    private fun resultText(action: PkeRemote.Action, res: PkeRemote.Result): String {
        if (res.ok) {
            val done = getString(
                when (action) {
                    PkeRemote.Action.UNLOCK -> R.string.pke_remote_done_unlock
                    PkeRemote.Action.LOCK -> R.string.pke_remote_done_lock
                    PkeRemote.Action.SEAT -> R.string.pke_remote_done_seat
                    PkeRemote.Action.FUEL -> R.string.pke_remote_done_fuel
                },
            )
            return res.volts?.let { "$done · ${"%.1f".format(it)} V" } ?: done
        }
        return getString(
            when (res.failure) {
                PkeRemote.Failure.NO_CODE, PkeRemote.Failure.BAD_CODE_LENGTH -> R.string.pke_remote_err_code
                PkeRemote.Failure.NO_KEY -> R.string.pke_remote_not_set
                PkeRemote.Failure.KEYSTORE_ERROR -> R.string.pke_remote_err_keystore
                PkeRemote.Failure.NO_PERMISSION -> R.string.pke_need_nearby
                PkeRemote.Failure.BLUETOOTH_OFF -> R.string.pke_bt_off
                PkeRemote.Failure.NOT_FOUND, PkeRemote.Failure.NO_LINK -> R.string.pke_fail_not_found
                PkeRemote.Failure.NO_CHALLENGE -> R.string.pke_remote_err_no_challenge
                PkeRemote.Failure.WRITE_FAILED, PkeRemote.Failure.NO_REPLY -> R.string.pke_remote_err_no_reply
                PkeRemote.Failure.REJECTED -> R.string.pke_remote_err_rejected
                null -> R.string.pke_remote_err_no_reply
            },
        )
    }

    private fun launchQrScan() {
        qrLauncher.launch(Intent(this, QrScanActivity::class.java).putExtra(QrScanActivity.EXTRA_PKE_MODE, true))
    }

    private fun showSetupDialog(prefillPke: String? = null, prefillMcu: String? = null) {
        val pad = dp(24)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(8), pad, dp(8))
        }
        fun field(labelRes: Int, hintRes: Int, inputType: Int, maxLen: Int, prefill: String = ""): EditText {
            val input = EditText(this).apply {
                id = View.generateViewId()
                this.inputType = inputType
                filters = arrayOf(InputFilter.LengthFilter(maxLen))
                setHint(hintRes)
                if (prefill.isNotEmpty()) {
                    setText(prefill)
                    setSelection(text.length)
                }
            }
            wrap.addView(TextView(this).apply {
                setText(labelRes)
                textSize = 14f
                setTextColor(getColor(R.color.text_secondary))
                labelFor = input.id
                setPadding(0, dp(10), 0, dp(4))
            })
            wrap.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return input
        }

        val pkeInput = field(
            R.string.pke_remote_field_pke,
            R.string.pke_remote_hint_pke,
            InputType.TYPE_CLASS_NUMBER,
            20,
            prefillPke ?: PkeBattery.code(this, bikeRaw),
        )
        val mcuInput = field(
            R.string.pke_remote_field_mcu,
            R.string.pke_remote_hint_hex32,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            40,
            prefillMcu.orEmpty(),
        )
        val masterInput = field(
            R.string.pke_remote_field_master,
            R.string.pke_remote_hint_master,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            24,
        )
        wrap.addView(TextView(this).apply {
            setText(R.string.pke_remote_or_base)
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(14), 0, dp(2))
        })
        val baseInput = field(
            R.string.pke_remote_field_base,
            R.string.pke_remote_hint_hex32,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            40,
        )

        val scroll = ScrollView(this).apply { addView(wrap) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pke_remote_setup_title)
            .setMessage(R.string.pke_remote_setup_dialog_body)
            .setView(scroll)
            .setPositiveButton(R.string.dest_save, null)
            .setNeutralButton(R.string.pke_remote_scan_qr) { _, _ -> launchQrScan() }
            .setNegativeButton(R.string.dash_cancel, null)
            .show()

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val pke = PkeBattery.cleanCode(pkeInput.text.toString())
            if (pke.length != 15) {
                pkeInput.error = getString(R.string.pke_remote_err_code)
                return@setOnClickListener
            }
            val mcuText = mcuInput.text.toString().trim()
            val masterText = masterInput.text.toString()
            val baseText = baseInput.text.toString().trim()
            val usedPair = mcuText.isNotEmpty() || masterText.isNotEmpty()
            val usedBase = baseText.isNotEmpty()

            if (usedPair && usedBase) {
                baseInput.error = getString(R.string.pke_remote_err_choose_one)
                return@setOnClickListener
            }
            if (!usedPair && !usedBase) {
                mcuInput.error = getString(R.string.pke_remote_err_key_missing)
                return@setOnClickListener
            }

            val baseKey: ByteArray? = if (usedBase) {
                PkeRemote.parseHex16(baseText).also {
                    if (it == null) baseInput.error = getString(R.string.pke_remote_err_hex32)
                }
            } else {
                val mcuOk = PkeRemote.parseHex16(mcuText) != null
                if (!mcuOk) {
                    mcuInput.error = getString(R.string.pke_remote_err_hex32)
                    null
                } else if (masterText.length != 16 || masterText.any { it.code !in 0x20..0x7E }) {
                    masterInput.error = getString(R.string.pke_remote_err_master)
                    null
                } else {
                    PkeRemote.deriveBaseKey(mcuText, masterText)
                }
            }
            if (baseKey == null) return@setOnClickListener

            val saved = try {
                PkeRemote.saveBaseKey(this, baseKey, bikeRaw)
            } finally {
                baseKey.fill(0)
            }
            if (!saved) {
                Toast.makeText(this, R.string.pke_remote_err_keystore, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            PkeBattery.setCode(this, pke, bikeRaw)
            mcuInput.text?.clear()
            masterInput.text?.clear()
            baseInput.text?.clear()
            dialog.dismiss()
            Toast.makeText(this, R.string.pke_remote_saved, Toast.LENGTH_SHORT).show()
            render(resetStatus = true)
        }
    }

    private fun confirmRemoveKey() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pke_remote_remove_title)
            .setMessage(R.string.pke_remote_remove_body)
            .setPositiveButton(R.string.dest_clear) { _, _ ->
                PkeRemote.clearKey(this, bikeRaw)
                Toast.makeText(this, R.string.pke_remote_removed, Toast.LENGTH_SHORT).show()
                render(resetStatus = true)
            }
            .setNegativeButton(R.string.dash_cancel, null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_BIKE_RAW = "bike_raw"
        private const val EXTRA_BIKE_NAME = "bike_name"

        fun start(ctx: Context, bikeRaw: String? = null, bikeName: String? = null) {
            val i = Intent(ctx, PkeRemoteActivity::class.java)
            if (bikeRaw != null) i.putExtra(EXTRA_BIKE_RAW, bikeRaw)
            if (bikeName != null) i.putExtra(EXTRA_BIKE_NAME, bikeName)
            ctx.startActivity(i)
        }
    }
}
