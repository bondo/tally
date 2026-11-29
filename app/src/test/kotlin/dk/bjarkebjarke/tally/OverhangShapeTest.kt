package dk.bjarkebjarke.tally

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * M1-131 (R1-01): the Overhang shape is the canvas's 04-4 artboard, viewBox 100, and the in-app mark and the launcher
 * foreground draw the same path data, so the two copies cannot drift apart.
 */
class OverhangShapeTest {
    private val foregroundPaths: List<String> =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("src/main/res/drawable/ic_launcher_foreground.xml"))
            .getElementsByTagName("path")
            .let { nodes -> List(nodes.length) { (nodes.item(it) as Element).getAttribute("android:pathData") } }

    @Test
    fun theShapeIsTheSignedOff04_4Artboard() {
        OverhangShape.ROOF shouldBe "M19,45L50,20L81,45"
        OverhangShape.CHECK shouldBe "M33,56L37.5,60.5L45,52"
        OverhangShape.ROWS shouldBe "M51,57H66M34,69H66"
        OverhangShape.ROOF_WIDTH shouldBe 7f
        OverhangShape.LINE_WIDTH shouldBe 5f
    }

    @Test
    fun theLauncherForegroundDrawsTheSamePaths() {
        foregroundPaths shouldBe
            listOf(OverhangShape.ROOF, OverhangShape.CARD, OverhangShape.CHECK, OverhangShape.ROWS)
    }
}
