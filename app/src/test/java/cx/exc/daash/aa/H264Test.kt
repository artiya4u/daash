package cx.exc.daash.aa

import org.junit.Assert.assertEquals
import org.junit.Test

class H264Test {
    private fun unit(vararg nals: Int, long: Boolean = true) =
        nals.flatMap { (if (long) listOf(0, 0, 0, 1) else listOf(0, 0, 1)) + listOf(it, 0x42, 0x11, 0x22) }.map { it.toByte() }.toByteArray()

    private fun kind(b: ByteArray, offset: Int = 0) = H264.kind(b, offset, b.size - offset)

    @Test fun tellsAKeyframeFromTheRest() {
        assertEquals(H264.Kind.KEY, kind(unit(0x65)))
        assertEquals(H264.Kind.KEY, kind(unit(0x67, 0x68, 0x65)))
        assertEquals(H264.Kind.KEY, kind(unit(0x09, 0x67, 0x68, 0x65, long = false)))
        assertEquals(H264.Kind.CONFIG, kind(unit(0x67, 0x68)))
        assertEquals(H264.Kind.OTHER, kind(unit(0x41)))
        assertEquals(H264.Kind.OTHER, kind(unit(0x09, 0x41)))
        assertEquals(H264.Kind.OTHER, kind(ByteArray(3)))
    }

    @Test fun readsFromTheOffset() {
        assertEquals(H264.Kind.KEY, kind(ByteArray(10) { 7 } + unit(0x65), offset = 10))
    }
}
