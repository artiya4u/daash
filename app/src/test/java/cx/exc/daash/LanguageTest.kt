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
}
