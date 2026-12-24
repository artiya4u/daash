package daash.exc.cx

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingTest {
    @Test
    fun headUnitServerStepFrom17_4() {
        for (v in listOf("17.4.661404-release", "17.10.6", "18.0.1", null, "", "beta")) assertEquals(v, true, OnboardingActivity.needsHeadUnitServer(v))
        for (v in listOf("17.3.660104-release", "16.9.1", "9.4")) assertEquals(v, false, OnboardingActivity.needsHeadUnitServer(v))
    }
}
