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
 * was taken; it never leaves the phone. It covers the whole dash.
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

    // ── geometry (pure, unit-tested)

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

    // ── drawing

    /** Darker at night, for the eyes. */
    private const val NIGHT = 0.25f

    /** The picture over all of [b]. The figures bring their own dark edges (design.js), so it stays as it is. */
    fun paint(b: Bitmap, photo: Photo, day: Boolean) {
        val c = Canvas(b)
        val w = b.width; val h = b.height
        val s = crop(photo.bitmap.width, photo.bitmap.height, w, h, photo.frame)
        val src = Rect(s[0].toInt(), s[1].toInt(), (s[0] + s[2]).toInt().coerceAtLeast(s[0].toInt() + 1), (s[1] + s[3]).toInt().coerceAtLeast(s[1].toInt() + 1))
        c.drawBitmap(photo.bitmap, src, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        if (!day) c.drawColor(Color.argb((NIGHT * 255).toInt(), 0, 0, 0))
    }
}
