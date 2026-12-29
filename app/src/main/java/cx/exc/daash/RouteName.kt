// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

/**
 * What the rider called the place the route goes to. Android Auto 18.2 doesn't tell where a route goes, only its next turn, so
 * this goes by what was sent from here. A wrong name is worse than none: whenever the route may be another one, there is none.
 * [now] is the time of day in ms, as the name outlives the app: the route does too, while the rider rests.
 */
internal class RouteName(private val now: () -> Long) {
    private var name = ""
    private var since = 0L
    private var sent: String? = null
    private var sentAt = 0L
    private var stoppedAt = 0L
    /** Android Auto was away meanwhile: the rider may have chosen another place in Google Maps itself. */
    @get:Synchronized var old = false
        private set

    /** To keep, with [restore]; "" for none. */
    @Synchronized fun saved(): Pair<String, Long> = name to since
    @Synchronized fun restore(name: String, since: Long) { this.name = name; this.since = since; old = true }

    /** A place went to Google Maps; "" if it has no name here. [guiding]: the old route goes on, so nothing tells when this one starts. */
    @Synchronized fun sent(place: String, guiding: Boolean) {
        sentAt = now()
        sent = place.takeUnless { guiding }
        if (guiding) name = ""
    }

    /** Sent without Android Auto: Google Maps guides on the phone, and on the bike once that connects. */
    @Synchronized fun sentAlone(place: String) {
        name = place
        since = now()
        old = true
        sent = null
        stoppedAt = 0L
    }

    @Synchronized fun active() {
        val place = sent
        when {
            place != null && now() - sentAt in 0..STARTS_WITHIN_MS -> { name = place; since = now(); old = false }
            // Google Maps itself stops and goes on at once with the same route; a new one takes longer to choose.
            stoppedAt != 0L && now() - stoppedAt !in 0..SAME_WITHIN_MS -> name = ""
        }
        sent = null
        stoppedAt = 0L
    }

    @Synchronized fun stopped() { stoppedAt = now() }
    /** Android Auto is gone, the route may not be. */
    @Synchronized fun away() { old = true }
    /** Cancelled, or the rider looks for a place in Google Maps. */
    @Synchronized fun forget() { name = ""; sent = null }
    @Synchronized fun forgetSent() { sent = null }

    @Synchronized fun shown(): String = name.takeIf { stoppedAt == 0L && now() - since in 0..KEPT_MS }.orEmpty()

    /** Sent, and Google Maps still counts down; "" if nothing is on its way. */
    @Synchronized fun starting(): String = sent?.takeIf { now() - sentAt in 0..STARTS_WITHIN_MS }.orEmpty()

    companion object {
        /** Google Maps counts down ten seconds before it guides. */
        const val STARTS_WITHIN_MS = 25_000L
        const val SAME_WITHIN_MS = 2_000L
        /** A long rest, but not the next ride. */
        const val KEPT_MS = 3 * 60 * 60_000L
    }
}
