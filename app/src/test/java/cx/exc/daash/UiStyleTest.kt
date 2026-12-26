package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every screen keeps to the rules in docs/design/APP-UI.md. */
class UiStyleTest {
    private val files = File("src/main/res/layout").listFiles()!!.sorted()
    private fun elements() = files.flatMap { f ->
        val all = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("*")
        (0 until all.length).map { f.name to all.item(it) as Element }
    }
    private fun Pair<String, Element>.at() = "$first ${second.getAttribute("android:id").substringAfter('/').ifEmpty { second.tagName.substringAfterLast('.') }}"
    private fun none(what: String, found: List<String>) = assertEquals(what, emptyList<String>(), found)

    @Test fun textComesInAFewSizes() {
        val sizes = setOf("12sp", "14sp", "16sp", "22sp", "24sp", "28sp", "72sp")
        none("sizes in layouts", elements().filter { (_, e) -> e.getAttribute("android:textSize").let { it.isNotEmpty() && it !in sizes } }.map { it.at() + " " + it.second.getAttribute("android:textSize") })
        val inStyles = Regex("textSize\">([^<]+)<").findAll(File("src/main/res/values/themes.xml").readText()).map { it.groupValues[1] }.filter { it !in sizes }.toList()
        none("sizes in themes.xml", inStyles)
        // Pictures (the dashboards, VideoPipeline's test card) have their own.
        val code = File("src/main/java/cx/exc/daash").listFiles()!!.filter { it.extension == "kt" && it.name !in setOf("DashPackRenderer.kt", "VideoPipeline.kt") }
        none("sizes in code", code.flatMap { f -> Regex("textSize = ([0-9.]+)f").findAll(f.readText()).map { "${it.groupValues[1]}sp" }.filter { it !in sizes }.map { "${f.name} $it" } })
    }

    @Test fun heavierTextIsAFontNotAStyle() =
        none("textStyle", elements().filter { (_, e) -> e.hasAttribute("android:textStyle") }.map { it.at() })

    @Test fun buttonsAreOfOneKindOrAnother() {
        val kinds = setOf(
            "Widget.OpenCfMoto.Button.Primary", "Widget.OpenCfMoto.Button.Secondary", "Widget.OpenCfMoto.Button.Text",
            "Widget.OpenCfMoto.Button.Text.Remove",
            "Widget.Material3.Button.IconButton", "SetupButton", "QrZoom", "HudButton",
        )
        val buttons = elements().filter { (_, e) -> e.tagName.endsWith("Button") && !e.tagName.endsWith("ImageButton") }
        none("a style of its own", buttons.filter { (_, e) -> e.getAttribute("style").removePrefix("@style/") !in kinds }.map { it.at() })
        val own = listOf("android:textSize", "android:textColor", "android:minHeight", "app:cornerRadius", "app:backgroundTint", "app:strokeColor", "android:fontFamily")
        none("its own looks", buttons.flatMap { b -> own.filter { b.second.hasAttribute(it) }.map { b.at() + " " + it } })
    }

    /** They stand under each other: the same shape, and the same height across a card. */
    @Test fun buttonsMatchEachOther() {
        val themes = File("src/main/res/values/themes.xml").readText()
        fun of(style: String, item: String) = Regex("<style name=\"${Regex.escape(style)}\".*?</style>", RegexOption.DOT_MATCHES_ALL).find(themes)!!.value
            .let { Regex("name=\"$item\">([^<]+)<").find(it)!!.groupValues[1] }
        assertEquals("a button's shape is Material's", 0, Regex("name=\"cornerRadius\"").findAll(themes).count())
        assertEquals(of("Widget.OpenCfMoto.Button.Primary", "android:minHeight"), of("SetupButton", "android:minHeight"))
        val across = elements().filter { (_, e) -> e.getAttribute("style") == "@style/Widget.OpenCfMoto.Button.Secondary" && e.getAttribute("android:layout_width") == "match_parent" }
        none("across a card, so a SetupButton", across.map { it.at() })
    }

    @Test fun switchesAreAllAlike() =
        none("switch", elements().filter { (_, e) -> e.tagName.endsWith("Switch") && !e.getAttribute("style").startsWith("@style/SetupSwitch") }.map { it.at() })

    @Test fun coloursHaveNames() = none(
        "colour",
        elements().flatMap { e -> (0 until e.second.attributes.length).map { e.second.attributes.item(it) }.filter { it.nodeValue.matches(Regex("#[0-9A-Fa-f]{3,8}")) }.map { e.at() + " " + it.nodeName } },
    )
}
