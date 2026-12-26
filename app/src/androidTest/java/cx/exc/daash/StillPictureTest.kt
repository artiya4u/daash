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

    @Test fun zontes368() = run(3_000L, 2_500L..4_500L, 30)
    @Test fun everyOther() = run(null, 0L..1_300L, 12)
}
