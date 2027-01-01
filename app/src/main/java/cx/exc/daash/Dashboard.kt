// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of RideScreen AA (fork of OpenCfMoto). Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * The app's own dashboard on the bike's dash ([DashDesign]) instead of the Android Auto picture. Android Auto keeps
 * running underneath (see [AaCompositor.setLiveLayer]), so switching is instant and music and guidance go on.
 *
 * It is what the dash shows on connecting, unless the rider turns that off in Settings. Everything comes from the phone:
 * this app has no engine adapter (OBD) support, so the engine readings stay empty. The battery voltage comes from the
 * bike's keyless box when the rider has entered its code ([PkeBattery]). Cut down from RideScreen AA 3.1.
 */
object Dashboard {
    /** What the design can show; null = unknown right now. */
    class Data(
        val speedKmh: Double? = null, val altitudeM: Double? = null, val headingDeg: Double? = null,
        val tripKm: Double? = null, val avgKmh: Double? = null, val maxKmh: Double? = null,
        val clockMs: Long? = null, val phoneBatteryPct: Int? = null, val nextTurnM: Int? = null, val nextTurn: Int? = null, val turnExit: Int? = null, val road: String? = null,
        /** The phone is running out, and isn't charging. */
        val phoneLow: Boolean = false,
        /** The bike's own light for too hot an engine. */
        val coolantWarn: Boolean = false,
        val dayKm: Double? = null, val daylightMin: Int? = null,
        val rpm: Double? = null, val coolant: Double? = null, val throttle: Double? = null, val volt: Double? = null,
        val load: Double? = null, val intake: Double? = null, val baro: Double? = null,
        val absoluteLoad: Double? = null, val relativeThrottle: Double? = null,
        // The bike's own cluster telemetry (Zontes 368G, [BikeCluster]), like rpm and coolant above; null on any other
        // bike. Pressures in psi, temps °C.
        val odoKm: Double? = null, val tripBikeKm: Double? = null, val fuelBars: Int? = null, val econL100: Double? = null, val econNowL100: Double? = null,
        /** The bike itself says it is moving, faster than [RIDING_KMH]. */
        val bikeRiding: Boolean = false,
        val tpmsFrontPsi: Double? = null, val tpmsRearPsi: Double? = null,
        val tpmsFrontTempC: Double? = null, val tpmsRearTempC: Double? = null,
        val tpmsFrontWarn: Boolean = false, val tpmsRearWarn: Boolean = false, val engineOn: Boolean? = null,
        /** 0 is neutral; null on a bike without gears, or one that doesn't tell. */
        val gear: Int? = null,
        val rideMin: Int? = null, val stoppedMin: Int? = null, val voltLow: Double? = null, val voltHigh: Double? = null,
        val phoneTempC: Double? = null, val gpsM: Int? = null, val sunsetMin: Int? = null,
    )

    /** Where the 368G's own dash changes from the average economy to the instant one. */
    private const val RIDING_KMH = 4

    private const val PREFS = "dash_dashboard"
    private const val KEY_START = "start"
    /** GPS speed jitters at a standstill; below this it is shown as 0. */
    private const val STILL_KMH = 2.0
    /** Below this speed (m/s) a GPS bearing is noise: the last good one stays. */
    private const val MIN_BEARING_SPEED = 1.5f
    private const val FIX_FRESH_MS = 5_000L
    private const val BATTERY_POLL_MS = 30_000L
    private const val PHONE_LOW_PCT = 15
    private const val FAST_TICK_MS = 200L
    private const val SLOW_TICK_MS = 250L
    private const val STOPPED_TICK_MS = 500L
    /** Revs are shown in steps of this many: finer than that only flickers. */
    private const val RPM_STEP = 100.0

    /** The rider's choice for this ride; null = none yet, so [startsOnConnect] decides. Survives reconnections. */
    @Volatile private var choice: Boolean? = null
    /** The dashboard is on the dash now. */
    @Volatile var shown = false
        private set

