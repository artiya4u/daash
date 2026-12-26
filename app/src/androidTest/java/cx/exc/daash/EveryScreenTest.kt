package cx.exc.daash

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.core.widget.NestedScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A picture of every screen, top and bottom, to look at together: `-e screens yes`, then files/screens. Not on a phone in use: it opens everything. */
@RunWith(AndroidJUnit4::class)
class EveryScreenTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext

    private fun save(name: String) = ins.uiAutomation.takeScreenshot()?.let { b ->
        File(ctx.filesDir, "screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun scroller(v: View): View? = when {
        !v.isShown -> null
        (v is ScrollView || v is NestedScrollView) && (v.canScrollVertically(1) || v.canScrollVertically(-1)) -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { scroller(v.getChildAt(it)) }
        else -> null
    }

    private fun shoot(a: Activity, name: String) {
        Thread.sleep(1_200); save(name)
        for (part in 2..4) {
            var moved = false
            ins.runOnMainSync { scroller(a.window.decorView)?.let { s -> if (s.canScrollVertically(1)) { s.scrollBy(0, (s.height * 0.85f).toInt()); moved = true } } }
            if (!moved) return
            Thread.sleep(400); save("$name-$part")
        }
    }

    private fun open(name: String, intent: Intent, also: (Activity) -> Unit = {}) {
        val a = try { ins.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { android.util.Log.w("DAASH-SCREENS", "$name: $e"); return }
        try { shoot(a, name); also(a) } finally { ins.runOnMainSync { a.finish() }; Thread.sleep(300) }
    }

    @Test fun every() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("screens") == "yes")
        File(ctx.filesDir, "screens").deleteRecursively()
        SetupHelper.markSeen(ctx); MainActivity.holdAutoConnect()
        fun of(c: Class<*>) = Intent(ctx, c)
        open("01-dash", of(MainActivity::class.java)) { a ->
            for ((i, tab) in listOf("ride", "settings").withIndex()) {
                ins.runOnMainSync { ((a.findViewById<View>(R.id.tabs) as? ViewGroup)?.getChildAt(i + 1))?.performClick() }
                shoot(a, "0${i + 2}-$tab")
            }
        }
        open("04-designs", of(DesignActivity::class.java))
        open("06-garage", of(GarageActivity::class.java)) { a ->
            val bike = BikeMemory.devices(ctx).firstOrNull() ?: return@open
            for (dialog in listOf("promptRename", "askGauges", "askKeylessCode")) {
                ins.runOnMainSync { GarageActivity::class.java.getDeclaredMethod(dialog, SavedBike::class.java).apply { isAccessible = true }.invoke(a, bike) }
                Thread.sleep(900); save("07-${dialog.lowercase()}")
                ins.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); Thread.sleep(300); if (!a.hasWindowFocus()) ins.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); Thread.sleep(300)
            }
        }
        for (p in SettingsPage.entries) open("1${p.ordinal}-set-${p.name.lowercase()}", of(SettingsPageActivity::class.java).putExtra("page", p.name))
        open("20-buttons", of(ButtonMappingActivity::class.java))
        open("21-controls", of(ControlsActivity::class.java))
        open("22-dashview", of(HudViewActivity::class.java)) { a ->
            a.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            Thread.sleep(2_000); save("22-dashview-side")
        }
        open("23-fit", of(ScreenFitActivity::class.java))
        open("24-about", of(AboutActivity::class.java))
        open("25-logs", of(LogsActivity::class.java))
        open("26-rides-map", of(TripMapActivity::class.java).putExtra("all_trips", true))
        open("27-place", of(PickPlaceActivity::class.java).putExtra("name", "Home"))
        open("28-scan", of(QrScanActivity::class.java))
        open("30-guide", of(OnboardingActivity::class.java)) { a ->
            for (i in 1..4) { ins.runOnMainSync { a.findViewById<View>(if (i == 1) R.id.ob_primary else R.id.ob_secondary).let { b -> if (b.isShown) b.performClick() else a.findViewById<View>(R.id.ob_primary).performClick() } }; Thread.sleep(500); if (a.hasWindowFocus()) save("30-guide-p${i + 1}") }
        }
    }
}
