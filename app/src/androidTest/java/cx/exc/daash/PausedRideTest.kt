package cx.exc.daash

import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cx.exc.daash.aa.AaReceiver
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.concurrent.thread

/**
 * Guidance along a saved ride, ridden again with a pretend GPS, by the phone's real Android Auto and Google Maps while our
 * dashboard hides them. `-e ride <trip id> -e order none|route-first|pause-first|app` (app: as from its own list of places); needs
 * `appops set cx.exc.daash android:mock_location allow` (and `default` after). `adb logcat -s DAASH-RIDE`.
 */
@RunWith(AndroidJUnit4::class)
class PausedRideTest {
    private fun say(s: String) = Log.i("DAASH-RIDE", s)

    @Test fun guidance() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("ride"); assumeTrue(id != null)
        val order = args.getString("order") ?: "none"
        val ins = InstrumentationRegistry.getInstrumentation(); val ctx = ins.targetContext
        val was = AppSettings.pausePicture(ctx)
        val all = TripStore.get(ctx, id!!)!!.points
        val track = all.dropWhile { it.speedMs < 3f }.take(210)            // from when it got going
        NextTurn.load(ctx)
        val lm = ctx.getSystemService(LocationManager::class.java)
        val lines = java.util.Collections.synchronizedList(ArrayList<String>())
        val before = LogBus.listener
        LogBus.listener = { lines += it; before?.invoke(it); if ("[NAV]" in it || "[DASHBOARD]" in it || "asked to" in it || "transport quit" in it || "ended right" in it) say(it.take(120)) }
        fun count(s: String) = synchronized(lines) { lines.count { s in it } }
        val screen = ins.startActivitySync(Intent(ctx, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ins.runOnMainSync { screen.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        var over = false; var ended = false; var going = false; var at = 0; var spoken = 0
        val gps = LocationManager.GPS_PROVIDER
        lm.addTestProvider(gps, ProviderProperties.Builder().setAccuracy(ProviderProperties.ACCURACY_FINE).setHasSpeedSupport(true).setHasBearingSupport(true).build())
        lm.setTestProviderEnabled(gps, true)
        val rider = thread(name = "pretend-ride") {
            while (!over) {
                val p = track[at]; val n = track[minOf(at + 1, track.size - 1)]
                val b = FloatArray(2); Location.distanceBetween(p.lat, p.lon, n.lat, n.lon, b)
                try { lm.setTestProviderLocation(gps, Location(gps).apply { latitude = p.lat; longitude = p.lon; accuracy = 4f; altitude = 200.0; speed = if (going) p.speedMs else 0f; if (b[0] > 1) bearing = b[1]; time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }) } catch (_: Exception) {}
                if (going && at < track.size - 1) at++
                Thread.sleep(1_000)
            }
        }
        val am = ctx.getSystemService(AudioManager::class.java)
        val ear = thread(name = "ear") {
            var talking = false
            while (!over) {
                val now = am.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE }
                if (now && !talking) { spoken++; say("spoken direction #$spoken at ${at} s") }
                talking = now; Thread.sleep(100)
            }
        }
        val vp = VideoPipeline(ctx, 0, 0, LogBus::log, compositor = true)
        val bike = thread(name = "pretend-bike") { while (!over) vp.pollFrame(500) }
        lateinit var receiver: AaReceiver
        fun route() {
            val e = track.last()
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=%.6f,%.6f&mode=d".format(java.util.Locale.US, e.lat, e.lon))).setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        fun report(what: String) = say("$what: session ${if (ended) "ENDED" else "alive"}, picture ${if (AaVideoBridge.picturePaused) "paused" else "drawing"}, heard ${NextTurn.heard}, turn ${NextTurn.kind()} ${NextTurn.meters()} m, spoken $spoken")
        try {
            say("=== order $order"); val heardBefore = NextTurn.heard
            vp.start(); AaVideoBridge.pipeline = vp
            receiver = AaReceiver(ctx, vp.decoderInputSurface()!!, LogBus::log).also { it.onSessionEnded = { ended = true }; it.start() }
            val t = SystemClock.elapsedRealtime(); while (count("steady video") == 0 && SystemClock.elapsedRealtime() - t < 60_000) Thread.sleep(200)
            Thread.sleep(4_000); val carried = NextTurn.heard - heardBefore
            AppSettings.setPausePicture(ctx, order != "none")
            ins.runOnMainSync { vp.configureBikeCanvas(1280, 528) }
            if (order == "app") {
                Dashboard.show(ctx, true); Thread.sleep(6_000)
                val e = track.last(); val t0 = SystemClock.elapsedRealtime()
                ins.runOnMainSync { NavLauncher.navigate(screen, String.format(java.util.Locale.US, "%.6f,%.6f", e.lat, e.lon), LogBus::log) }
                Thread.sleep(500); say("destination sent: dashboard ${Dashboard.shown}, picture ${if (AaVideoBridge.picturePaused) "paused" else "drawing"}")
                while (!Dashboard.shown && SystemClock.elapsedRealtime() - t0 < 70_000) Thread.sleep(100)
                Thread.sleep(500); say("BACK by itself: ${Dashboard.shown} after ${(SystemClock.elapsedRealtime() - t0) / 1000.0} s, picture ${if (AaVideoBridge.picturePaused) "paused" else "drawing"}")
            } else if (order == "pause-first") { Dashboard.show(ctx, true); Thread.sleep(6_000); report("before the route"); route(); Thread.sleep(15_000) }
            else { Dashboard.show(ctx, false); Thread.sleep(6_000); route(); Thread.sleep(15_000); report("route started"); Dashboard.show(ctx, true); Thread.sleep(3_000) }
            report("riding off"); val h = NextTurn.heard; val turns = count("next turn"); going = true
            for (i in 1..5) { Thread.sleep(45_000); report("${i * 45} s on the road") }   // to the end, so that no route is left for the next run
            say("carried over from before: ${carried}")
            say("RESULT $order: session ${if (ended) "ENDED" else "alive"}, ${NextTurn.heard - h} messages, ${count("next turn") - turns} changes of turn, $spoken spoken")
        } finally {
            over = true; rider.join(3_000); ear.join(1_000)
            try { lm.removeTestProvider(gps) } catch (_: Exception) {}
            Dashboard.reset(); try { receiver.stop() } catch (_: Exception) {}
            vp.stop(); AaVideoBridge.pipeline = null; bike.join(2_000)
            AppSettings.setPausePicture(ctx, was); LogBus.listener = before
            ins.runOnMainSync { screen.finish() }
        }
    }
}
