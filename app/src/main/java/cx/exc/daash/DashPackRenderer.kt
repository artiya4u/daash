// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws a [DashPack] in the 800×416 design space (already scaled by [Dashboard], its only caller), in two passes:
 * [draw] with `still = true` builds the cached layer (pictures, fixed text, gauge tracks, unlit lamps), with
 * `still = false` the live values on top. The JavaScript twin is site/editor/render.js. From RideScreen AA 3.1.
 */
internal object DashPackRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private val fonts = HashMap<String, Typeface>()
    private const val VOLT_LOW = 11.8
    private const val VOLT_WEAK = 12.4
    private const val VOLT_HIGH = 14.9

    /** The bike's full scale for gauges that follow it ([DashPack.Scale]); set by [draw]. */
    private var speedMax = 240
    private var rpmMax = 14_000
    private fun read(d: Dashboard.Data, bind: String) = value(d, bind, speedMax, rpmMax)

    /** Hot, and too hot: a 368G's own light comes on at 110 °C, and its thermostat is fully open at 95. */
    private const val COOLANT_HIGH = 105.0
    private const val COOLANT_TOP = 110.0
    /** The bike's own light counts only over an engine that is hot: it hasn't been seen on yet. */
    private const val COOLANT_WARN_FROM = 100.0
    private fun tooHot(d: Dashboard.Data) = d.coolant.let { it != null && (it >= COOLANT_TOP || d.coolantWarn && it >= COOLANT_WARN_FROM) }

    /**
     * Close to the bike's limit, as part of its gauge: from 5/6 (at the revs of its peak power, [BikeScale]) and from 11/12.
     * On a 368G 7,500 and 8,250 rpm, 150 and 165 km/h; the rider's own gauges move them.
     */
    private const val HIGH = 5 / 6.0
    private const val TOP = 11 / 12.0
    private fun high(v: Double?, max: Int) = v?.takeIf { it >= max * HIGH && it < max * TOP }
    private fun top(v: Double?, max: Int) = v?.takeIf { it >= max * TOP }

    private fun top(l: DashPack.Layer, own: Double) = DashPack.maxOf(own, l.scale, speedMax, rpmMax)

    fun draw(
        ctx: Context, c: Canvas, inst: DashDesign.Loaded, d: Dashboard.Data, day: Boolean, still: Boolean,
        speedMax: Int = 240, rpmMax: Int = 14_000,
    ) {
        this.speedMax = speedMax
        this.rpmMax = rpmMax
        for (layer in inst.pack.layers(day)) {
            val turn = layer.turn
            if (turn != null) { c.save(); c.rotate(turn.deg, turn.x, turn.y) }
            try {
                when (layer) {
                    is DashPack.Layer.Image -> if (still) image(c, inst, layer)
                    is DashPack.Layer.Text -> if (still != layer.live) text(ctx, c, layer, d)
                    is DashPack.Layer.Arc -> arc(c, layer, d, still)
                    is DashPack.Layer.Bar -> bar(c, inst, layer, d, still)
                    is DashPack.Layer.Needle -> if (!still) needle(c, inst, layer, d)
                    is DashPack.Layer.Lamps -> lamps(c, inst, layer, d, still)
                    is DashPack.Layer.Ticks -> if (still != layer.live && (layer.bind == null || read(d, layer.bind) != null)) ticks(ctx, c, layer)
                    is DashPack.Layer.GroupList -> if (!still) groupList(c, inst, layer)
                    // The picture itself is put there by the compositor (AaWindowLayout.packScreen); here only its ground.
                    is DashPack.Layer.Screen -> if (still) { reset(); paint.color = layer.color; c.drawRect(layer.x, layer.y, layer.x + layer.w, layer.y + layer.h, paint) }
                }
            } catch (_: Exception) {
                // One bad layer (a picture that went missing…) must not take the whole dash down.
            } finally {
                if (turn != null) c.restore()
            }
        }
    }

    /**
     * A dash of a very different shape than the design still shows it centred ([DashFit]). Instead of plain bars, the sides carry on the
     * pack's full background: its outer edge (a 3% strip) stretched over the bar and softened through a tiny
     * bitmap, so sky, sea or snow just continue. Static pass, real canvas pixels.
     */
    fun bleed(c: Canvas, inst: DashDesign.Loaded, w: Int, h: Int, day: Boolean, fit: DashFit) {
        val dx = fit.dx
        val dy = fit.dy
        if (dx < 1f && dy < 1f) return
        val bg = with(DashPack) { inst.pack.backdrop(day) } ?: return
        val src = bitmap(inst, bg.src) ?: return
        // The part of the picture inside the design space (a background framed in the editor can be larger).
        val kx = src.width / bg.w; val ky = src.height / bg.h
        val vx0 = ((0f - bg.x) * kx).toInt().coerceIn(0, src.width - 1)
        val vy0 = ((0f - bg.y) * ky).toInt().coerceIn(0, src.height - 1)
        val vx1 = ((DashPack.W - bg.x) * kx).toInt().coerceIn(vx0 + 1, src.width)
        val vy1 = ((fit.height - bg.y) * ky).toInt().coerceIn(vy0 + 1, src.height)
        val sw = ((vx1 - vx0) * .03f).toInt().coerceAtLeast(1)
        val sh = ((vy1 - vy0) * .03f).toInt().coerceAtLeast(1)
        fun strip(x: Int, y: Int, sw0: Int, sh0: Int, dst: RectF) {
            val part = Bitmap.createBitmap(src, x, y, sw0, sh0)
            val small = Bitmap.createScaledBitmap(part, if (sw0 < sh0) 2 else 24, if (sw0 < sh0) 24 else 2, true)
            reset()
            c.drawBitmap(small, null, dst, paint)
            small.recycle(); if (part !== src) part.recycle()
        }
        val top = dy; val bottom = dy + fit.height * fit.ky
        if (dx >= 1f) {
            strip(vx0, vy0, sw, vy1 - vy0, RectF(0f, top, dx + 1f, bottom))
            strip(vx1 - sw, vy0, sw, vy1 - vy0, RectF(w - dx - 1f, top, w.toFloat(), bottom))
        }
        if (dy >= 1f) {
            strip(vx0, vy0, vx1 - vx0, sh, RectF(0f, 0f, w.toFloat(), dy + 1f))
            strip(vx0, vy1 - sh, vx1 - vx0, sh, RectF(0f, h - dy - 1f, w.toFloat(), h.toFloat()))
        }
    }

    /**
     * What [draw] would paint in its live pass, as text: the same as last time means nothing to redraw. Only what these
     * layers show, as finely as it can be seen, so a reading the design doesn't use, or a change too small to see,
     * costs nothing.
     */
    fun signature(layers: List<DashPack.Layer>, d: Dashboard.Data, speedMax: Int, rpmMax: Int): String = buildString {
        for (l in layers) {
            val bind = DashPack.bindOf(l) ?: continue
            val v = value(d, bind, speedMax, rpmMax)
            fun f(min: Double, max: Double) = DashPack.fraction(v, min, DashPack.maxOf(max, l.scale, speedMax, rpmMax))
            when (l) {
                is DashPack.Layer.Text -> append(if (bind == "road") d.road else if (v == null) null else DashPack.format(bind, v, l.decimals, l.div, ""))
                is DashPack.Layer.Arc -> append(f(l.min, l.max)?.let { Math.round(it * l.sweep * 2) })                       // half degrees
                is DashPack.Layer.Needle -> append(f(l.min, l.max)?.let { Math.round(it * l.sweep * 2) })
                is DashPack.Layer.Bar -> append(f(l.min, l.max)?.let { Math.round(DashPack.stepped(it, l.steps) * maxOf(l.w, l.h)) })
                is DashPack.Layer.Lamps -> append(DashPack.litCount(f(l.min, l.max), l.items.size))
                else -> append(v != null)
            }
            append('|')
        }
    }

    /** Rolling downhill hardly uses any: no more than two digits, as on any dash. */
    private fun kmPerL(l100: Double?): Double? = l100?.takeIf { it > 0 }?.let { (100 / it).coerceAtMost(99.9) }

    /** The reading a layer is bound to; null when there is none right now. */
    fun value(d: Dashboard.Data, bind: String, speedMax: Int = 240, rpmMax: Int = 14_000): Double? = when (bind) {
        "speed" -> d.speedKmh
        "rpm" -> d.rpm
        "coolant" -> d.coolant
        // The same throttle the built-in designs show: the relative one (PID 0x45, scaled by ThrottleScale);
        // PID 0x11 is no longer asked for, so d.throttle is only a fallback.
        "throttle" -> d.relativeThrottle ?: d.throttle
        "volt" -> d.volt
        "load" -> d.load
        "intake" -> d.intake
        "baro" -> d.baro
        "absolute_load" -> d.absoluteLoad
        "relative_throttle" -> d.relativeThrottle
        // The bike's own cluster: its odometer and trip, fuel bars out of 8, L/100 km (or km/L), tyres in psi and °C.
        "odo" -> d.odoKm
        "trip_bike" -> d.tripBikeKm
        "fuel" -> d.fuelBars?.toDouble()
        "econ" -> d.econL100
        // Like the 368G's own dash: the average standing still, how it is doing right now while riding.
        "econ_kml" -> kmPerL(if (d.bikeRiding) d.econNowL100 else d.econL100)
        "tpms_front" -> d.tpmsFrontPsi
        "tpms_rear" -> d.tpmsRearPsi
        "tpms_front_t" -> d.tpmsFrontTempC
        "tpms_rear_t" -> d.tpmsRearTempC
        "gear" -> d.gear?.toDouble()
        "engine_on" -> if (d.engineOn == true) 1.0 else null
        "clock" -> d.clockMs?.let { ms ->
            val cal = Calendar.getInstance().apply { timeInMillis = ms }
            (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)).toDouble()
        }
        "trip_km" -> d.tripKm
        "avg_kmh" -> d.avgKmh
        "max_kmh" -> d.maxKmh
        "phone_battery" -> d.phoneBatteryPct?.toDouble()
        "altitude" -> d.altitudeM
        "heading" -> d.headingDeg
        "next_turn_m" -> d.nextTurnM?.toDouble()
        "ride_min" -> d.rideMin?.toDouble()
        "stopped_min" -> d.stoppedMin?.toDouble()
        "volt_low" -> d.voltLow
        "volt_high" -> d.voltHigh
        "phone_temp" -> d.phoneTempC
        "gps_m" -> d.gpsM?.toDouble()
        "sunset" -> d.sunsetMin?.toDouble()
        "daylight" -> d.daylightMin?.toDouble()
        "day_km" -> d.dayKm
        // The turn: which one (NextTurn.Kind, 1 to 8), and how far, in metres or in km so each has its own unit.
        "turn" -> d.nextTurn?.toDouble()
        "turn_near" -> d.nextTurn?.takeIf { (d.nextTurnM ?: 0) < 1000 }?.toDouble()
        "turn_near_m", "turn_m" -> d.nextTurnM?.takeIf { it < 1000 }?.let { it / 10 * 10.0 }
        "turn_km" -> d.nextTurnM?.takeIf { it >= 1000 }?.let { it / 1000.0 }
        "turn_exit" -> d.turnExit?.toDouble()
        "turn_near_exit" -> d.turnExit?.takeIf { (d.nextTurnM ?: 0) < 1000 }?.toDouble()
        // The last 500 m: the bar that empties.
        "turn_soon" -> d.nextTurnM?.takeIf { it <= 500 }?.toDouble()
        // Only while there is a route.
        "speed_nav" -> if (d.nextTurn != null) d.speedKmh else null
        "gear_nav" -> if (d.nextTurn != null) d.gear?.toDouble() else null
        "clock_nav" -> if (d.nextTurn != null) value(d, "clock") else null
        // Only while the bike gives its revs: a rev counter has taken the clock's place.
        "clock_revs" -> if (d.rpm != null) value(d, "clock") else null
        // The bike's battery in the colour of its state: empty or overcharged, weak, fine.
        "volt_red" -> d.volt?.takeIf { it < VOLT_LOW || it > VOLT_HIGH }
        "volt_yellow" -> d.volt?.takeIf { it >= VOLT_LOW && it < VOLT_WEAK }
        "volt_green" -> d.volt?.takeIf { it in VOLT_WEAK..VOLT_HIGH }
        "speed_high" -> high(d.speedKmh, speedMax)
        "speed_top" -> top(d.speedKmh, speedMax)
        "rpm_high" -> high(d.rpm, rpmMax)
        "rpm_top" -> top(d.rpm, rpmMax)
        "coolant_high" -> d.coolant?.takeIf { it >= COOLANT_HIGH && !tooHot(d) }
        "coolant_top" -> d.coolant?.takeIf { tooHot(d) }
        // What needs doing something about.
        "tpms_front_low" -> d.tpmsFrontPsi?.takeIf { d.tpmsFrontWarn }   // the bike knows what each tyre needs
        "tpms_rear_low" -> d.tpmsRearPsi?.takeIf { d.tpmsRearWarn }
        "phone_low" -> if (d.phoneLow) d.phoneBatteryPct?.toDouble() else null
        "bike_low" -> if ((d.volt ?: 99.0) < VOLT_LOW) 1.0 else null
        "alert" -> if ((d.volt ?: 99.0) < VOLT_LOW) 2.0 else if (d.phoneLow) 1.0 else null
        "break_due" -> d.rideMin?.takeIf { it >= 90 }?.toDouble()
        "daylight_low" -> d.daylightMin?.takeIf { it <= 60 }?.toDouble()
        else -> null
    }

    /** Group rides are not in this app: the layer shows its "no group" picture. */
    private fun groupList(c: Canvas, inst: DashDesign.Loaded, l: DashPack.Layer.GroupList) {
        val bmp = l.empty?.let { bitmap(inst, it) } ?: return
        reset(); rect.set(l.x, l.y, l.x + l.w, l.y + l.h); c.drawBitmap(bmp, null, rect, paint)
    }

    private fun reset() {
        paint.reset()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
    }

    private fun withAlpha(color: Int, a: Float): Int {
        val ca = (color ushr 24) and 0xFF
        return (color and 0x00FFFFFF) or (((ca * a).toInt().coerceIn(0, 255)) shl 24)
    }

    private fun bitmap(inst: DashDesign.Loaded, name: String): Bitmap? = inst.bitmaps[name]

    // ── layers ──────────────────────────────────────────────────────────────────────────────

    private fun image(c: Canvas, inst: DashDesign.Loaded, l: DashPack.Layer.Image) {
        val bmp = bitmap(inst, l.src) ?: return
        reset()
        paint.alpha = (l.alpha * 255).toInt()
        rect.set(l.x, l.y, l.x + l.w, l.y + l.h)
        c.drawBitmap(bmp, null, rect, paint)
    }

    private fun font(ctx: Context, name: String): Typeface = fonts.getOrPut(name) {
        val id = when (name) {
            "share-tech-mono" -> R.font.share_tech_mono
            // Pack format names, drawn with the app's own font.
            "archivo-semibold" -> R.font.aun_sans_semibold
            "barlow-bold" -> R.font.barlow_condensed_bold
            "archivo-medium" -> R.font.aun_sans_medium
            "archivo-regular" -> R.font.aun_sans_regular
            else -> R.font.aun_sans_bold
        }
        try { ResourcesCompat.getFont(ctx, id) } catch (_: Exception) { null } ?: Typeface.DEFAULT_BOLD
    }

    private fun text(ctx: Context, c: Canvas, l: DashPack.Layer.Text, d: Dashboard.Data) {
        val v = l.bind?.let { read(d, it) }
        val main = l.literal ?: if (l.bind == "road") d.road ?: l.missing else DashPack.format(l.bind!!, v, l.decimals, l.div, l.missing)
        val unit = if (l.literal == null && v != null) l.unit else ""
        if (main.isEmpty()) return
        val face = font(ctx, l.font)
        // Measured left to right (value, then unit at its own size); the whole run is placed by [align].
        fun setup(size: Float) {
            reset()
            paint.typeface = face
            paint.textSize = size
            paint.textSkewX = l.skew
            paint.letterSpacing = l.spacing
            paint.textAlign = Paint.Align.LEFT
        }
        var size = l.size
        var uSize = l.unitSize ?: l.size
        setup(size); var wMain = paint.measureText(main)
        setup(uSize); var wUnit = if (unit.isEmpty()) 0f else paint.measureText(unit)
        l.maxWidth?.let { max ->
            if (wMain + wUnit > max) {
                val k = max / (wMain + wUnit)
                size *= k; uSize *= k; wMain *= k; wUnit *= k
            }
        }
        val total = wMain + wUnit
        val x0 = when (l.align) {
            DashPack.Align.LEFT -> l.x
            DashPack.Align.CENTER -> l.x - total / 2f
            DashPack.Align.RIGHT -> l.x - total
        }
        fun run(prepare: (size: Float) -> Unit) {
            setup(size); prepare(size); c.drawText(main, x0, l.y, paint)
            if (unit.isNotEmpty()) { setup(uSize); prepare(uSize); c.drawText(unit, x0 + wMain, l.y, paint) }
        }
        val hasFill = l.color != null || l.gradient != null
        l.glow?.let { g ->
            run {
                paint.color = withAlpha(g.color, l.alpha)
                paint.maskFilter = BlurMaskFilter(g.radius, BlurMaskFilter.Blur.NORMAL)
                if (!hasFill && l.stroke != null) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = l.stroke.width + 2f
                    paint.strokeJoin = Paint.Join.ROUND
                }
            }
        }
        // The pack format allows gradients; this app draws flat colours only: the first of the list.
        if (hasFill) run { paint.color = withAlpha(l.gradient?.get(0) ?: l.color!!, l.alpha) }
        l.stroke?.let { st ->
            run {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = st.width
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = withAlpha(st.color, l.alpha)
            }
        }
    }

    private fun arc(c: Canvas, l: DashPack.Layer.Arc, d: Dashboard.Data, still: Boolean) {
        rect.set(l.cx - l.r, l.cy - l.r, l.cx + l.r, l.cy + l.r)
        val cap = if (l.round) Paint.Cap.ROUND else Paint.Cap.BUTT
        if (still) {
            l.track?.let { t ->
                reset()
                paint.style = Paint.Style.STROKE; paint.strokeWidth = l.width; paint.strokeCap = cap; paint.color = t
                c.drawArc(rect, l.start, l.sweep, false, paint)
            }
            return
        }
        val f = DashPack.fraction(read(d, l.bind), l.min, top(l, l.max)) ?: return
        if (f <= 0f) return
        val sw = l.sweep * f
        l.glow?.let { g ->
            reset()
            paint.style = Paint.Style.STROKE; paint.strokeWidth = l.width + g.radius * .8f; paint.strokeCap = cap
            paint.color = g.color
            paint.maskFilter = BlurMaskFilter(g.radius, BlurMaskFilter.Blur.NORMAL)
            c.drawArc(rect, l.start, sw, false, paint)
        }
        reset()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = l.width; paint.strokeCap = cap
        paint.color = l.colors[0]
        c.drawArc(rect, l.start, sw, false, paint)
        l.core?.let { core ->
            reset()
            paint.style = Paint.Style.STROKE; paint.strokeWidth = core.width; paint.strokeCap = cap; paint.color = core.color
            c.drawArc(rect, l.start, sw, false, paint)
        }
        l.dot?.let { dot ->
            val a = Math.toRadians((l.start + sw).toDouble())
            val x = l.cx + l.r * cos(a).toFloat()
            val y = l.cy + l.r * sin(a).toFloat()
            dot.glow?.let { g ->
                reset(); paint.color = g.color; paint.maskFilter = BlurMaskFilter(g.radius, BlurMaskFilter.Blur.NORMAL)
                c.drawCircle(x, y, dot.radius + g.radius * .5f, paint)
            }
            reset(); paint.color = dot.color
            c.drawCircle(x, y, dot.radius, paint)
        }
    }

    private fun bar(c: Canvas, inst: DashDesign.Loaded, l: DashPack.Layer.Bar, d: Dashboard.Data, still: Boolean) {
        if (still) {
            l.track?.let { t ->
                reset(); paint.color = t
                rect.set(l.x, l.y, l.x + l.w, l.y + l.h)
                c.drawRoundRect(rect, l.radius, l.radius, paint)
            }
            return
        }
        val f0 = DashPack.fraction(read(d, l.bind), l.min, top(l, l.max)) ?: return
        val f = DashPack.stepped(f0, l.steps)
        if (f <= 0f) return
        if (l.dir == DashPack.Dir.RIGHT) rect.set(l.x, l.y, l.x + l.w * f, l.y + l.h)
        else rect.set(l.x, l.y + l.h * (1 - f), l.x + l.w, l.y + l.h)
        if (l.src != null) {
            val bmp = bitmap(inst, l.src) ?: return
            c.save()
            c.clipRect(rect)
            reset()
            rect.set(l.x, l.y, l.x + l.w, l.y + l.h)
            c.drawBitmap(bmp, null, rect, paint)
            c.restore()
            return
        }
        l.glow?.let { g ->
            reset(); paint.color = g.color; paint.maskFilter = BlurMaskFilter(g.radius, BlurMaskFilter.Blur.NORMAL)
            c.drawRoundRect(rect, l.radius, l.radius, paint)
        }
        reset(); paint.color = l.color ?: return
        c.drawRoundRect(rect, l.radius, l.radius, paint)
    }

    private fun needle(c: Canvas, inst: DashDesign.Loaded, l: DashPack.Layer.Needle, d: Dashboard.Data) {
        val f = DashPack.fraction(read(d, l.bind), l.min, top(l, l.max)) ?: return
        val deg = l.start + l.sweep * f
        if (l.src != null) {
            val bmp = bitmap(inst, l.src) ?: return
            c.save()
            c.rotate(deg, l.cx, l.cy)
            reset()
            // The picture points east (0°); its pivot sits on the centre.
            rect.set(l.cx - l.pivotX, l.cy - l.pivotY, l.cx - l.pivotX + l.w, l.cy - l.pivotY + l.h)
            c.drawBitmap(bmp, null, rect, paint)
            c.restore()
            return
        }
        val a = Math.toRadians(deg.toDouble())
        val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        val x0 = l.cx - l.tail * ca; val y0 = l.cy - l.tail * sa
        val x1 = l.cx + l.length * ca; val y1 = l.cy + l.length * sa
        l.glow?.let { g ->
            reset()
            paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = l.width + g.radius * .6f; paint.color = g.color
            paint.maskFilter = BlurMaskFilter(g.radius, BlurMaskFilter.Blur.NORMAL)
            c.drawLine(x0, y0, x1, y1, paint)
        }
        reset()
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = l.width; paint.color = l.color
        c.drawLine(x0, y0, x1, y1, paint)
    }

    private fun lamps(c: Canvas, inst: DashDesign.Loaded, l: DashPack.Layer.Lamps, d: Dashboard.Data, still: Boolean) {
        if (still) {
            for (lamp in l.items) lamp.off?.let { drawLamp(c, inst, lamp, it) }
            return
        }
        val n = DashPack.litCount(DashPack.fraction(read(d, l.bind), l.min, top(l, l.max)), l.items.size)
        for (i in 0 until n) drawLamp(c, inst, l.items[i], l.items[i].on)
    }

    private fun ticks(ctx: Context, c: Canvas, l: DashPack.Layer.Ticks) {
        val max = (if (l.scale == DashPack.Scale.SPEED) speedMax else rpmMax) / l.div
        val step = DashPack.tickStep(max, l.every)
        val n = (max / step + 1e-6).toInt()
        fun angle(v: Double) = Math.toRadians((l.start + l.sweep * (v / max)).toDouble())
        fun mark(m: DashPack.Layer.Mark, v: Double) {
            val a = angle(v); val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
            reset(); paint.style = Paint.Style.STROKE; paint.strokeWidth = m.width; paint.strokeCap = Paint.Cap.ROUND; paint.color = m.color
            c.drawLine(l.cx + m.r1 * ca, l.cy + m.r1 * sa, l.cx + m.r2 * ca, l.cy + m.r2 * sa, paint)
        }
        for (i in 0..n) {
            val v = i * step
            l.tick?.let { mark(it, v) }
            if (l.minor != null && l.minorPer > 0 && i < n) for (k in 1..l.minorPer) mark(l.minor, v + step * k / (l.minorPer + 1))
            val a = angle(v)
            val label = if (step % 1.0 == 0.0) v.toLong().toString() else String.format(java.util.Locale.US, "%.1f", v)
            val x = l.cx + l.r * cos(a).toFloat(); val y = l.cy + l.r * sin(a).toFloat() + l.size * .36f
            reset(); paint.typeface = font(ctx, l.font); paint.textSize = l.size; paint.textAlign = Paint.Align.CENTER
            l.glow?.let { g ->
                paint.color = g.color; paint.maskFilter = BlurMaskFilter(g.radius, BlurMaskFilter.Blur.NORMAL)
                c.drawText(label, x, y, paint); paint.maskFilter = null
            }
            paint.color = l.color
            c.drawText(label, x, y, paint)
        }
    }

    private fun drawLamp(c: Canvas, inst: DashDesign.Loaded, lamp: DashPack.Layer.Lamp, src: String) {
        val bmp = bitmap(inst, src) ?: return
        reset()
        c.save()
        if (lamp.rot != 0f) c.rotate(lamp.rot, lamp.x + lamp.w / 2f, lamp.y + lamp.h / 2f)
        rect.set(lamp.x, lamp.y, lamp.x + lamp.w, lamp.y + lamp.h)
        c.drawBitmap(bmp, null, rect, paint)
        c.restore()
    }
}