    fun startsOnConnect(ctx: Context): Boolean =
        BikeScope.getBoolean(ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), ctx, KEY_START, true)

    fun setStartsOnConnect(ctx: Context, on: Boolean) =
        BikeScope.putBoolean(ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), ctx, KEY_START, on)

    /** Android Auto is on its way to the dash, so there is something to switch. */
    fun canSwitch(): Boolean = AaVideoBridge.pipeline?.canvasSize() != null

    /**
     * A destination was sent to Google Maps: Android Auto is let through while the route comes up, and the dashboard comes
     * back by itself once guidance starts, so the phone's screen can be turned off straight away. Without "Next turn"
     * nothing tells when that is, and Android Auto stays.
     */
    internal class Aside(private val nowMs: () -> Long) {
        private var until = 0L
        @Synchronized fun step(ms: Long = ASIDE_MAX_MS) { until = nowMs() + ms }
        @Synchronized fun cancel() { until = 0L }
        /** True once, if it is time to come back. */
        @Synchronized fun back(): Boolean = (until > nowMs()).also { until = 0L }
        @get:Synchronized val waiting: Boolean get() = until > nowMs()
    }
    private const val ASIDE_MAX_MS = 60_000L
    /** Long enough to see that the route is right. */
    private const val BACK_AFTER_MS = 1_000L
    /** With a route on already. Google Maps goes on working out the new one meanwhile. */
    private const val REROUTED_MS = 5_000L
    private val aside = Aside { SystemClock.elapsedRealtime() }
    private val main by lazy { android.os.Handler(Looper.getMainLooper()) }

    fun stepAside(ctx: Context) {
        if (!shown) return
        if (!NextTurn.enabled) { show(ctx, false); return }
        // Not the rider's choice: if the dash reconnects meanwhile, it gets the dashboard.
        main.removeCallbacks(comeBack)      // a route just before this one
        oldRoute = false
        aside.step()
        AaVideoBridge.pipeline?.takeIf { it.canvasSize() != null }?.let { put(ctx.applicationContext, it, false) }
        // Another place while a route is on: Android Auto says "guiding" only once, so nothing will tell when the new one is up.
        if (NextTurn.guiding) {
            backTo = ctx.applicationContext
            main.postDelayed(comeBack, REROUTED_MS)
        }
    }

    /** The results of a search are on Android Auto, to choose from: until a new route starts or the rider gives up ([searchOver]). */
    fun stepAsideForSearch(ctx: Context) {
        if (!shown) return
        main.removeCallbacks(comeBack)
        oldRoute = NextTurn.guiding
        backTo = ctx.applicationContext
        aside.step(SEARCH_MS)
        AaVideoBridge.pipeline?.takeIf { it.canvasSize() != null }?.let { put(ctx.applicationContext, it, false) }
    }

    fun searchOver() {
        if (!aside.waiting) return
        main.removeCallbacks(comeBack)
        comeBack.run()
    }
    /** Android Auto says "guiding" now and then on the old route too: that is not the one searched for. */
    @Volatile private var oldRoute = false
    private const val SEARCH_MS = 5 * 60_000L

    @Volatile private var backTo: Context? = null
    private val comeBack = Runnable {
        val app = backTo ?: return@Runnable
        if (aside.back()) { LogBus.log("[DASHBOARD] back by itself"); show(app, true) }
    }

    /** The old route ended first: the new one will say when it is on. */
    fun onGuidanceStopped() { oldRoute = false; if (aside.waiting) main.removeCallbacks(comeBack) }

    /** Google Maps started guiding ([NextTurn]). */
    fun onGuidance(ctx: Context) {
        if (!aside.waiting || oldRoute) return
        backTo = ctx.applicationContext
        main.removeCallbacks(comeBack)
        main.postDelayed(comeBack, BACK_AFTER_MS)
    }

    /** The rider's own switch. */
    fun show(ctx: Context, on: Boolean) {
        aside.cancel()
        choice = on
        AaVideoBridge.pipeline?.takeIf { it.canvasSize() != null }?.let { put(ctx.applicationContext, it, on) }
    }

    /** Another design: on the dash straight away if the dashboard is on it. */
    fun changeDesign(ctx: Context, id: String) {
        DashDesign.choose(ctx, id)
        if (shown) show(ctx, true)
    }

    /** Invented readings, to show what a design looks like. [gear]: on a bike that gives it. */
    internal fun example(gear: Boolean = false) = Data(
        gear = if (gear) 3 else null,
        speedKmh = 87.0, altitudeM = 310.0, headingDeg = 274.0, tripKm = 23.4, avgKmh = 54.0, maxKmh = 131.0,
        clockMs = System.currentTimeMillis(), phoneBatteryPct = 76, volt = 14.1, voltLow = 12.6, voltHigh = 14.3,
        rideMin = 72, stoppedMin = 12, phoneTempC = 36.0, gpsM = 4, sunsetMin = 18 * 60 + 2, daylightMin = 328, dayKm = 186.0,
        nextTurnM = 350, nextTurn = NextTurn.Kind.LEFT.ordinal, road = "Main St",
        rpm = 5200.0, coolant = 88.0, engineOn = true, odoKm = 33299.0, tripBikeKm = 6.9, fuelBars = 6, econL100 = 6.2, econNowL100 = 5.1, bikeRiding = true,
        tpmsFrontPsi = 32.5, tpmsRearPsi = 36.0, tpmsFrontTempC = 26.0, tpmsRearTempC = 26.0,
    )

    /** Called by [VideoPipeline] each time the bike's canvas is configured: first connection and reconnections. */
    fun onDashReady(ctx: Context, vp: VideoPipeline) {
        val app = ctx.applicationContext
        aside.cancel()
        put(app, vp, choice ?: startsOnConnect(app))
    }

    /** The picture to the dash ended; [choice] stays for a reconnection. */
    @Synchronized
    fun onDashGone() {
        shown = false
        stopGps()
        PkeBattery.stopPolling()
        BikeCluster.stopPolling()
    }

    /** From the service's own tick: a ride may have started or stopped being saved. */
    @Synchronized
    fun tick(ctx: Context) { if (shown) startGps(ctx.applicationContext) }

    /** The rider stopped or started again: the next connection follows the setting. */
    fun reset() { aside.cancel(); choice = null }

    @Synchronized
    private fun put(app: Context, vp: VideoPipeline, on: Boolean) {
        // A design that can't be read must never leave the dash black: Android Auto stays.
        val design = if (!on) null else try { DashDesign.get(app) } catch (e: Exception) {
            LogBus.log("[DASHBOARD] design not readable, Android Auto shown instead: $e"); null
        }
        shown = design != null
        if (design == null) {
            stopGps()
            PkeBattery.stopPolling()
            BikeCluster.stopPolling()
            vp.setLiveLayer(null, null)
        } else {
            startGps(app)
            PkeBattery.startPolling(app)
            val renderer = Renderer(app, design)
            // Only the revs, and the gear on a bike that has them, change that quickly; the rest is just as good read and looked at more slowly.
            BikeCluster.startPolling(app, fast = renderer.showsRevs)
            vp.setLiveLayer(
                { w, h -> renderer.render(w, h) }, { renderer.signature() },
                {
                    when {
                        BikeCluster.resting -> STOPPED_TICK_MS
                        !AaPace.saving && (renderer.showsRevs && BikeCluster.fresh() != null || BikeCluster.hasGear()) -> FAST_TICK_MS
                        else -> SLOW_TICK_MS
                    }
                },
            )
        }
        LogBus.log("[DASHBOARD] ${if (shown) "on" else "off"}")
    }

    // ── drawing

    /** One per time the dashboard goes up; only used on the compositor's thread. */
    internal class Renderer(private val app: Context, private val design: DashDesign.Loaded) {
        private var still: Bitmap? = null
        private var stillKey = ""
        private var frame: Bitmap? = null
        private val speedMax: Int
        private val rpmMax: Int
        /** The Zontes 125X puts its own speed and fuel strip over the bottom of the picture: there, that part stays empty. */
        private val height: Float

        init {
            val (speed, revs) = BikeScale.of(app)
            speedMax = speed
            rpmMax = revs
            height = if (KnownDashes.coversBottom(app)) DashPack.H else design.pack.content
        }

        private val binds = listOf(true, false).flatMap { design.pack.layers(it) }.mapNotNullTo(HashSet()) { DashPack.bindOf(it) }
        val showsRevs = "rpm" in binds
        private val showsSun = binds.any { it in SUN }
        private val showsDay = binds.any { it in DAY }

        /** The readings [signature] looked at, for the [render] that follows. */
        private var seen: Pair<Data, Boolean>? = null

        fun signature(): String {
            val d = collect(app, showsSun, showsDay)
            val day = day()
            seen = d to day
            return "$day|" + DashPackRenderer.signature(design.pack.layers(day), d, speedMax, rpmMax)
        }

        fun render(w: Int, h: Int): Bitmap {
            val (d, day) = seen ?: (collect(app, showsSun, showsDay) to day())
            return render(w, h, d, day)
        }

        /** One at a time: [DashPackRenderer] keeps its paints, and the previews on the phone use it too. */
        fun render(w: Int, h: Int, d: Data, day: Boolean): Bitmap = synchronized(DashPackRenderer) { paint(w, h, d, day) }

        private fun paint(w: Int, h: Int, d: Data, day: Boolean): Bitmap {
            val fit = DashFit(w, h, height)
            fun Canvas.inDesign(block: () -> Unit) {
                save()
                translate(fit.dx, fit.dy)
                scale(fit.kx, fit.ky)
                clipRect(0f, 0f, DashPack.W, fit.height)
                block()
                restore()
            }
            val key = "$w|$h|$day"
            val base = still?.takeIf { stillKey == key } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b)
                c.drawColor(Color.BLACK)
                if (design.photo != null) DashPhoto.paint(b, design.photo, fit, day) else DashPackRenderer.bleed(c, design, w, h, day, fit)
                c.inDesign { DashPackRenderer.draw(app, c, design, d, day, still = true, speedMax, rpmMax) }
                still = b
                stillKey = key
            }
            val out = frame?.takeIf { it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { frame = it }
            val c = Canvas(out)
            c.drawBitmap(base, 0f, 0f, null)
            c.inDesign { DashPackRenderer.draw(app, c, design, d, day, still = false, speedMax, rpmMax) }
            return out
        }

        fun example(w: Int, h: Int): Bitmap = render(w, h, Dashboard.example(gear = BikeScale.givesGear(app)), day())

        private fun day() = !NightPrefs.isNightNow(app)
    }

    // ── readings

    private val SUN = setOf("sunset", "daylight", "daylight_low")
    /** What needs the rides already saved today. */
    private val DAY = setOf("day_km", "avg_kmh", "max_kmh")

    private fun collect(ctx: Context, sun: Boolean, wholeDay: Boolean): Data {
        val fix = lastFix?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < FIX_FRESH_MS * 1_000_000 }
        val trip = TripLogger.current?.snapshot()?.takeIf { it.recording }
        val pkeVolt = PkeBattery.freshVolts()
        val cluster = BikeCluster.fresh()
        val day = if (wholeDay) today(ctx, trip) else Sums()
        val sunset = if (sun) fix?.let { sunAt(it.latitude, it.longitude, rise = false) } else null
        val sunrise = if (sun) fix?.let { sunAt(it.latitude, it.longitude, rise = true) } else null
        return Data(
            speedKmh = fix?.takeIf { it.hasSpeed() }?.let { cleanSpeed(Math.round(it.speed * 3.6).toDouble()) },
            altitudeM = fix?.takeIf { it.hasAltitude() }?.altitude,
            headingDeg = if (fix != null) heading else null,
            tripKm = trip?.let { it.distanceMeters / 1000.0 },
            avgKmh = averageKmh(day.meters, day.movingMs),
            maxKmh = if (day.movingMs > 0) day.maxMs * 3.6 else null,
            clockMs = System.currentTimeMillis(),
            phoneBatteryPct = battery(ctx),
            nextTurnM = NextTurn.meters(),
            nextTurn = NextTurn.kind()?.ordinal,
            turnExit = NextTurn.exit(),
            dayKm = day.meters / 1000.0,
            road = NextTurn.road(),
            phoneLow = phoneLow,
            volt = pkeVolt ?: cluster?.volts,
            voltLow = pkeVolt?.let { PkeBattery.lowest() },
            voltHigh = pkeVolt?.let { PkeBattery.highest() },
            rideMin = ((trip?.movingTimeMs ?: meter.sinceBreakMs) / 60_000).toInt(),
            stoppedMin = trip?.let { ((it.elapsedMs - it.movingTimeMs) / 60_000).toInt().coerceAtLeast(0) },
            phoneTempC = phoneTempC,
            gpsM = fix?.takeIf { it.hasAccuracy() }?.accuracy?.let { Math.round(it) },
            sunsetMin = sunset,
            daylightMin = if (sunset == null || sunrise == null) null else daylight(sunrise, sunset, java.time.LocalTime.now().let { t -> t.hour * 60 + t.minute }),
            rpm = steadyRpm(shownRpm, cluster?.rpm).also { shownRpm = it },
            coolant = cluster?.coolantC,
            coolantWarn = cluster?.lights?.contains(BikeCluster.COOLANT_HOT) == true,
            engineOn = cluster?.engineOn,
            gear = cluster?.gear,
            odoKm = cluster?.odoKm,
            tripBikeKm = cluster?.tripKm,
            fuelBars = cluster?.fuelBars,
            econL100 = cluster?.econL100,
            econNowL100 = cluster?.econNowL100,
            bikeRiding = (cluster?.speedKmh ?: 0) > RIDING_KMH,
            tpmsFrontPsi = cluster?.tpmsFrontPsi,
            tpmsRearPsi = cluster?.tpmsRearPsi,
            tpmsFrontTempC = cluster?.tpmsFrontTempC,
            tpmsRearTempC = cluster?.tpmsRearTempC,
            tpmsFrontWarn = cluster?.tpmsFrontWarn == true,
            tpmsRearWarn = cluster?.tpmsRearWarn == true,
        )
    }

    @Volatile private var shownRpm: Double? = null

    /** The revs to show: in steps, and not back and forth between two of them while the engine idles in between. */
    internal fun steadyRpm(shown: Double?, rpm: Double?): Double? = when {
        rpm == null -> null
        rpm > 0 && shown != null && shown > 0 && abs(rpm - shown) < RPM_STEP * 0.9 -> shown
        else -> Math.round(rpm / RPM_STEP) * RPM_STEP
    }

    /** Minutes until sunset; null while the sun is down. */
    internal fun daylight(sunriseMin: Int, sunsetMin: Int, nowMin: Int): Int? = if (nowMin in sunriseMin..sunsetMin) sunsetMin - nowMin else null

    internal class Sums(val meters: Double = 0.0, val movingMs: Long = 0, val maxMs: Float = 0f) {
        operator fun plus(o: Sums) = Sums(meters + o.meters, movingMs + o.movingMs, maxOf(maxMs, o.maxMs))
    }

    /** Today's riding that isn't being saved ([AppSettings.logTrips] off), since the app started. */
    @Volatile private var meter = RideMeter()
    @Volatile private var meterDay = 0L
    @Volatile private var saved = Sums()
    @Volatile private var savedAt = 0L
    @Volatile private var lastLegMeters = 0.0

    /** All of today's riding. Each stop of 3 minutes saves a ride and starts another, so the one in progress is not enough. */
    private fun today(ctx: Context, trip: TripRecorder.Stats?): Sums {
        val now = SystemClock.elapsedRealtime()
        val leg = Sums(trip?.distanceMeters ?: 0.0, trip?.movingTimeMs ?: 0L, trip?.maxSpeedMs ?: 0f)
        if (savedAt == 0L || now - savedAt > 60_000 || leg.meters < lastLegMeters) {
            savedAt = now
            Thread({
                val midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                try {
                    saved = TripStore.summaries(ctx).filter { it.start >= midnight }.fold(Sums()) { a, r -> a + Sums(r.distanceMeters, r.movingTimeMs, r.maxSpeedMs) }
                } catch (_: Exception) {}
            }, "day-km").start()
        }
        lastLegMeters = leg.meters
        return saved + leg + Sums(meter.meters, meter.movingMs, meter.maxMs)
    }

    internal fun cleanSpeed(kmh: Double): Double = if (kmh < STILL_KMH) 0.0 else kmh

    /** Average while moving; null until there is enough to mean something. */
    internal fun averageKmh(meters: Double, movingMs: Long): Double? =
        if (movingMs < 5_000) null else meters / 1000.0 / (movingMs / 3_600_000.0)

    @Volatile private var batteryAt = 0L
    @Volatile private var batteryPct: Int? = null
    @Volatile private var phoneTempC: Double? = null
    @Volatile private var phoneLow = false
    private fun battery(ctx: Context): Int? {
        val now = SystemClock.elapsedRealtime()
        if (batteryAt == 0L || now - batteryAt >= BATTERY_POLL_MS) {
            batteryAt = now
            val i = try { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null }
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            batteryPct = if (level >= 0 && scale > 0) level * 100 / scale else null
            phoneLow = (batteryPct ?: 100) <= PHONE_LOW_PCT && (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) == 0
            phoneTempC = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.let { it / 10.0 }
        }
        return batteryPct
    }

    /** Today's sunset at this place, or sunrise, in minutes of the phone's own time; null where there is none today. */
    private fun sunAt(lat: Double, lon: Double, rise: Boolean): Int? {
        val now = System.currentTimeMillis()
        val zone = java.util.TimeZone.getDefault()
        val day = java.util.Calendar.getInstance(zone).get(java.util.Calendar.DAY_OF_YEAR)
        return sunMinutes(lat, lon, day, zone.getOffset(now) / 60_000, rise)
    }

    /** NOAA's short formula, good to a minute or two. [offsetMin] is the time zone, east positive. */
    internal fun sunMinutes(lat: Double, lon: Double, dayOfYear: Int, offsetMin: Int, rise: Boolean = false): Int? {
        val g = 2 * Math.PI / 365 * (dayOfYear - 1 + 0.25)
        val equation = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val tilt = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) - 0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val la = Math.toRadians(lat)
        val c = cos(Math.toRadians(90.833)) / (cos(la) * cos(tilt)) - tan(la) * tan(tilt)
        if (c < -1 || c > 1) return null
        val half = Math.toDegrees(acos(c))
        val utc = 720 - 4 * (lon + if (rise) half else -half) - equation
        return Math.floorMod(Math.round(utc + offsetMin).toInt(), 24 * 60)
    }

    // Its own GPS updates: rides may not be being saved, and then nobody else asks for them.
    @Volatile private var lastFix: Location? = null
    @Volatile private var heading: Double? = null
    private var gps: LocationManager? = null
    /** A ride being saved asks for the GPS already: its fixes are overheard instead of asking a second time. */
    private var sharing = false
    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (l.provider != LocationManager.GPS_PROVIDER) return   // overhearing brings others' rough ones too
            val before = lastFix
            lastFix = l
            val today = java.time.LocalDate.now().toEpochDay()
            if (meterDay != today) { meterDay = today; meter = RideMeter() }
            if (TripLogger.current?.recording != true && before != null && l.hasSpeed() && l.accuracy < 50f)
                meter.add(l.elapsedRealtimeNanos / 1_000_000, (l.elapsedRealtimeNanos - before.elapsedRealtimeNanos) / 1_000_000, before.distanceTo(l), l.speed)
            if (l.hasBearing() && l.hasSpeed() && l.speed >= MIN_BEARING_SPEED) heading = l.bearing.toDouble()
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    @SuppressLint("MissingPermission")   // checked on the first line
    private fun startGps(app: Context) {
        val share = TripLogger.current?.recording == true
        if ((gps != null && share == sharing) || app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        try {
            // Asking again with the same listener replaces the request on its provider only.
            gps?.removeUpdates(gpsListener)
            gps = null   // if asking fails, the next tick tries again
            lm.requestLocationUpdates(if (share) LocationManager.PASSIVE_PROVIDER else LocationManager.GPS_PROVIDER, 1_000L, 0f, gpsListener, Looper.getMainLooper())
            gps = lm
            sharing = share
        } catch (e: Exception) { LogBus.log("[DASHBOARD] no GPS: $e") }
    }

    private fun stopGps() {
        try { gps?.removeUpdates(gpsListener) } catch (_: Exception) {}
        gps = null
        lastFix = null
        heading = null
    }
}
