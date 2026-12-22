package dk.bjarkebjarke.tally

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.maps.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

// trace: M2-131.2

/**
 * M2-131 (review finding U-07): the Danish words that are decided. An item is a "ting", never a "vare" (stories
 * section 10), and one becomes a member of a household ("bliv medlem"), one does not take part in it ("deltag").
 * The verb "varer" (to last) is caught too: word such a text differently. `scripts/test_build_site.py` holds the same
 * pattern for the site pages.
 */
class DanishWordingTest {
    private val banned = Regex("""\b(vare(n|r|rne)?s?|varenavn\w*|vareliste\w*|deltag\w*)\b""", RegexOption.IGNORE_CASE)

    private fun texts(): Map<String, String> {
        val document =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(File("src/main/res/values-da/strings.xml"))
        val nodes = document.getElementsByTagName("*")
        return (0 until nodes.length)
            .map(nodes::item)
            .filter { it.nodeName == "string" || it.nodeName == "item" }
            .associate { node ->
                val name = (if (node.nodeName == "item") node.parentNode else node).attributes.getNamedItem("name")
                val quantity =
                    node.attributes
                        .getNamedItem("quantity")
                        ?.nodeValue
                        .orEmpty()
                "${name.nodeValue}$quantity" to node.textContent
            }
    }

    @Test
    fun noDanishTextUsesAWordThatWasDecidedAgainst() {
        val texts = texts()
        texts.shouldNotBeEmpty()
        texts.filterValues(banned::containsMatchIn).keys.shouldBeEmpty()
    }

    @Test
    fun theRuleCatchesTheOldWordingsAndLeavesOtherWordsAlone() {
        listOf(
            "Gem dine lister og varer",
            "Deltag i en husstand",
            "for at deltage i en anden",
            "Varens navn",
            "Vareliste",
        ).forEach { banned.containsMatchIn(it) shouldBe true }
        listOf("Din konto og dine ting", "Bliv medlem", "Det kan være svært", "Varighed").forEach {
            banned.containsMatchIn(it) shouldBe false
        }
    }
}
