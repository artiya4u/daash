// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

/** The last [max] answers, each for [keepMs]. Only in memory: they are gone when the app closes. */
internal class Recent<K : Any, V : Any>(private val max: Int, private val keepMs: Long, private val now: () -> Long) {
    private class Kept<V>(val value: V, val at: Long)

    private val all = object : LinkedHashMap<K, Kept<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Kept<V>>) = size > max
    }

    @Synchronized
    operator fun get(key: K): V? {
        val kept = all[key] ?: return null
        if (now() - kept.at < keepMs) return kept.value
        all.remove(key)
        return null
    }

    @Synchronized
    operator fun set(key: K, value: V) { all[key] = Kept(value, now()) }
}
