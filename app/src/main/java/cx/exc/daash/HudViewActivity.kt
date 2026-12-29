// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import cx.exc.daash.aa.AaInput

/**
 * Full-screen in-app dash: live Android Auto video while connected.
 */
class HudViewActivity : AppCompatActivity() {

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (RemotePad.consume(this, event)) return true
        return super.dispatchKeyEvent(event)
    }

    private lateinit var surface: SurfaceView
    private lateinit var hint: TextView
    private lateinit var titleView: TextView
    private var attached = false
    private var noSessionToastAt = 0L
    private var fullscreen = false
    private lateinit var insetsController: WindowInsetsControllerCompat

    /** All of the buttons in view: beside each other if the phone is on its side, else in two lines. */
    private fun lines() {
        val wide = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val gap = ((if (wide) 12 else 8) * resources.displayMetrics.density).toInt()
        findViewById<android.widget.LinearLayout>(R.id.hud_controls).orientation = if (wide) android.widget.LinearLayout.HORIZONTAL else android.widget.LinearLayout.VERTICAL
        findViewById<View>(R.id.hud_keys).run {
            layoutParams = (layoutParams as android.widget.LinearLayout.LayoutParams).apply { marginStart = if (wide) gap else 0; topMargin = if (wide) 0 else gap }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        lines()
    }

    /** Its bars lie over the dash's picture: always dark. */
    override fun attachBaseContext(newBase: android.content.Context) {
        delegate.localNightMode = androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hud_view)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        surface = findViewById(R.id.hud_surface)
        hint = findViewById(R.id.hud_hint)
        titleView = findViewById(R.id.hud_title)

        insetsController = WindowInsetsControllerCompat(window, findViewById(R.id.hud_root)).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // The last line of buttons stays clear of the phone's own bar.
        val keys = findViewById<View>(R.id.hud_controls)
        val room = keys.paddingBottom; val side = keys.paddingLeft
        ViewCompat.setOnApplyWindowInsetsListener(keys) { v, insets ->
            val bars = insets.getInsets(SafeInsets.BARS)
            v.setPadding(side + bars.left, v.paddingTop, side + bars.right, room + bars.bottom)
            insets
        }
        val topbar = findViewById<View>(R.id.hud_topbar)
        val baseTopPad = topbar.paddingTop
        val baseLeftPad = topbar.paddingLeft
        val baseRightPad = topbar.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(topbar) { v, insets ->
            val bars = insets.getInsets(
                SafeInsets.BARS or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(baseLeftPad + bars.left, baseTopPad + bars.top, baseRightPad + bars.right, v.paddingBottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (fullscreen) setFullscreen(false) else finish()
            }
        })

        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {}
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                val pipe = AaVideoBridge.pipeline
                if (pipe == null) {
                    LogBus.log("[HUD] no AA pipeline — preview will show once Android Auto is live")
                    return
                }
                if (!attached) {
                    pipe.setPreviewSurface(holder.surface, width, height)
                    attached = true
                    LogBus.log("[HUD] preview surface attached ${width}x$height")
                } else {
                    pipe.updatePreviewSize(width, height)
                }
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if (attached) {
                    AaVideoBridge.pipeline?.clearPreviewSurface()
                    attached = false
                    LogBus.log("[HUD] preview surface detached")
                }
            }
        })

        surface.setOnTouchListener { _, e -> onSurfaceTouch(e); true }

        lines()
        for ((id, icon) in listOf(
            R.id.hud_close to R.drawable.ic_x, R.id.hud_theme to R.drawable.ic_moon, R.id.hud_fullscreen to R.drawable.ic_maximize,
            R.id.hud_knob_back to R.drawable.ic_rotate_ccw, R.id.hud_knob_fwd to R.drawable.ic_rotate_cw,
            R.id.hud_left to R.drawable.ic_chevron_left, R.id.hud_right to R.drawable.ic_chevron_right,
            R.id.hud_up to R.drawable.ic_chevron_up, R.id.hud_down to R.drawable.ic_chevron_down, R.id.hud_voice to R.drawable.ic_mic,
        )) (findViewById<View>(id) as? com.google.android.material.button.MaterialButton)?.iconOnly(icon)
        findViewById<View>(R.id.hud_close).setOnClickListener { finish() }
        findViewById<View>(R.id.hud_toggle_controls).setOnClickListener { toggleControls() }
        findViewById<View>(R.id.hud_fullscreen).setOnClickListener { setFullscreen(!fullscreen) }
        findViewById<View>(R.id.hud_theme).setOnClickListener { cycleMapTheme() }

        findViewById<View>(R.id.hud_knob_back).setOnClickListener { scroll(-1) }
        findViewById<View>(R.id.hud_knob_fwd).setOnClickListener { scroll(+1) }
        findViewById<View>(R.id.hud_left).setOnClickListener { key(AaInput.KEY_LEFT) }
        findViewById<View>(R.id.hud_right).setOnClickListener { key(AaInput.KEY_RIGHT) }
        findViewById<View>(R.id.hud_up).setOnClickListener { key(AaInput.KEY_UP) }
        findViewById<View>(R.id.hud_down).setOnClickListener { key(AaInput.KEY_DOWN) }
        findViewById<View>(R.id.hud_ok).setOnClickListener { key(AaInput.KEY_ENTER) }
        findViewById<View>(R.id.hud_back).setOnClickListener { key(AaInput.KEY_BACK) }
        findViewById<View>(R.id.hud_home).setOnClickListener { key(AaInput.KEY_HOME) }
        findViewById<View>(R.id.hud_voice).setOnClickListener {
            ensureMicPermission()
            key(AaInput.KEY_ASSISTANT)
        }
        if (intent.getBooleanExtra(EXTRA_RESULTS, false)) showResults()
    }

    // ── the results of a search, to choose from

    private var results = false
    /** No route is on, so the next one is the one chosen here. */
    private var free = false
    private val lookout = object : Runnable {
        override fun run() {
            if (!NextTurn.guiding) free = true
            else if (free) { finish(); return }
            surface.postDelayed(this, 250L)
        }
    }

    private fun showResults() {
        results = true
        free = !NextTurn.guiding
        PhoneBack.resultsShown()
        titleView.textSize = 16f
        titleView.setText(if (BikeProfileHolder.advertisesScreenTouch) R.string.results_tap else R.string.results_keys)
        findViewById<View>(R.id.hud_controls).visibility = View.VISIBLE
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_RESULTS, false)) showResults()
    }

    override fun onPause() {
        surface.removeCallbacks(lookout)
        if (results && isFinishing) { Dashboard.searchOver(); if (!NextTurn.guiding) NextTurn.name.forgetSearch() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (results) { surface.removeCallbacks(lookout); surface.post(lookout) }
        findViewById<View>(R.id.hud_hint).visibility = if (AaVideoBridge.pipeline != null) View.GONE else View.VISIBLE
    }

    private fun cycleMapTheme() {
        val theme = NightPrefs.cycle(this)
        val on = NightPrefs.isNightNow(this)
        AaVideoBridge.nightSink?.invoke(on)
        val extra = if (theme == MapTheme.AUTO) " (${if (on) "night" else "day"} now)" else ""
        Toast.makeText(this, getString(R.string.setup_toast_map_theme, getString(theme.labelRes)) + extra, Toast.LENGTH_SHORT).show()
    }

    private fun toggleControls() {
        val bar = findViewById<View>(R.id.hud_controls)
        bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        findViewById<View>(R.id.hud_topbar).visibility = if (on) View.GONE else View.VISIBLE
        findViewById<View>(R.id.hud_controls).visibility = if (on) View.GONE else View.VISIBLE
        if (on) {
            insetsController.hide(SafeInsets.BARS)
            Toast.makeText(this, str(R.string.leave_full), Toast.LENGTH_SHORT).show()
        } else {
            insetsController.show(SafeInsets.BARS)
        }
    }

    private fun onSurfaceTouch(e: MotionEvent) {
        if (Dashboard.shown) return   // nothing to press on the dashboard
        val sink = AaVideoBridge.previewTouchSink
        if (sink == null) {
            val now = System.currentTimeMillis()
            if (now - noSessionToastAt > 3000) {
                noSessionToastAt = now
                Toast.makeText(this, str(R.string.connect_first), Toast.LENGTH_SHORT).show()
            }
            return
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                forward(sink, e, e.actionIndex, AaInput.ACTION_DOWN)
            MotionEvent.ACTION_MOVE ->
                for (i in 0 until e.pointerCount) forward(sink, e, i, AaInput.ACTION_MOVE)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                forward(sink, e, e.actionIndex, AaInput.ACTION_UP)
            MotionEvent.ACTION_CANCEL ->
                for (i in 0 until e.pointerCount) forward(sink, e, i, AaInput.ACTION_UP)
        }
    }

    private fun forward(
        sink: (Int, Int, Int, Int) -> Unit,
        e: MotionEvent,
        index: Int,
        action: Int,
    ) {
        val src = mapToSource(e.getX(index), e.getY(index)) ?: return
        sink(action, e.getPointerId(index), src.first, src.second)
    }

    private fun mapToSource(vx: Float, vy: Float): Pair<Int, Int>? {
        val vw = surface.width
        val vh = surface.height
        val sw = BikeProfileHolder.aaUsableWidth
        val sh = BikeProfileHolder.aaUsableHeight
        if (vw == 0 || vh == 0 || sw == 0 || sh == 0) return null

        val srcAspect = sw.toFloat() / sh
        val viewAspect = vw.toFloat() / vh
        val rectW: Int
        val rectH: Int
        if (srcAspect < viewAspect) {
            rectH = vh; rectW = Math.round(vh * srcAspect)
        } else {
            rectW = vw; rectH = Math.round(vw / srcAspect)
        }
        val rectX = (vw - rectW) / 2
        val rectY = (vh - rectH) / 2

        val rx = vx - rectX
        val ry = vy - rectY
        if (rx < 0 || ry < 0 || rx >= rectW || ry >= rectH) return null
        val sx = (rx * sw / rectW).toInt().coerceIn(0, sw - 1)
        val sy = (ry * sh / rectH).toInt().coerceIn(0, sh - 1)
        return sx to sy
    }

    private fun key(code: Int) {
        val sink = AaVideoBridge.keySink
        if (sink == null) {
            Toast.makeText(this, str(R.string.connect_first), Toast.LENGTH_SHORT).show()
        } else {
            sink(code)
        }
    }

    private fun scroll(delta: Int) {
        val sink = AaVideoBridge.scrollSink
        if (sink == null) {
            Toast.makeText(this, str(R.string.connect_first), Toast.LENGTH_SHORT).show()
        } else {
            sink(delta)
        }
    }

    private fun ensureMicPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    companion object {
        private const val REQ_MIC = 72
        private const val EXTRA_RESULTS = "results"

        /** What Google Maps found, on Android Auto's picture. */
        fun results(ctx: android.content.Context) = Intent(ctx, HudViewActivity::class.java).putExtra(EXTRA_RESULTS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
