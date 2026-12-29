// Ported from headunit-revived (AGPLv3): aap/protocol/messages/Messages.kt
package cx.exc.daash.aa

object Messages {
    const val DEF_BUFFER_LENGTH = 131080

    /** 1.[minor] ([AaVersion]). */
    fun versionRequest(minor: Int): ByteArray = createRawMessage(0, 3, 1, byteArrayOf(0, 1, 0, minor.toByte()))

    // byte ac_buf [] = {0, 3, 0, 4, 0, 4, 8, 0};
    val statusOk: ByteArray
        get() = createRawMessage(0, 3, 4, byteArrayOf(8, 0), 2)

    fun createRawMessage(chan: Int, flags: Int, type: Int, data: ByteArray): ByteArray =
        createRawMessage(chan, flags, type, data, data.size)

    private fun createRawMessage(chan: Int, flags: Int, type: Int, data: ByteArray, size: Int): ByteArray {
        val total = 6 + size
        val buffer = ByteArray(total)

        buffer[0] = chan.toByte()
        buffer[1] = flags.toByte()
        Utils.intToBytes(size + 2, 2, buffer)
        Utils.intToBytes(type, 4, buffer)

        System.arraycopy(data, 0, buffer, 6, size)
        return buffer
    }
}
