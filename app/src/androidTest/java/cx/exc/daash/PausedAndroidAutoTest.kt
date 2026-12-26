package cx.exc.daash

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cx.exc.daash.aa.AaReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.concurrent.thread

/**
 * The real Android Auto of the phone, everything of ours but the bike: a dashboard on the dash, Android Auto asked to stop
 * drawing, a route started meanwhile, and the picture back. `-e aa yes` (it opens Google Maps, which may speak), with
 * `-e to lat,lng` for the route. `adb logcat -s DAASH-AA`.
 */
@RunWith(AndroidJUnit4::class)
class PausedAndroidAutoTest {
    private val lines = java.util.Collections.synchronizedList(ArrayList<String>())
    private fun say(s: String) = Log.i("DAASH-AA", s)
    private fun count(s: String) = synchronized(lines) { lines.count { s in it } }
    private fun until(what: String, ms: Long, ok: () -> Boolean): Boolean {
        val t = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - t < ms) { if (ok()) { say("OK   $what after ${(SystemClock.elapsedRealtime() - t) / 1000.0} s"); return true }; Thread.sleep(100) }
        say("FAIL $what: not within ${ms / 1000} s"); return false
    }

    @Test fun staysThereAndGuidesWhilePaused() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("aa") == "yes")
        val ins = InstrumentationRegistry.getInstrumentation(); val ctx = ins.targetContext
        val was = AppSettings.pausePicture(ctx)
        val before = LogBus.listener
        LogBus.listener = { lines += it; if ("[AA]" in it || "[NAV]" in it || "[DASHBOARD]" in it) say(it.take(170)); before?.invoke(it) }
        val screen = ins.startActivitySync(Intent(ctx, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ins.runOnMainSync { screen.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        // `-e pause no`: the same without pausing, to compare.
        val pause = args.getString("pause") != "no"
        AppSettings.setPausePicture(ctx, pause)
        NextTurn.load(ctx)
        val vp = VideoPipeline(ctx, 0, 0, LogBus::log, compositor = true)
        var frames = 0
        var over = false
        var ended = false
        val bike = thread(name = "pretend-bike") { while (!over) if (vp.pollFrame(500) != null) frames++ }
        lateinit var receiver: AaReceiver
        try {
            vp.start(); AaVideoBridge.pipeline = vp
            receiver = AaReceiver(ctx, vp.decoderInputSurface()!!, LogBus::log).also { it.onSessionEnded = { ended = true }; it.start() }
            assertTrue("Android Auto connects", until("Android Auto shows its picture", 60_000) { count("steady video reached") > 0 })
            ins.runOnMainSync { vp.configureBikeCanvas(1280, 528) }
            Dashboard.show(ctx, true)
            if (pause) {
                assertTrue(until("asked to stop drawing", 5_000) { AaVideoBridge.picturePaused })
                assertTrue(until("it stopped", 5_000) { count("Media Sink Stop Request: VIDEO") > 0 })
            }
            Thread.sleep((args.getString("wait") ?: "100").toLong() * 1000)
            say("after 100 s paused: session ${if (ended) "ENDED" else "alive"}, pings answered ${count("answered a ping") > 0}, dashboard frames $frames")
            assertEquals("the session goes on", false, ended)
            assertEquals("still paused", pause, AaVideoBridge.picturePaused)
            args.getString("to")?.let { to ->
                val turns = count("[NAV] next turn")
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$to&mode=d")).setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val guided = until("a turn arrives while paused", 60_000) { count("[NAV] next turn") > turns && NextTurn.meters() != null }
                say("turn ${NextTurn.kind()} in ${NextTurn.meters()} m, road ${NextTurn.road() != null}, picture ${if (AaVideoBridge.picturePaused) "paused" else "DRAWING AGAIN"}, voice/audio starts ${count("Media Start Request AUDIO")}")
                Thread.sleep(45_000)
                say("45 s later: session ${if (ended) "ENDED" else "alive"}, picture ${if (AaVideoBridge.picturePaused) "paused" else "DRAWING AGAIN"}, voice/audio starts ${count("Media Start Request AUDIO")}")
                assertTrue("guided", guided)
                assertEquals(false, ended)
            }
            if (pause) for (round in 1..3) {
                val starts = count("Media Start Request VIDEO"); val shown = frames
                Dashboard.show(ctx, false)
                assertTrue(until("round $round: Android Auto draws again", 6_000) { !AaVideoBridge.picturePaused && count("Media Start Request VIDEO") > starts })
                Thread.sleep(4_000)
                say("round $round: ${frames - shown} frames to the bike in 4 s, 'no keyframe' ${count("No keyframe since")}, stalls ${count("stall detected")}")
                Dashboard.show(ctx, true)
                assertTrue(until("round $round: paused again", 5_000) { AaVideoBridge.picturePaused })
                Thread.sleep(8_000)
            }
            assertEquals("alive at the end", false, ended)
            assertEquals("never gave up on a keyframe", 0, count("No keyframe since"))
            assertEquals("no stalls", 0, count("stall detected"))
            say("ALL GOOD")
        } finally {
            over = true
            Dashboard.reset()
            try { receiver.stop() } catch (_: Exception) {}
            vp.stop(); AaVideoBridge.pipeline = null; bike.join(2_000)
            AppSettings.setPausePicture(ctx, was)
            LogBus.listener = before
            ins.runOnMainSync { screen.finish() }
        }
    }
}
