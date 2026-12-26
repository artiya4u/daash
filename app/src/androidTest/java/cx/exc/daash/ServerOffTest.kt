package cx.exc.daash

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cx.exc.daash.aa.AaReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/** Android Auto's server is off: the rider is told soon, sees how to start it, and the connection goes on once it runs. */
@RunWith(AndroidJUnit4::class)
class ServerOffTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private fun within(ms: Long, ok: () -> Boolean): Long? {
        val t = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - t < ms) { if (ok()) return SystemClock.elapsedRealtime() - t; Thread.sleep(50) }
        return null
    }

    /** For a device without Android Auto's server: it takes the server's port itself. */
    @Test fun toldSoonAndGoesOnOnceItRuns() {
        val port = try { ServerSocket(5277, 1, InetAddress.getByName("127.0.0.1")) } catch (_: Exception) { null }
        assumeTrue("Android Auto's server is running here", port != null); port!!.close()
        HeadUnitServer.forget()
        val vp = VideoPipeline(ctx, 0, 0, LogBus::log, compositor = true).also { it.start() }
        val receiver = AaReceiver(ctx, vp.decoderInputSurface()!!, LogBus::log, needsServer = true)
        try {
            receiver.start()
            val told = within(12_000) { HeadUnitServer.lastKnown == false }
            android.util.Log.i("DAASH-HUS", "told after $told ms"); assertNotNull(told)
            assertTrue("still trying", HeadUnitServer.dialling)
            ServerSocket().use { server ->
                server.reuseAddress = true; server.bind(InetSocketAddress("127.0.0.1", 5277)); server.soTimeout = 6_000
                val t = SystemClock.elapsedRealtime(); server.accept().close()
                android.util.Log.i("DAASH-HUS", "reached ${SystemClock.elapsedRealtime() - t} ms after it was started")
            }
            assertNotNull(within(2_000) { HeadUnitServer.lastKnown == true })
        } finally { receiver.stop(); vp.stop() }
        assertNotNull("let go", within(2_000) { !HeadUnitServer.dialling })
    }

    /** The card: every word of its button is there. `-e card yes`, as it opens the app; pictures go to its files, `card-*.png`. */
    @Test fun theCardSaysHow() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("card") == "yes")
        SetupHelper.markSeen(ctx)
        MainActivity.holdAutoConnect()   // to a bike saved here
        val a = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            for ((name, why) in listOf("start" to R.string.conn_detail_aa_not_started, "restart" to R.string.conn_detail_hus_wedged)) {
                ins.runOnMainSync { ConnectionState.set(Phase.ERROR, a.getString(why)) }
                Thread.sleep(1_500)
                ins.runOnMainSync {
                    assertEquals(View.VISIBLE, a.findViewById<View>(R.id.hus_banner).visibility)
                    assertEquals(3, a.findViewById<android.view.ViewGroup>(R.id.hus_steps).childCount)
                    val l = a.findViewById<TextView>(R.id.hus_open).layout
                    for (i in 0 until l.lineCount) assertEquals("the button is cut off", 0, l.getEllipsisCount(i))
                }
                val b = ins.uiAutomation.takeScreenshot()
                val lang = a.resources.configuration.locales[0].language
                java.io.File(ctx.filesDir, "card-$name-$lang.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
            }
            ins.runOnMainSync { ConnectionState.set(Phase.STOPPED, ""); HeadUnitServer.forget() }
            Thread.sleep(500)
            ins.runOnMainSync { assertEquals(View.GONE, a.findViewById<View>(R.id.hus_banner).visibility) }
        } finally {
            ins.runOnMainSync { a.finish() }
        }
    }
}
