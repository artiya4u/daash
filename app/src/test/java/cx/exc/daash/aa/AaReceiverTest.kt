package cx.exc.daash.aa

import org.junit.Assert.assertTrue
import org.junit.Test

class AaReceiverTest {
    /** Whoever connects can ask for the microphone: never open this to a network. */
    @Test
    fun listensOnThisPhoneOnly() = AaReceiver.listen(0).use { assertTrue(it.inetAddress.isLoopbackAddress) }
}
