package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LanguageTest {
    /** The list in Settings, the phone's own list and the translations are the same ones. */
    @Test
    fun everyTranslationCanBeChosen() {
        val res = File("src/main/res")
        val translated = res.listFiles()!!.filter { it.name.startsWith("values-") && File(it, "strings.xml").exists() }.map { it.name.removePrefix("values-") } + "en"
        assertEquals(translated.toSet(), Language.NAMES.keys.toSet())
        assertEquals(Regex("name=\"(\\w+)\"").findAll(File(res, "xml/locales_config.xml").readText()).map { it.groupValues[1] }.toSet(), Language.NAMES.keys.toSet())
    }

    /** Nothing falls back to English, and every text takes the same values. */
    @Test
    fun everyTextIsInEveryLanguage() {
        val values = Regex("%\\d\\$\\w")
        fun texts(folder: String) = File("src/main/res/$folder").listFiles()!!.filter { it.name.startsWith("strings") }
            .flatMap { f -> Regex("<string name=\"(\\w+)\"([^>]*)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(f.readText()).filter { "translatable" !in it.groupValues[2] } }
            .associate { m -> m.groupValues[1] to values.findAll(m.groupValues[3]).map { it.value }.toSet() }
        val english = texts("values")
        for (l in Language.NAMES.keys - "en") {
            val own = texts("values-$l")
            assertEquals(l, emptySet<String>(), english.keys - own.keys)
            assertEquals(l, emptyList<String>(), english.keys.filter { own[it] != english[it] })
        }
    }
}
