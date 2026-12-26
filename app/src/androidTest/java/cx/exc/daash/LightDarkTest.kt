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
        } finally { ins.runOnMainSync { ConnectionState.set(Phase.IDLE) }; night(false); main()?.finish() }
    }
}
