// Ported from headunit-revived (AGPLv3): aap/AapMessageHandler.kt
package cx.exc.daash.aa

internal interface AapMessageHandler {
    @Throws(HandleException::class)
    fun handle(message: AapMessage)

    class HandleException internal constructor(cause: Throwable) : Exception(cause)
}
