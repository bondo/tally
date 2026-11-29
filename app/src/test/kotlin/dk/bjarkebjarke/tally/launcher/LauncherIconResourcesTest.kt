package dk.bjarkebjarke.tally.launcher

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * M1-131 (owner decision 7242783951, icon 04-4 "Teal ground"): the adaptive icon's resources. The ground is
 * the theme's primary and the check its tertiary (design/tokens.json), the layers name colours only through @color
 * resources, and the monochrome layer is its own drawable, not the coloured foreground.
 */
class LauncherIconResourcesTest {
    private val res = File("src/main/res")

    private fun xml(path: String): Element =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File(res, path))
            .documentElement

    private fun colorResource(name: String): String {
        val nodes = xml("values/colors.xml").getElementsByTagName("color")
        return (0 until nodes.length)
            .map { nodes.item(it) as Element }
            .single { it.getAttribute("name") == name }
            .textContent
            .trim()
            .uppercase()
    }

    private fun lightToken(role: String): String {
        val tokens =
            File(checkNotNull(System.getProperty("tally.tokensFile"))).readText()
        val light = tokens.substringAfter("\"light\"").substringBefore("\"dark\"")
        return Regex("\"$role\":\\s*\"(#[0-9A-Fa-f]{6})\"").find(light)!!.groupValues[1].uppercase()
    }

    private fun layer(name: String): String =
        xml("mipmap-anydpi/ic_launcher.xml")
            .getElementsByTagName(name)
            .item(0)
            .attributes
            .getNamedItem("android:drawable")
            .nodeValue
            .removePrefix("@drawable/")

    @Test
    fun theGroundIsThePrimaryTokenAndTheCheckTheTertiaryToken() {
        colorResource("launcher_ground") shouldBe lightToken("primary")
        colorResource("launcher_accent") shouldBe lightToken("tertiary")
        colorResource("launcher_shape") shouldBe "#FFFFFF"
    }

    @Test
    fun theAdaptiveIconHasThreeLayersAndTheMonochromeOneIsItsOwn() {
        layer("background") shouldBe "ic_launcher_background"
        layer("foreground") shouldBe "ic_launcher_foreground"
        layer("monochrome") shouldBe "ic_launcher_monochrome"
        layer("monochrome") shouldNotBe layer("foreground")
    }

    @Test
    fun theLayersNameNoLiteralColour() {
        listOf("ic_launcher_background", "ic_launcher_foreground", "ic_launcher_monochrome").forEach {
            File(res, "drawable/$it.xml").readText().shouldNotContain("#")
        }
    }

    @Test
    fun thePlaceholderGreenIsGone() {
        File(res, "values/colors.xml").readText().uppercase().shouldNotContain("1B6B5A")
    }
}
