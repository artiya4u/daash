package cx.exc.daash

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A dashboard on which nothing changes, sent by the real encoder and asked for as the dash does: one at a time, each answered. */
@RunWith(AndroidJUnit4::class)
class StillPictureTest {
    private fun say(s: String) = Log.i("DAASH-STILL", s)
    @After fun back() { BikeProfileHolder.idlePictureMs = null }

    private fun run(idleMs: Long?, longest: LongRange, seconds: Int) {
        BikeProfileHolder.idlePictureMs = idleMs
        val vp = VideoPipeline(InstrumentationRegistry.getInstrumentation().targetContext, 0, 0, ::say, compositor = true)
        vp.start()
        try {
            vp.configureBikeCanvas(1280, 528)
            val b = Bitmap.createBitmap(1280, 528, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
            var shown = 0
            vp.setLiveLayer({ _, _ -> b }, { shown }, { 200L })
            Thread.sleep(3_000)
            // The dash comes: its first picture is a whole one, and at once.
            var t = SystemClock.elapsedRealtime(); vp.onBikeDataStart()
            val first = vp.nextFrame(); val wait = SystemClock.elapsedRealtime() - t
            assertNotNull(first)
            say("idle=$idleMs first picture after $wait ms, ${first!!.size} bytes"); assertTrue("$wait ms", wait < 700)
            val gaps = ArrayList<Long>(); val end = SystemClock.elapsedRealtime() + seconds * 1000L
            while (SystemClock.elapsedRealtime() < end) { t = SystemClock.elapsedRealtime(); assertNotNull("every question answered", vp.nextFrame()); gaps += SystemClock.elapsedRealtime() - t }
            say("idle=$idleMs ${gaps.size} pictures in $seconds s, longest wait ${gaps.max()} ms, all: $gaps")
            assertTrue("${gaps.max()}", gaps.max() in longest)
            // Something changes in the middle of a long wait: it shows at once.
            while (vp.pollFrame(0) != null) {}
            Thread.sleep(300); shown++; t = SystemClock.elapsedRealtime(); vp.nextFrame()
            say("idle=$idleMs a change shows after ${SystemClock.elapsedRealtime() - t} ms"); assertTrue(SystemClock.elapsedRealtime() - t < 600)
            // Stopping doesn't leave the dash's thread waiting.
            t = SystemClock.elapsedRealtime()
            val asking = Thread { while (vp.isAlive) vp.nextFrame() }.apply { start() }
            Thread.sleep(200); vp.stop(); asking.join(3_000); assertEquals("let go", false, asking.isAlive)
        } finally { vp.stop() }
    }

    /** The bike's Wi-Fi drops with something changing all the time, and comes back a while later. */
    @Test fun nobodyWatching() {
        val vp = VideoPipeline(InstrumentationRegistry.getInstrumentation().targetContext, 0, 0, ::say, compositor = true)
        vp.start()
        try {
            vp.configureBikeCanvas(1280, 528)
            val b = Bitmap.createBitmap(1280, 528, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
            var looks = 0
            vp.setLiveLayer({ _, _ -> b }, { ++looks }, { 200L })
            Thread.sleep(1_000); vp.onBikeDataStart()
            repeat(20) { assertNotNull(vp.nextFrame()) }
            Thread.sleep(7_000)
            val looked = looks; val dropped = vp.droppedFramesTotal()
            Thread.sleep(8_000)
            say("idle= alone for 8 s: ${looks - looked} looks at the readings, ${vp.droppedFramesTotal() - dropped} pictures dropped")
            assertEquals(looked, looks); assertEquals(dropped, vp.droppedFramesTotal())
            for (start in listOf(true, false)) {      // with the usual greeting, and just asking again
                val t = SystemClock.elapsedRealtime()
                if (start) vp.onBikeDataStart()
                val first = vp.nextFrame(); val wait = SystemClock.elapsedRealtime() - t
                assertNotNull(first)
                val sps = first!!.size > 5 && (first[4].toInt() and 0x1f) == 7
                say("idle= back (greeting $start): first picture after $wait ms, ${first.size} bytes, whole $sps")
                assertTrue("$wait ms", wait < 1_000); assertTrue("a whole picture", sps)
                repeat(10) { assertNotNull(vp.nextFrame()) }
                Thread.sleep(7_000)
            }
        } finally { vp.stop() }
    }

    @Test fun theDashboardIsStillWantedAfterARoute() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        NextTurn.load(ctx); val was = NextTurn.enabled; NextTurn.setEnabled(ctx, true)
        val vp = VideoPipeline(ctx, 0, 0, ::say, compositor = true)
        vp.start(); AaVideoBridge.pipeline = vp
        try {
            vp.configureBikeCanvas(1280, 528)
            Dashboard.show(ctx, true); assertTrue(Dashboard.shown)
            Dashboard.stepAside(ctx); assertEquals("Android Auto while the route comes up", false, Dashboard.shown)
            Dashboard.onDashReady(ctx, vp); assertTrue("reconnected before guidance began", Dashboard.shown)
            Dashboard.stepAside(ctx); repeat(3) { Dashboard.onGuidance(ctx) }
            Thread.sleep(2_500); assertTrue("back by itself", Dashboard.shown)
            Dashboard.stepAside(ctx); Dashboard.onGuidance(ctx); Dashboard.show(ctx, false)
            Thread.sleep(2_500); assertEquals("the rider wanted Android Auto", false, Dashboard.shown)
            Dashboard.onDashReady(ctx, vp); assertEquals(false, Dashboard.shown)
        } finally { Dashboard.reset(); vp.stop(); AaVideoBridge.pipeline = null; NextTurn.setEnabled(ctx, was) }
    }

    @Test fun knowsADeadNetwork() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        assertEquals("Wi-Fi Direct and hotspots have none", false, EasyConnProber.gone(ctx, null))
        cm.activeNetwork?.let { assertEquals("alive", false, EasyConnProber.gone(ctx, it)) }
        // Networks are numbered; far beyond any this phone has now.
        val dead = android.net.Network.fromNetworkHandle((60_000L shl 32) or ((cm.activeNetwork?.networkHandle ?: 0xcafed00dL) and 0xffffffffL))
        assertTrue("$dead", EasyConnProber.gone(ctx, dead))
    }

    @Test fun zontes368() = run(3_000L, 2_500L..4_500L, 30)
    @Test fun everyOther() = run(null, 0L..1_300L, 12)
}
