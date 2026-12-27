package cx.exc.daash

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class DashPhotoTest {
    private val mid = DashPhoto.Frame()

    @Test fun coversTheDashWhateverItsShape() {
        for ((pw, ph) in listOf(1920 to 1080, 1080 to 1920, 1920 to 1920, 1920 to 400, 50 to 50)) for ((w, h) in listOf(1280 to 528, 800 to 416, 720 to 1280, 1024 to 425))
            for (f in listOf(mid, DashPhoto.Frame(0f, 0f, 1f), DashPhoto.Frame(1f, 1f, 3f), DashPhoto.Frame(-5f, 9f, 99f))) {
                val (x, y, cw, ch) = DashPhoto.crop(pw, ph, w, h, f).toList()
                val at = "$pw×$ph on $w×$h, $f"
                assertTrue(at, x >= 0 && y >= 0 && x + cw <= pw + 0.01f && y + ch <= ph + 0.01f)
                assertEquals("$at: not stretched", w / h.toFloat(), cw / ch, 0.02f)
            }
        assertArrayEquals("the middle, all of its width", floatArrayOf(0f, 435f, 1080f, 450f), DashPhoto.crop(1080, 1320, 1200, 500, mid), 0.5f)
    }

    @Test fun followsTheFingerAndStopsAtTheEdge() {
        // A picture dragged down shows more of its top.
        val f = DashPhoto.move(1000, 1000, 800, 400, mid, 0f, 80f, 1f)
        assertEquals(0.4f, f.y, 0.001f); assertEquals(0.5f, f.x, 0.001f)
        var g = mid
        repeat(50) { g = DashPhoto.move(1000, 1000, 800, 400, g, 30f, 80f, 1f) }
        assertEquals("held at the top edge", 0.25f, g.y, 0.001f)
        g = DashPhoto.move(1000, 1000, 800, 400, g, 0f, -80f, 1f)
        assertEquals("and back at once", 0.35f, g.y, 0.001f)
        assertEquals(1f, DashPhoto.move(1000, 1000, 800, 400, mid, 0f, 0f, 0.2f).zoom, 0f)
        assertEquals(DashPhoto.MAX_ZOOM, DashPhoto.move(1000, 1000, 800, 400, mid, 0f, 0f, 50f).zoom, 0f)
    }

    @Test fun whiteCanAlwaysBeRead() {
        var last = 0f
        for (i in 0..100) {
            val bright = i / 100f; val a = DashPhoto.shade(bright)
            val contrast = 1.05 / ((bright * (1 - a)).toDouble().pow(2.2) + 0.05)
            assertTrue("$bright: $contrast", contrast >= 5.9)
            assertTrue(a >= last); last = a
        }
        assertEquals("a dark picture stays as it is, nearly", 0.2f, DashPhoto.shade(0.2f), 0f)
    }

    @Test fun onlyDarkWhereTheFiguresAre() {
        fun at(x: Float, y: Float) = DashPhoto.shadeAt(x, y, 0.5f, 0.6f)
        for ((x, y) in listOf(600f to 270f, 680f to 270f, 740f to 270f, 600f to 240f, 730f to 240f)) assertTrue("figures $x,$y", at(x, y) > 0.45f)
        for ((x, y) in listOf(130f to 200f, 60f to 200f, 220f to 200f)) assertTrue("speed $x,$y", at(x, y) > 0.55f)
        assertTrue("time", at(700f, 45f) > 0.49f && at(620f, 45f) > 0.3f)
        // The rest is the picture as it is.
        for ((x, y) in listOf(160f to 60f, 420f to 60f, 500f to 100f, 470f to 150f, 700f to 150f, 470f to 320f)) assertEquals("$x,$y", 0f, at(x, y), 0.001f)
        // No hard edges.
        for (x in 0..800 step 4) for (y in 0..330 step 4) assertTrue("$x,$y", kotlin.math.abs(at(x.toFloat(), y.toFloat()) - at(x + 1f, y + 1f)) < 0.02f)
    }

    @Test fun previewHasTheShapeOfTheDash() {
        assertEquals(800 to 330, PhotoActivity.sized(1280, 528)); assertEquals(450 to 800, PhotoActivity.sized(720, 1280))
    }
}
