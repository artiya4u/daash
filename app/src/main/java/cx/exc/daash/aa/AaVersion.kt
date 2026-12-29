// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash.aa

/**
 * The protocol version asked of Android Auto. From 1.6 it tells where the route goes and how far that is ([AapControlNav]); to
 * 1.2, asked for until v1.3.5, only the next turn. A phone that doesn't get on with the newer one gets the old one again.
 */
internal class AaVersion {
    private var refused = false
    private var failed = 0
    @get:Synchronized val minor: Int get() = if (refused || failed >= TRIES) OLD else NEW

    /** The phone's answer to [asked]. False: ask again, with [minor] as it is now. */
    @Synchronized fun answered(asked: Int, status: Int): Boolean {
        if (status == 0 || asked == OLD) return true
        refused = true
        return false
    }

    private var pictured = false
    @Synchronized fun begin(): Int { pictured = false; return minor }
    /** Android Auto draws: this version is fine. */
    @Synchronized fun works() { pictured = true; failed = 0 }
    /** A connection that asked for [asked] is over. */
    @Synchronized fun ended(asked: Int) { if (asked != OLD && !pictured) failed++ }

    companion object {
        const val NEW = 7
        const val OLD = 2
        /** Once can be the rider pressing Stop. */
        const val TRIES = 2
        /** Until the app is started again. */
        val current = AaVersion()

        /** The status in a version response of [size] bytes: after the header (6), major and minor. 0 if it has none. */
        fun status(answer: ByteArray, size: Int): Int =
            if (size < 12) 0 else ((answer[10].toInt() and 0xFF) shl 8) or (answer[11].toInt() and 0xFF)
    }
}
