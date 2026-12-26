// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Choose the picture of the "Photo" design and which part of it shows. Nothing changes on the dash until "Use". */
class PhotoActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var design: DashDesign.Loaded
    private var picture: Bitmap? = null
    private var frame = DashPhoto.Frame()
    /** [picture] was just picked, and isn't the one in use yet. */
    private var new = false
    private var drawing = false
    private var again = false
    private val size by lazy { dashSize(this) }

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) take(uri) else if (picture == null) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_photo, getString(R.string.photo_title))
        new = savedInstanceState?.getBoolean("new") ?: false
        frame = savedInstanceState?.let { DashPhoto.Frame(it.getFloat("x"), it.getFloat("y"), it.getFloat("zoom")) } ?: DashPhoto.frame(this)
        findViewById<View>(R.id.photo_pick).setOnClickListener { pick() }
        findViewById<View>(R.id.photo_use).setOnClickListener { use() }
        findViewById<View>(R.id.photo_remove).setOnClickListener {
            DashPhoto.remove(this)
            if (Dashboard.shown && DashDesign.chosen(this) == DashPhoto.ID) Dashboard.changeDesign(this, DashPhoto.ID)
            finish()
        }
        gestures()
        render()
        io.execute {
            design = DashDesign.load(this, DashPhoto.ID)
            val b = if (new) DashPhoto.loadPending(this) else DashPhoto.load(this)?.bitmap
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (picture == null) picture = b
                render()
                if (picture == null && savedInstanceState == null) pick()
            }
        }
    }

    private fun pick() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    private fun take(uri: Uri) = io.execute {
        val b = try { DashPhoto.take(this, uri) } catch (e: Exception) { LogBus.log("[DASHBOARD] picture not readable: ${e.javaClass.simpleName}"); null } catch (_: OutOfMemoryError) { null }
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (b == null) { Toast.makeText(this, R.string.photo_unreadable, Toast.LENGTH_LONG).show(); if (picture == null) finish(); return@runOnUiThread }
            picture = b
            frame = DashPhoto.Frame()
            new = true
            render()
        }
    }

    private fun use() {
        if (picture == null) { pick(); return }
        try { DashPhoto.keep(this, frame) } catch (e: Exception) {
            LogBus.log("[DASHBOARD] picture not saved: $e")
            Toast.makeText(this, R.string.photo_unreadable, Toast.LENGTH_LONG).show()
            return
        }
        new = false
        Dashboard.changeDesign(this, DashPhoto.ID)
        finish()
    }

    /** As the dash shows it, with invented readings. One at a time, and once more for what was moved meanwhile. */
    private fun render() {
        findViewById<View>(R.id.photo_use).isEnabled = picture != null
        findViewById<View>(R.id.photo_remove).visibility = if (DashPhoto.exists(this)) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.photo_hint).setText(R.string.photo_hint)
        findViewById<TextView>(R.id.photo_pick).setText(if (picture == null) R.string.photo_pick else R.string.photo_change)
        if (drawing) { again = true; return }
        drawing = true
        val b = picture; val f = frame
        io.execute {
            val out = try {
                if (!::design.isInitialized) design = DashDesign.load(this, DashPhoto.ID)
                val plain = DashDesign.Loaded(design.pack, design.bitmaps)
                Dashboard.Renderer(applicationContext, if (b != null) DashDesign.over(plain, DashPhoto.Photo(b, f)) else plain).example(size.first, size.second)
            } catch (e: Exception) { LogBus.log("[DASHBOARD] no preview of the picture: $e"); null }
            runOnUiThread {
                drawing = false
                if (isDestroyed) return@runOnUiThread
                out?.let { findViewById<ImageView>(R.id.photo_view).setImageBitmap(it) }
                if (again) { again = false; render() }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")   // framing is by touch; "Use" works without it
    private fun gestures() {
        val view = findViewById<ImageView>(R.id.photo_view)
        fun move(dx: Float, dy: Float, by: Float) {
            val b = picture ?: return
            val k = size.first / view.width.coerceAtLeast(1).toFloat()      // screen to dash pixels
            frame = DashPhoto.move(b.width, b.height, size.first, size.second, frame, dx * k, dy * k, by)
            render()
        }
        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { move(0f, 0f, d.scaleFactor); return true }
        })
        var x = 0f; var y = 0f; var fingers = 0
        view.setOnTouchListener { v, e ->
            v.parent.requestDisallowInterceptTouchEvent(true)
            pinch.onTouchEvent(e)
            // The middle of the fingers; a finger more or less must not make it jump.
            val leaving = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
            val on = (0 until e.pointerCount).filter { it != leaving }
            val mx = on.map { e.getX(it) }.average().toFloat(); val my = on.map { e.getY(it) }.average().toFloat()
            if (e.actionMasked == MotionEvent.ACTION_MOVE && on.size == fingers) move(mx - x, my - y, 1f)
            x = mx; y = my; fingers = on.size
            true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("new", new)
        outState.putFloat("x", frame.x); outState.putFloat("y", frame.y); outState.putFloat("zoom", frame.zoom)
    }

    override fun onDestroy() {
        if (isFinishing) DashPhoto.dropPending(this)
        io.shutdown()
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) = ctx.startActivity(Intent(ctx, PhotoActivity::class.java))

        /** The shape of the rider's dash, as far as it is known, at a size that is quick to draw. */
        internal fun dashSize(ctx: Context): Pair<Int, Int> {
            val qr = BikeMemory.lastQr(ctx)
            val (w, h) = AaVideoBridge.pipeline?.canvasSize() ?: DashMemory.get(ctx, qr?.ssid) ?: KnownDashes.panelFor(qr?.modelId, ctx) ?: (960 to 400)
            return sized(w, h)
        }

        internal fun sized(w: Int, h: Int): Pair<Int, Int> {
            val k = 800f / maxOf(w, h).coerceAtLeast(1)
            return (w * k).toInt().coerceAtLeast(2) to (h * k).toInt().coerceAtLeast(2)
        }
    }
}
