// Ported from headunit-revived (AGPLv3): aap/AapReadSingleMessage.kt
package cx.exc.daash.aa

/**
 * What silence means. Android Auto normally sends its picture all the time, so 15 s without anything is a lost connection.
 * Asked not to draw ([PictureFocus]) it has nothing to say: then it is asked whether it is still there.
 */
internal class Silence(private val paused: () -> Boolean, private val ping: () -> Unit) {
    private var unanswered = 0
    private var asked = false

    /** How long to wait for the next message. */
    fun timeoutMs(): Int { asked = paused(); return if (asked) PAUSED_MS else TIMEOUT_MS }

    fun heard() { unanswered = 0 }

    /** Nothing came for [timeoutMs]. True if the connection is lost. */
    fun lost(): Boolean {
        if (!asked && !paused()) return true
        if (unanswered >= UNANSWERED) return true      // 25 s without a word
        unanswered++
        ping()
        return false
    }

    private companion object {
        const val TIMEOUT_MS = 15_000
        /** Tried with the real Android Auto (PausedAndroidAutoTest). Longer would wake both sides less: 15 s and 2 unanswered, once that is tried too. */
        const val PAUSED_MS = 5_000
        const val UNANSWERED = 4
    }
}

internal class AapReadSingleMessage(connection: AccessoryConnection, ssl: AapSsl, handler: AapMessageHandler, private val silence: Silence)
    : AapRead.Base(connection, ssl, handler) {

    private val recvHeader = AapMessageIncoming.EncryptedHeader()
    // 4MB to handle large I-frames.
    private val msgBuffer = ByteArray(4 * 1024 * 1024)
    private val fragmentSizeBuffer = ByteArray(4)

    override fun doRead(connection: AccessoryConnection): Int {
        try {
            val isSocket = connection is SocketAccessoryConnection
            val timeout = if (isSocket) silence.timeoutMs() else 0
            val headerSize = connection.recvBlocking(recvHeader.buf, recvHeader.buf.size, timeout, true)
            if (headerSize != AapMessageIncoming.EncryptedHeader.SIZE) {
                if (headerSize == -1) {
                    AaLog.i("AapRead: Connection closed (EOF). Disconnecting.")
                    return -1
                } else if (headerSize == 0) {
                    if (isSocket) {
                        if (!silence.lost()) return 0
                        AaLog.w("AapRead: nothing from Android Auto for too long - connection lost.")
                        return -1
                    }
                    return 0
                } else {
                    AaLog.e("AapRead: Partial header read. Expected ${AapMessageIncoming.EncryptedHeader.SIZE}, got $headerSize. Skipping.")
                    return 0
                }
            }

            silence.heard()
            recvHeader.decode()

            if (isMagicGarbage(recvHeader.buf, 0, recvHeader.buf.size)) {
                AaLog.i("AapRead: Magic Garbage detected in header. Clean disconnect.")
                return -2
            }

            if (recvHeader.flags == 0x09) {
                val readSize = connection.recvBlocking(fragmentSizeBuffer, 4, 10000, true)
                if (readSize != 4) {
                    AaLog.e("AapRead: Failed to read fragment total size. Skipping.")
                    return 0
                }
            }

            if (recvHeader.enc_len > msgBuffer.size || recvHeader.enc_len < 0) {
                AaLog.e("AapRead: Invalid message size (${recvHeader.enc_len} bytes). Skipping.")
                return 0
            }

            val msgSize = connection.recvBlocking(msgBuffer, recvHeader.enc_len, 10000, true)
            if (msgSize != recvHeader.enc_len) {
                if (msgSize == -1) {
                    AaLog.i("AapRead: Connection closed during body read.")
                    return -1
                }
                AaLog.e("AapRead: Failed to read full message body. Expected ${recvHeader.enc_len}, got $msgSize. Skipping.")
                return 0
            }

            val msg = AapMessageIncoming.decrypt(recvHeader, 0, msgBuffer, ssl)
            if (msg == null) {
                if (ssl is AapSslContext && ssl.isUserDisconnect) {
                    AaLog.i("AapRead: Magic Garbage detected in decryption. Triggering clean disconnect.")
                    return -2
                }
                return 0
            }

            handler.handle(msg)
            return 0
        } catch (e: Exception) {
            AaLog.e("AapRead: Error in read loop (ignored): ${e.message}")
            return 0
        }
    }

    private fun isMagicGarbage(buffer: ByteArray, start: Int, length: Int): Boolean {
        if (length < 4) return false
        for (i in 0 until 4.coerceAtMost(length)) {
            if (buffer[start + i] != 0xFF.toByte()) return false
        }
        return true
    }
}
