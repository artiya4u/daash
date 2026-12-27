// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import java.io.File

/**
 * The rider's own picture behind the "Photo" design. A small copy is kept in the app's own files, without where or when it
 * was taken; it never leaves the phone. It covers the whole dash, and is darkened behind the figures only as much as it needs.
 */
internal object DashPhoto {
    const val ID = "photo"
    private const val FILE = "dash_photo.jpg"
    private const val PENDING = "dash_photo_new.jpg"
    private const val PREFS = "dash_photo"
    /** Longest side of the copy: enough for the widest dash, framed closer too. */
    private const val MAX_SIDE = 1920
    const val MAX_ZOOM = 4f

    /** Which part shows: the middle of it, 0..1 across and down the picture, and how much closer than just covering the dash. */
    data class Frame(val x: Float = 0.5f, val y: Float = 0.5f, val zoom: Float = 1f)
    class Photo(val bitmap: Bitmap, val frame: Frame)

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)
    private fun pending(ctx: Context) = File(ctx.applicationContext.filesDir, PENDING)
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun exists(ctx: Context) = file(ctx).exists()
    fun frame(ctx: Context) = prefs(ctx).let { Frame(it.getFloat("x", 0.5f), it.getFloat("y", 0.5f), it.getFloat("zoom", 1f)) }
    /** Another one for every change: what was drawn before is out of date. */
    fun version(ctx: Context): Int = prefs(ctx).getInt("version", 0)

    fun load(ctx: Context): Photo? = open(file(ctx))?.let { Photo(it, frame(ctx)) }
    fun loadPending(ctx: Context): Bitmap? = open(pending(ctx))
    private fun open(f: File): Bitmap? = if (!f.exists()) null else try { BitmapFactory.decodeFile(f.path) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    /** A small upright copy of the picked picture, not in use until [keep]. Slow. Throws if it isn't a picture. */
    fun take(ctx: Context, uri: Uri): Bitmap {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = MAX_SIDE.toFloat() / maxOf(info.size.width, info.size.height)
            if (k < 1f) d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
        pending(ctx).outputStream().use { check(b.compress(Bitmap.CompressFormat.JPEG, 92, it)) { "not saved" } }
        return b
    }

    /** What was taken (if anything was) is the picture from now on, framed like this. */
    fun keep(ctx: Context, frame: Frame) {
        val new = pending(ctx)
        if (new.exists()) check(new.renameTo(file(ctx))) { "not saved" }
        prefs(ctx).edit().putFloat("x", frame.x).putFloat("y", frame.y).putFloat("zoom", frame.zoom).putInt("version", version(ctx) + 1).commit()
        DashDesign.forget()
    }

    fun dropPending(ctx: Context) { pending(ctx).delete() }

    fun remove(ctx: Context) {
        file(ctx).delete(); dropPending(ctx)
        prefs(ctx).edit().remove("x").remove("y").remove("zoom").putInt("version", version(ctx) + 1).commit()
        DashDesign.forget()
    }

    // ── geometry and light (pure, unit-tested)

    /** The part of a [pw]×[ph] picture that covers a [w]×[h] dash: left, top, width, height. Never beyond its edges. */
    fun crop(pw: Int, ph: Int, w: Int, h: Int, f: Frame): FloatArray {
        val k = maxOf(w / pw.toFloat(), h / ph.toFloat()) * f.zoom.coerceIn(1f, MAX_ZOOM)
        val cw = minOf(w / k, pw.toFloat()); val ch = minOf(h / k, ph.toFloat())
        return floatArrayOf((f.x * pw - cw / 2).coerceIn(0f, pw - cw), (f.y * ph - ch / 2).coerceIn(0f, ph - ch), cw, ch)
    }

    /** [f] dragged by ([dx], [dy]) dash pixels and zoomed by [by], held where it still covers the dash. */
    fun move(pw: Int, ph: Int, w: Int, h: Int, f: Frame, dx: Float, dy: Float, by: Float): Frame {
        val zoom = (f.zoom * by).coerceIn(1f, MAX_ZOOM)
        val now = crop(pw, ph, w, h, f)
        val moved = Frame((now[0] + now[2] / 2 - dx * now[2] / w) / pw, (now[1] + now[3] / 2 - dy * now[3] / h) / ph, zoom)
        val c = crop(pw, ph, w, h, moved)
        return Frame((c[0] + c[2] / 2) / pw, (c[1] + c[3] / 2) / ph, zoom)
    }

    /**
     * How much black (0..1) white figures need over a ground this bright (0..1, as stored). Enough for a contrast of 6 to
     * 1, as it has to be read in the sun; a little in any case, so the figures stand out from the picture.
     */
    fun shade(bright: Float): Float = maxOf(0.2f, 1f - 0.385f / bright.coerceAtLeast(0.01f)).coerceAtMost(0.65f)

    // ── drawing

    /** Darker at night, for the eyes. */
    private const val NIGHT = 0.25f

    /** The picture over all of [b], ready for the figures of a design placed by [fit]. */
    fun paint(b: Bitmap, photo: Photo, fit: DashFit, day: Boolean) {
        val c = Canvas(b)
        val w = b.width; val h = b.height
        val s = crop(photo.bitmap.width, photo.bitmap.height, w, h, photo.frame)
        val src = Rect(s[0].toInt(), s[1].toInt(), (s[0] + s[2]).toInt().coerceAtLeast(s[0].toInt() + 1), (s[1] + s[3]).toInt().coerceAtLeast(s[1].toInt() + 1))
        c.drawBitmap(photo.bitmap, src, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        if (!day) c.drawColor(Color.argb((NIGHT * 255).toInt(), 0, 0, 0))
        // Where the figures are: the time at the top right, the rest in the lower part.
        val small = Bitmap.createScaledBitmap(b, 80, 34, true)
        fun row(design: Float) = ((fit.dy + design * fit.ky) / h * small.height).toInt().coerceIn(0, small.height - 1)
        val top = shade(bright(small, 60, 80, row(0f), row(84f)))
        val low = shade(maxOf(bright(small, 0, 80, row(226f), row(300f)), bright(small, 0, 36, row(130f), row(212f))))
        small.recycle()
        // Worked out coarsely and drawn large: the edges come out soft.
        val mw = 160; val mh = (mw * h / w).coerceAtLeast(2)
        val mask = IntArray(mw * mh) { i ->
            val x = ((i % mw + 0.5f) / mw * w - fit.dx) / fit.kx
            val y = ((i / mw + 0.5f) / mh * h - fit.dy) / fit.ky
            Color.argb((shadeAt(x, y, top, low) * 255).toInt(), 0, 0, 0)
        }
        val m = Bitmap.createBitmap(mask, mw, mh, Bitmap.Config.ARGB_8888)
        c.drawBitmap(m, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        m.recycle()
    }

    /**
     * How much black at ([x], [y]) of the design: [top] behind the time, [low] behind the speed and the row at the bottom.
     * Soft and round, in the corners and low along the bottom only: the middle and the top are the rider's picture as it
     * is. The same as in design.js, for the design's own background.
     */
    fun shadeAt(x: Float, y: Float, top: Float, low: Float): Float {
        fun soft(v: Float) = v.coerceIn(0f, 1f).let { 1f - it * it * (3 - 2 * it) }
        fun round(cx: Float, cy: Float, rx: Float, ry: Float) = soft((kotlin.math.hypot((x - cx) / rx, (y - cy) / ry) - 0.35f) / 0.65f)
        val time = round(720f, 30f, 200f, 100f)
        val speed = round(110f, 250f, 350f, 175f)
        val row = soft((240f - y) / 64f)
        return maxOf(top * time, low * maxOf(speed, row))
    }

    /** How bright the brightest tenth of a part is: that is where white would get lost. */
    private fun bright(b: Bitmap, x0: Int, x1: Int, y0: Int, y1: Int): Float {
        val all = ArrayList<Float>()
        for (y in y0..y1) for (x in x0 until x1) b.getPixel(x, y).let { all += (Color.red(it) * 0.299f + Color.green(it) * 0.587f + Color.blue(it) * 0.114f) / 255f }
        all.sort()
        return all[(all.size * 0.9f).toInt().coerceAtMost(all.size - 1)]
    }
}
