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
    /** [sent] is what the rider searched for, not the place chosen from what was found. */
    private var sentSearch = false
    /** The old route goes on while the rider looks: Android Auto saying so again is not the new one. */
    private var oldGoesOn = false
    /** The name is what was searched for. */
    @get:Synchronized var searched = false
        private set
    /** Android Auto was away meanwhile: the rider may have chosen another place in Google Maps itself. */
    @get:Synchronized var old = false
        private set

    /** To keep, with [restore]; "" for none. */
    @Synchronized fun saved(): Triple<String, Long, Boolean> = Triple(name, since, searched)
    @Synchronized fun restore(name: String, since: Long, searched: Boolean) { this.name = name; this.since = since; this.searched = searched; old = true }

    /** A place went to Google Maps; "" if it has no name here. [guiding]: the old route goes on, so nothing tells when this one starts. */
    @Synchronized fun sent(place: String, guiding: Boolean) {
        sentAt = now()
        sent = place.takeUnless { guiding }
        sentSearch = false
        oldGoesOn = false
        if (guiding) name = ""
    }

    /** The rider looks for [text], and chooses from what Google Maps finds. */
    @Synchronized fun search(text: String, guiding: Boolean) {
        sent = text
        sentAt = now()
        sentSearch = true
        oldGoesOn = guiding
    }

    /** Sent without Android Auto: Google Maps guides on the phone, and on the bike once that connects. */
    @Synchronized fun sentAlone(place: String) {
        name = place
        since = now()
        old = true
        searched = false
        sent = null
        stoppedAt = 0L
    }

    @Synchronized fun active() {
        if (oldGoesOn) return
        val place = sent
        when {
            place != null && now() - sentAt in 0..(if (sentSearch) CHOSEN_WITHIN_MS else STARTS_WITHIN_MS) -> {
                name = place; since = now(); old = false; searched = sentSearch
            }
            // Google Maps itself stops and goes on at once with the same route; a new one takes longer to choose.
            stoppedAt != 0L && now() - stoppedAt !in 0..SAME_WITHIN_MS -> name = ""
        }
        sent = null
        stoppedAt = 0L
    }

    @Synchronized fun stopped() { stoppedAt = now(); oldGoesOn = false }
    /** Android Auto is gone, the route may not be. */
    @Synchronized fun away() { old = true }
    /** Cancelled. */
    @Synchronized fun forget() { name = ""; forgetSearch() }
    /** Nothing was chosen. */
    @Synchronized fun forgetSearch() { sent = null; oldGoesOn = false }

    @Synchronized fun shown(): String = name.takeIf { stoppedAt == 0L && now() - since in 0..KEPT_MS }.orEmpty()

    /** Sent, and Google Maps still counts down; "" if nothing is on its way. */
    @Synchronized fun starting(): String = sent?.takeIf { !sentSearch && now() - sentAt in 0..STARTS_WITHIN_MS }.orEmpty()

    companion object {
        /** Google Maps counts down ten seconds before it guides. */
        const val STARTS_WITHIN_MS = 25_000L
        const val CHOSEN_WITHIN_MS = 5 * 60_000L
        const val SAME_WITHIN_MS = 2_000L
        /** A long rest, but not the next ride. */
        const val KEPT_MS = 3 * 60 * 60_000L
    }
}
