package cx.exc.daash

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The rider's own picture, from picking to the dash. `-e photos yes`: replaces the one in use. Pictures from files/pics, results in files/out. */
@RunWith(AndroidJUnit4::class)
class PhotoDesignTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val pics get() = File(ctx.filesDir, "pics").listFiles().orEmpty().filter { it.name != "broken.jpg" }.sortedBy { it.name }
    private fun allowed() = assumeTrue(InstrumentationRegistry.getArguments().getString("photos") == "yes")
    private fun save(b: Bitmap, name: String) = File(ctx.filesDir, "out").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }

    @Test fun everyPictureOnEveryDash() {
        allowed(); assertTrue(pics.isNotEmpty())
        for (f in pics) {
            val b = DashPhoto.take(ctx, Uri.fromFile(f))
            assertTrue(f.name, maxOf(b.width, b.height) <= 1920)
            if (f.name == "exif.jpg") {
                assertTrue("upright", b.height > b.width)
                assertNull("no place in the copy", FloatArray(2).takeIf { @Suppress("DEPRECATION") android.media.ExifInterface(File(ctx.filesDir, "dash_photo_new.jpg").path).getLatLong(it) })
            }
            DashPhoto.keep(ctx, DashPhoto.Frame())
            val design = DashDesign.load(ctx, DashPhoto.ID); assertNotNull(design.photo)
            for ((w, h) in listOf(1280 to 528, 800 to 480, 720 to 712)) {
                val t = SystemClock.elapsedRealtime()
                val r = Dashboard.Renderer(ctx, design)
                for (day in listOf(true, false)) {
                    val out = r.render(w, h, Dashboard.example(), day)
                    save(out, "${f.nameWithoutExtension}-${w}x$h-${if (day) "day" else "night"}")
                }
                android.util.Log.i("DAASH-PHOTO", "${f.name} ${w}x$h: ${SystemClock.elapsedRealtime() - t} ms with saving")
            }
        }
        val before = DashPhoto.version(ctx)
        assertTrue("not a picture", runCatching { DashPhoto.take(ctx, Uri.fromFile(File(ctx.filesDir, "pics/broken.jpg"))) }.isFailure)
        assertEquals("and the old one stays", before, DashPhoto.version(ctx)); assertTrue(DashPhoto.exists(ctx))
        DashPhoto.remove(ctx); assertFalse(DashPhoto.exists(ctx)); assertNull(DashDesign.load(ctx, DashPhoto.ID).photo)
    }

    @Test fun framedByTouch() {
        allowed()
        DashPhoto.take(ctx, Uri.fromFile(pics.first { it.name == "exif.jpg" })); DashPhoto.keep(ctx, DashPhoto.Frame())
        val chosen = DashDesign.chosen(ctx)
        val a = ins.startActivitySync(Intent(ctx, PhotoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PhotoActivity
        try {
            Thread.sleep(2_500); save(ins.uiAutomation.takeScreenshot(), "screen-before")
            val v = a.findViewById<View>(R.id.photo_view); val at = IntArray(2); v.getLocationOnScreen(at)
            val x = at[0] + v.width / 2f; val y0 = at[1] + v.height * 0.2f; val t = SystemClock.uptimeMillis()
            for (i in 0..20) {
                val e = MotionEvent.obtain(t, t + i * 20, if (i == 0) MotionEvent.ACTION_DOWN else if (i == 20) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE, x, y0 + i * v.height * 0.03f, 0)
                ins.sendPointerSync(e); Thread.sleep(20)
            }
            Thread.sleep(1_500); save(ins.uiAutomation.takeScreenshot(), "screen-after")
            assertEquals("not on the dash yet", 0.5f, DashPhoto.frame(ctx).y, 0f)
            ins.runOnMainSync { a.findViewById<View>(R.id.photo_use).performClick() }
            Thread.sleep(500)
            assertTrue("${DashPhoto.frame(ctx)}", DashPhoto.frame(ctx).y < 0.45f)
            assertEquals(DashPhoto.ID, DashDesign.chosen(ctx))
        } finally { DashDesign.choose(ctx, chosen) }
        val d = ins.startActivitySync(Intent(ctx, DesignActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DesignActivity
        Thread.sleep(3_000)
        ins.runOnMainSync { (d.findViewById<View>(R.id.design_list).parent as android.widget.ScrollView).fullScroll(View.FOCUS_DOWN) }
        Thread.sleep(1_000); save(ins.uiAutomation.takeScreenshot(), "screen-designs")
        ins.runOnMainSync { d.finish() }
    }
}
