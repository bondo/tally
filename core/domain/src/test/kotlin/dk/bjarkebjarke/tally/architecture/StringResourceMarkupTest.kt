package dk.bjarkebjarke.tally.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// trace: M2-163.4

class StringResourceMarkupTest {
    @TempDir
    lateinit var dir: File

    private fun violationsOf(
        resources: String,
        namespace: String = "urn:oasis:names:tc:xliff:document:1.2",
    ): List<String> {
        val file = File(dir, "strings.xml")
        file.writeText("<resources xmlns:xliff=\"$namespace\">$resources</resources>")
        return StringResourceRules.violations(file)
    }

    private fun string(text: String) = "<string name=\"a\">$text</string>"

    private fun group(
        text: String,
        attributes: String = "id=\"x\" example=\"y\"",
    ) = "<xliff:g $attributes>$text</xliff:g>"

    @Test
    fun theDefaultStringsAreMarkedUp() {
        StringResourceRules.violations(File("../../app/src/main/res/values/strings.xml")).shouldBeEmpty()
    }

    @Test
    fun rejectsEveryShapeOfFormatArgumentOutsideAGroup() {
        listOf("%s", "%d", "%1\$s", "%2\$d", "%1\$02d", "%.1f").forEach { argument ->
            violationsOf(string("Hello $argument")).single() shouldContain "a: $argument is outside"
        }
    }

    @Test
    fun rejectsOneBareArgumentBesideAWrappedOne() {
        violationsOf(string("${group("%1\$d")} of %2\$d")).single() shouldContain "%2\$d"
    }

    @Test
    fun rejectsABareArgumentInAPluralItemAndNamesIt() {
        violationsOf("<plurals name=\"p\"><item quantity=\"one\">%d day</item></plurals>")
            .single() shouldContain "p one: %d"
    }

    @Test
    fun rejectsABareArgumentInCdataAndInOtherMarkup() {
        violationsOf(string("<![CDATA[%s]]>")).size shouldBe 1
        violationsOf(string("<b>%s</b>")).size shouldBe 1
    }

    @Test
    fun rejectsAGroupOfAnotherNamespace() {
        violationsOf(string(group("%s")), namespace = "urn:other").size shouldBe 1
    }

    @Test
    fun rejectsAnArgumentGroupWithoutIdOrExample() {
        violationsOf(string(group("%s", "example=\"y\""))).single() shouldContain "has no id"
        violationsOf(string(group("%s", "id=\"x\""))).single() shouldContain "has no example"
        violationsOf(string(group("%s", "id=\" \" example=\"\""))).size shouldBe 2
    }

    @Test
    fun rejectsABareFixedNameAndAFixedNameGroupWithoutAnId() {
        listOf("Tally", "Google", "Google Play", "JSON", "CSV").forEach { name ->
            violationsOf(string("Open $name.")).single() shouldContain "$name is outside"
        }
        violationsOf(string(group("Tally", ""))).single() shouldContain "has no id"
    }

    @Test
    fun acceptsWrappedArgumentsAndNames() {
        violationsOf(string("${group("%1\$s")} on ${group("Tally", "id=\"app\"")}")).shouldBeEmpty()
    }

    @Test
    fun acceptsPercentSignsCommentsAndOtherWords() {
        violationsOf(string("100 %% sure, 50 % off")).shouldBeEmpty()
        violationsOf("<!-- %s in Tally -->${string("Tallying up")}").shouldBeEmpty()
    }

    @Test
    fun readsADoubledPercentAsALiteralPercentSign() {
        violationsOf(string("100%%sure, %%d")).shouldBeEmpty()
        violationsOf(string("%%%s")).single() shouldContain "a: %s is outside"
    }
}
