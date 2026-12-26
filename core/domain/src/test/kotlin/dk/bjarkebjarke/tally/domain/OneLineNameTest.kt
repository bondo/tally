package dk.bjarkebjarke.tally.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

// The mandatory line breaks of Unicode (UAX 14: BK, CR, LF, NL).
private val breaks = listOf('\n', '\r', '\u000B', '\u000C', '\u0085', '\u2028', '\u2029')

private val breakRuns = Arb.string(1..5, Arb.element(breaks).map { Codepoint(it.code) })

// Words with no line break, a space inside them or at either end included.
private val words = Arb.string(1..8, Arb.element(listOf('a', 'æ', ' ', '\t', '1')).map { Codepoint(it.code) })

/** trace: M2-337 ITEM-01.1 LIST-02.1 LIST-03.1 */
class OneLineNameTest :
    FunSpec({
        test("each kind of line break, and CR LF, becomes one space") {
            breaks.forEach { Validation.oneLine("a${it}b") shouldBe "a b" }
            Validation.oneLine("Mælk\r\nBrød\n\nÆg") shouldBe "Mælk Brød Æg"
        }

        test("a run at either end becomes one space") {
            Validation.oneLine("\r\n\r\nMælk\n\n") shouldBe " Mælk "
            Validation.oneLine("\n") shouldBe " "
        }

        test("text without line breaks is unchanged") {
            checkAll(words) { Validation.oneLine(it) shouldBe it }
        }

        test("every run of line breaks between words becomes exactly one space") {
            checkAll(Arb.list(words, 1..5), breakRuns) { parts, run ->
                Validation.oneLine(parts.joinToString(run)) shouldBe parts.joinToString(" ")
            }
        }
    })
