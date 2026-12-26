package cx.exc.daash

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cx.exc.daash.aa.VideoDecoder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * On a phone, without a bike: Android Auto's picture is left out while the dashboard hides it, comes back clean, and what
 * that and the dashboard's drawing cost. `adb logcat -s DAASH-BENCH` has the figures.
 */
@RunWith(AndroidJUnit4::class)
class HiddenVideoTest {
    private val W = 800
    private val H = 480
    private fun say(s: String) = Log.i("DAASH-BENCH", s)
    private fun grey(i: Int) = 40 + (i * 7) % 170

    /** One access unit per frame, as Android Auto sends them: a keyframe only at the start and at [keys]. */
    private fun encode(n: Int, keys: Set<Int>): List<ByteArray> {
        val f = MediaFormat.createVideoFormat("video/avc", W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 3_000_000); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1000)
        }
        val c = MediaCodec.createEncoderByType("video/avc")
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = c.createInputSurface(); c.start()
        val out = ArrayList<ByteArray>(); var config = ByteArray(0); val info = MediaCodec.BufferInfo()
        val p = android.graphics.Paint()
        for (i in 0 until n) {
            if (i in keys) c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
            val cv = surface.lockHardwareCanvas()
            cv.drawColor(Color.rgb(grey(i), grey(i), grey(i)))
            // Something like a map moving at the edges; the middle stays plain, to be recognised.
            for (k in 0 until 60) { p.color = Color.HSVToColor(floatArrayOf((k * 37 % 360).toFloat(), .8f, .9f)); cv.drawRect((k * 53 + i * 5) % W.toFloat(), if (k % 2 == 0) k.toFloat() else H - 90f + k, (k * 53 + i * 5) % W + 40f, if (k % 2 == 0) k + 30f else H - 60f + k, p) }
            surface.unlockCanvasAndPost(cv)
            val until = SystemClock.uptimeMillis() + 2_000
            while (out.size <= i && SystemClock.uptimeMillis() < until) {
                val ix = c.dequeueOutputBuffer(info, 20_000); if (ix < 0) continue
                val b = ByteArray(info.size); c.getOutputBuffer(ix)!!.apply { position(info.offset); get(b) }
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) config = b
                else out += if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) config + b else b
                c.releaseOutputBuffer(ix, false)
            }
        }
        c.stop(); c.release(); surface.release()
        assertEquals("encoded", n, out.size)
        return out
    }

    /** The dash: the app's own compositor, drawing into a screen whose middle can be read. */
    private inner class Dash {
        private val t = HandlerThread("screen").apply { start() }
        /** The colours seen in the middle, in order. */
        val seen = java.util.Collections.synchronizedList(ArrayList<Int>())
        private val reader = ImageReader.newInstance(1280, 528, PixelFormat.RGBA_8888, 4).apply {
            setOnImageAvailableListener({ r ->
                r.acquireLatestImage()?.use { im ->
                    val y = im.planes[0]; val o = 264 * y.rowStride + 640 * y.pixelStride
                    val c = Color.rgb(y.buffer.get(o).toInt() and 0xFF, y.buffer.get(o + 1).toInt() and 0xFF, y.buffer.get(o + 2).toInt() and 0xFF)
                    if (seen.lastOrNull() != c) seen += c
                }
            }, Handler(t.looper))
        }
        val compositor = AaCompositor { say(it) }.also { it.start(W, H); it.setFrameCap(30); it.setOutput(reader.surface, 1280, 528, W, H, ScreenFit.STRETCH) }
        private val picture = Bitmap.createBitmap(1280, 528, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        fun dashboard(on: Boolean) = if (on) compositor.setLiveLayer({ _, _ -> picture }, { "same" }, { 125L }) else compositor.setLiveLayer(null, null)
        fun close() { compositor.release(); Thread.sleep(300); reader.close(); t.quitSafely() }
    }
    private fun isRed(c: Int) = Color.red(c) > 200 && Color.green(c) < 60

    @After fun show() { AaVideoBridge.onVideoShown = null; AaVideoBridge.setVideoHidden(false, ask = false) }

    @Test fun comesBackCleanAfterTheDashboard() {
        val back = 230
        val video = encode(300, setOf(back))
        val dash = Dash(); val dec = VideoDecoder(); var asked = 0
        dec.onDecoderError = { asked++ }
        dec.setSurface(dash.compositor.inputSurface); dec.mayPause = true
        AaVideoBridge.onVideoShown = { dec.videoShown() }
        fun play(from: Int, to: Int) { for (i in from until to) { dec.decode(video[i], 0, video[i].size); Thread.sleep(20) } }
        play(0, 100); Thread.sleep(300)
        assertTrue("Android Auto shows: ${dash.seen.size}", dash.seen.size > 20)
        dash.dashboard(true); Thread.sleep(400)
        assertTrue("hidden", AaVideoBridge.videoHidden)
        assertTrue("the dashboard shows", isRed(dash.seen.last()))
        dash.seen.clear()
        play(100, 200)
        Thread.sleep(3_500)                      // long enough for the stall watch, which must not fire
        assertTrue("only the dashboard: ${dash.seen}", dash.seen.all { isRed(it) })
        dash.dashboard(false); Thread.sleep(50)
        assertEquals("a keyframe was asked for", 1, asked)
        dash.seen.clear()
        play(200, back)
        assertTrue("still the dashboard while waiting, not the old picture: ${dash.seen}", dash.seen.all { isRed(it) })
        dash.seen.clear()
        play(back, 300); Thread.sleep(400)
        val greys = dash.seen.filter { !isRed(it) }.map { Color.red(it) }
        say("RESUME pictures after the keyframe: ${greys.size} of ${300 - back}; first $greys")
        assertTrue("moves again: ${greys.size}", greys.size > 25)
        assertTrue("starts with the new picture: ${greys.first()} for ${grey(back)}", (back..back + 5).any { abs(greys.first() - grey(it)) < 14 })
        assertTrue("ends right: ${greys.last()} for ${grey(299)}", abs(greys.last() - grey(299)) < 14)
        assertEquals("no restart in between", 1, asked)
        dec.stop("test"); dash.close()
    }

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)).bufferedReader().readText()
    /** Busy time of all cores, ms: the decoder works in another process. */
    private fun systemBusy(): Long = shell("cat /proc/stat").lineSequence().first().trim().split(Regex(" +")).drop(1).map { it.toLong() }.let { (it.sum() - it[3] - it[4] - it.drop(8).sum()) * 10 }

    @Test fun whatItCosts() {
        val video = encode(300, emptySet())
        val dash = Dash(); val dec = VideoDecoder(); var decoded = 0
        dec.onFpsChanged = { decoded += it }
        dec.setSurface(dash.compositor.inputSurface)
        for (i in 0 until 40) { dec.decode(video[i], 0, video[i].size); Thread.sleep(20) }
        dash.dashboard(true); Thread.sleep(500)
        // The dashboard is on throughout. [pause]: leave the hidden picture out (now), or decode it anyway (before).
        fun run(name: String, pause: Boolean, feed: Boolean = true) {
            dec.mayPause = pause; Thread.sleep(700); decoded = 0
            val cpu = Process.getElapsedCpuTime(); val sys = systemBusy(); val t = SystemClock.uptimeMillis()
            for (i in video.indices) { if (feed) dec.decode(video[i], 0, video[i].size); val w = t + (i + 1) * 33L - SystemClock.uptimeMillis(); if (w > 0) Thread.sleep(w) }
            val s = (SystemClock.uptimeMillis() - t) / 1000.0
            say("VIDEO %-8s app CPU %.1f ms/s, whole phone %.0f ms/s, %d frames decoded".format(name, (Process.getElapsedCpuTime() - cpu) / s, (systemBusy() - sys) / s, decoded))
        }
        for (round in 1..4) { run("before", false); run("now", true); run("no video", true, feed = false) }
        dec.stop("test"); dash.close()

        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        for (id in DashDesign.ids(ctx)) {
            val r = Dashboard.Renderer(ctx, DashDesign.load(ctx, id)); val d = Dashboard.example()
            repeat(30) { r.render(1280, 528, d, false); r.signature() }
            fun cost(n: Int, f: () -> Unit): Double { val a = Debug.threadCpuTimeNanos(); repeat(n) { f() }; return (Debug.threadCpuTimeNanos() - a) / 1e6 / n }
            say("DRAW %-9s redraw %.2f ms, look for changes %.3f ms".format(id, cost(150) { r.render(1280, 528, d, false) }, cost(500) { r.signature() }))
        }
    }

    /**
     * What the battery gives, unplugged: seven minutes, before-now-now-before 45 s each, so what else the phone does evens out.
     * In a screen of its own that says what to do: some phones freeze a test that isn't in front with the screen on. Only when asked (`-e battery yes`, or `rehearse` to try it plugged in), as it waits for the cable to be pulled; the figures are in
     * files/battery.txt of the app's own storage on the phone.
     */
    private inner class Instructions {
        private val ins = InstrumentationRegistry.getInstrumentation()
        private lateinit var big: android.widget.TextView
        private lateinit var small: android.widget.TextView
        private val screen = ins.startActivitySync(android.content.Intent(ins.targetContext, AboutActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        init {
            ins.runOnMainSync {
                screen.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                // The same light throughout, whatever the room does.
                screen.window.attributes = screen.window.attributes.apply { screenBrightness = 0.15f }
                fun line(size: Float) = android.widget.TextView(screen).apply { textSize = size; setTextColor(Color.WHITE); gravity = android.view.Gravity.CENTER; setPadding(40, 30, 40, 30) }
                big = line(38f); small = line(18f)
                screen.setContentView(android.widget.LinearLayout(screen).apply {
                    orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; setBackgroundColor(Color.BLACK)
                    addView(big); addView(small)
                })
            }
        }
        fun say(title: String, detail: String) = ins.runOnMainSync { big.text = title; small.text = detail }
        fun inFront() = screen.hasWindowFocus()
        fun close() = ins.runOnMainSync { screen.finish() }
    }

    @Test fun whatItTakesFromTheBattery() {
        val ins = InstrumentationRegistry.getInstrumentation(); val ctx = ins.targetContext
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("battery") in setOf("yes", "rehearse"))
        val rehearse = InstrumentationRegistry.getArguments().getString("battery") == "rehearse"   // plugged in, and short
        val file = java.io.File(ctx.filesDir, "battery.txt").apply { writeText("") }
        fun note(x: String) { say(x); file.appendText(x + "\n") }
        val bm = ctx.getSystemService(android.os.BatteryManager::class.java)
        fun state() = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))!!
        fun plugged() = state().getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
        val lock = ctx.getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "daash:bench")
        lock.acquire(60 * 60_000L)
        val ui = Instructions()
        try {
            ui.say("KEEP PLUGGED IN", "Getting ready…")
            val video = encode(300, emptySet())
            val dash = Dash(); val dec = VideoDecoder()
            dec.setSurface(dash.compositor.inputSurface)
            for (i in 0 until 40) { dec.decode(video[i], 0, video[i].size); Thread.sleep(20) }
            dash.dashboard(true)
            note("waiting for the cable to be pulled")
            if (rehearse) ui.say("KEEP PLUGGED IN", "Checking the test. Don't touch the phone.")
            else ui.say("UNPLUG THE CABLE", "Then put the phone down and leave it.\nThis screen stays on by itself.")
            val until = SystemClock.elapsedRealtime() + 40 * 60_000L
            while (!rehearse && plugged() && SystemClock.elapsedRealtime() < until) Thread.sleep(1_000)
            if (!rehearse && plugged()) { note("never unplugged"); return }
            note("unplugged, measuring")
            Thread.sleep(10_000)
            for ((round, kind) in listOf("before", "now", "now", "before", "before", "now", "now", "before").withIndex()) {
                if (!rehearse) ui.say("MEASURING", "Don't touch the phone or plug it in.\nAbout ${Math.ceil((8 - round) * 50 / 60.0).toInt()} min left")
                dec.mayPause = kind == "now"; Thread.sleep(5_000)
                val mw = ArrayList<Double>(); val t = SystemClock.uptimeMillis(); val cpu = Process.getElapsedCpuTime()
                val volts = state().getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0) / 1000.0
                for (i in 0 until if (rehearse) 90 else 1_360) {
                    val v = video[i % video.size]; dec.decode(v, 0, v.size)
                    if (i % 15 == 0) mw += bm.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000.0 * volts
                    val w = t + (i + 1) * 33L - SystemClock.uptimeMillis(); if (w > 0) Thread.sleep(w)
                }
                val on = ctx.getSystemService(android.os.PowerManager::class.java).isInteractive
                note("BATTERY %-6s mean %.0f mW, median %.0f mW, app CPU %.0f ms/s, screen %s, took %.0f s%s".format(kind, mw.average(), mw.sorted()[mw.size / 2],
                    (Process.getElapsedCpuTime() - cpu) * 1000.0 / (SystemClock.uptimeMillis() - t), if (on) "on" else "off", (SystemClock.uptimeMillis() - t) / 1000.0, (if (plugged()) ", PLUGGED IN" else "") + if (ui.inFront()) "" else ", NOT IN FRONT"))
            }
            note("done")
            dec.stop("test"); dash.close()
            ui.say("DONE", if (rehearse) "The check is finished." else "Plug the cable back in.")
            val end = SystemClock.elapsedRealtime() + 20 * 60_000L
            while (!rehearse && !plugged() && SystemClock.elapsedRealtime() < end) Thread.sleep(1_000)
            Thread.sleep(3_000)
        } finally { ui.close(); lock.release() }
    }
}
