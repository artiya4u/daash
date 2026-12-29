// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

/**
 * What Google Maps says about where the route goes. Its address of a place without a street is a location code, "74JC+P7W,
 * Chiang Khruea", which tells a rider nothing; the name ("7-Eleven") only comes with the last step.
 */
internal object PlaceText {
    private val CODE = Regex("(?<![0-9A-Z])[23456789CFGHJMPQRVWX]{2,8}\\+[23456789CFGHJMPQRVWX]{2,7}(?![0-9A-Z])[,\\s]*", RegexOption.IGNORE_CASE)

    fun hasCode(text: String): Boolean = CODE.containsMatchIn(text)
    fun withoutCode(text: String): String = CODE.replace(text, "").trim(' ', ',')

    /** The name in the texts of the last step, [address] being what is known already; "" if there is none. */
    fun name(texts: List<String>, address: String): String =
        texts.map { it.trim() }.firstOrNull { it.isNotEmpty() && !hasCode(it) && it != address && it != withoutCode(address) }.orEmpty()
}
