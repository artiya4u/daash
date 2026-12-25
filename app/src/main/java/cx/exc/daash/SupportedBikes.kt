// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import java.text.Normalizer

/** The bikes known to work or not, from assets/supported_bikes.txt. */
object SupportedBikes {
    const val ASSET = "supported_bikes.txt"

    enum class State(@StringRes val label: Int, @ColorRes val color: Int) {
        WORKS(R.string.bikes_works, R.color.status_live),
        TESTING(R.string.bikes_testing, R.color.status_busy),
        TRY(R.string.bikes_try, R.color.accent),
        UNLIKELY(R.string.bikes_unlikely, R.color.status_idle),
        NO(R.string.bikes_no, R.color.status_error),
    }

    data class Bike(val brand: String, val model: String, val state: State, val aliases: List<String>) {
        private val words = plain((listOf(brand, model) + aliases).joinToString(" "))
        private val joined = words.replace(" ", "")

        /** Every word of [query] is somewhere, however it is spaced: "368g", "zontes 368", "x cape", "srk800". */
        fun matches(query: String): Boolean = plain(query).split(" ").filter { it.isNotEmpty() }.let { q ->
            q.all { it in words || it in joined } || (q.isNotEmpty() && q.joinToString("") in joined)
        }
    }

    fun parse(text: String): List<Bike> = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
        val f = line.split("|").map { it.trim() }
        Bike(f[0], f[1], State.valueOf(f[2].uppercase()), f.drop(3))
    }.toList()

    /** Small letters without accents; anything that isn't a letter or a digit is a space. */
    internal fun plain(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^a-z0-9]+"), " ").trim()
}
