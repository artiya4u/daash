// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash.aa

/**
 * Whether Android Auto should draw at all. A head unit that shows its own screen takes "video focus" away, and Android
 * Auto stops drawing and sending its picture until it is given back; the session goes on. Used while our dashboard is on
 * the dash, if the rider turned that on ([cx.exc.daash.AppSettings.pausePicture]).
 */
class PictureFocus(private val nowMs: () -> Long, private val send: (gain: Boolean) -> Unit) {
    @Volatile var paused = false
        private set
    @Volatile private var pausedAt = 0L

    @Synchronized
    fun pause() {
        if (paused) return
        paused = true
        pausedAt = nowMs()
        send(false)
    }

    /** False if there was nothing to give back. */
    @Synchronized
    fun resume(): Boolean {
        if (!paused) return false
        paused = false
        send(true)
        return true
    }

    /** Android Auto asked for the focus itself (a route was started on the phone…) and gets it. */
    @Synchronized
    fun granted() { paused = false }

    /** Android Auto lets go of the focus: the rider left it, unless it is only its answer to [pause]. */
    fun isExit(): Boolean = !(paused && nowMs() - pausedAt < ANSWER_MS)

    /** The session ended so soon after [pause] that this is what ended it. */
    fun endedSession(): Boolean = paused && nowMs() - pausedAt < BLAME_MS

    private companion object {
        const val ANSWER_MS = 3_000L
        const val BLAME_MS = 15_000L
    }
}
