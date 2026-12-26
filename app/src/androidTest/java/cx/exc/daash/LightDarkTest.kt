package cx.exc.daash

import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The phone goes dark during a ride: the main screen must not be made again, which would end a mirrored picture. `-e night yes`, as it changes the phone. */
@RunWith(AndroidJUnit4::class)
class LightDarkTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private fun night(on: Boolean) {
        ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand("cmd uimode night ${if (on) "yes" else "no"}")).use { it.readBytes() }
        Thread.sleep(2_500)
    }
    private fun main(): MainActivity? {
        var found: MainActivity? = null
        ins.runOnMainSync { found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
        return found
    }

    @Test fun waitsForTheEndOfTheRide() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("night") == "yes")
        SetupHelper.markSeen(ctx); MainActivity.holdAutoConnect()
        val before = AppTheme.chosen(ctx)
        ins.runOnMainSync { AppTheme.choose(ctx, AppTheme.PHONE) }
        night(false)
        val first = ins.startActivitySync(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            for (phase in listOf(Phase.MIRRORING, Phase.JOINING_WIFI, Phase.STREAMING)) {
                ins.runOnMainSync { ConnectionState.set(phase) }
                night(true)
                assertSame("$phase", first, main()); assertFalse(first.isDestroyed)
                night(false)
                assertSame("$phase", first, main())
            }
            night(true)
            ins.runOnMainSync { ConnectionState.set(Phase.STOPPED) }
            // Back to it after the ride.
            val other = ins.startActivitySync(Intent(ctx, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ins.runOnMainSync { other.finish() }
            Thread.sleep(2_500)
            assertNotSame("dark now", first, main())
        } finally { ins.runOnMainSync { ConnectionState.set(Phase.IDLE); AppTheme.choose(ctx, before) }; night(false); main()?.finish() }
    }

    /** Chosen in Settings, whatever the phone is. */
    @Test fun asChosen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("night") == "yes")
        SetupHelper.markSeen(ctx); MainActivity.holdAutoConnect()
        val before = AppTheme.chosen(ctx)
        fun day(a: android.app.Activity) = a.resources.getBoolean(R.bool.day)
        try {
            for (phoneDark in listOf(true, false)) {
                night(phoneDark)
                for ((theme, light) in listOf(AppTheme.LIGHT to true, AppTheme.DARK to false, AppTheme.PHONE to !phoneDark)) {
                    ins.runOnMainSync { AppTheme.choose(ctx, theme) }
                    for (c in listOf(MainActivity::class.java, AboutActivity::class.java)) {
                        val a = ins.startActivitySync(Intent(ctx, c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        org.junit.Assert.assertEquals("$theme, phone dark: $phoneDark, ${c.simpleName}", light, day(a))
                        if (c == MainActivity::class.java && theme == AppTheme.LIGHT && phoneDark) {
                            // Changed while it is open: made again at once, and not while connected.
                            ins.runOnMainSync { ConnectionState.set(Phase.MIRRORING); AppTheme.choose(ctx, AppTheme.DARK); assertFalse((a as MainActivity).followColours(chose = true)) }
                            Thread.sleep(1_500); assertSame("connected", a, main())
                            ins.runOnMainSync { ConnectionState.set(Phase.IDLE) }   // by itself, soon after
                            Thread.sleep(5_000); assertNotSame("idle", a, main()); assertFalse(day(main()!!))
                            ins.runOnMainSync { AppTheme.choose(ctx, theme) }
                        }
                        ins.runOnMainSync { a.finish() }; main()?.let { m -> ins.runOnMainSync { m.finish() } }
                        Thread.sleep(500)
                    }
                }
            }
        } finally { ins.runOnMainSync { ConnectionState.set(Phase.IDLE); AppTheme.choose(ctx, before) }; night(false) }
    }
}
