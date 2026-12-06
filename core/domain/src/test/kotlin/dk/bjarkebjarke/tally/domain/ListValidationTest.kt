package dk.bjarkebjarke.tally.domain

import dk.bjarkebjarke.tally.domain.list.ListKind
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

private const val CURRENT = 2026
private const val ASTRAL_END = 0x1F64F

private fun astral(n: Int) = "😀".repeat(n)

private fun text(codePoint: Int) = String(Character.toChars(codePoint))

// The blank code points as Validation trims them (U+0000 to U+0020 and White_Space), taken from Validation itself.
private val blankCodePoints =
    (0..ASTRAL_END).filter {
        it !in 0xD800..0xDFFF &&
            Validation.normalizedName(text(it)).isEmpty()
    }

private val blankRuns = Arb.string(0..10, Arb.element(blankCodePoints).map { Codepoint(it) })

// Non-blank BMP and non-BMP code points only, so the length is exactly what the generator asks for.
private val visible =
    Arb
        .int(0..ASTRAL_END)
        .filter { it !in 0xD800..0xDFFF && Validation.normalizedName(text(it)).isNotEmpty() }
        .map { Codepoint(it) }

class ListValidationTest :
    FunSpec({
        test("list name: any 1 to 80 code point name passes, 81 fails") {
            checkAll(Arb.string(1..80, visible)) { n ->
                ListValidation.listName(n) shouldBe null
            }
            checkAll(Arb.string(81..120, visible)) { n ->
                ListValidation.listName(n) shouldBe NameError.TooLong
            }
        }

        test("list name: non-BMP counts as one code point, blank is empty") {
            ListValidation.listName(astral(80)) shouldBe null
            ListValidation.listName(astral(81)) shouldBe NameError.TooLong
            ListValidation.listName("") shouldBe NameError.Empty
            ListValidation.listName("  \u0001　") shouldBe NameError.Empty
            ListValidation.normalizedListName("  Pack  ") shouldBe "Pack"
        }

        test("names: blank padding is trimmed before counting, blank code points inside count") {
            checkAll(blankRuns, Arb.string(80..80, visible), blankRuns) { l, core, r ->
                ListValidation.listName(l + core + r) shouldBe null
            }
            checkAll(Arb.string(1..30, visible), blankRuns, Arb.string(1..30, visible)) { a, mid, b ->
                ListValidation.listName(a + mid + b) shouldBe null
            }
        }

        test("item name: any 1 to 200 code point name passes, 201 fails") {
            checkAll(Arb.string(1..200, visible)) { n ->
                ListValidation.itemName(n) shouldBe null
            }
            checkAll(Arb.string(201..260, visible)) { n ->
                ListValidation.itemName(n) shouldBe NameError.TooLong
            }
        }

        test("item name: non-BMP counts as one code point, blank is empty, padding is trimmed first") {
            ListValidation.itemName(astral(200)) shouldBe null
            ListValidation.itemName(astral(201)) shouldBe NameError.TooLong
            ListValidation.itemName(" ".repeat(5) + "a".repeat(200) + "　") shouldBe null
            ListValidation.itemName("\t") shouldBe NameError.Empty
            ListValidation.normalizedItemName(" Milk ") shouldBe "Milk"
        }

        test("year: every year from 1900 to the current year plus 50 passes") {
            checkAll(Arb.int(1900..CURRENT + 50)) { y ->
                ListValidation.year(y, CURRENT) shouldBe null
            }
        }

        test("year: 1899 and the maximum plus one fail, so does anything outside") {
            ListValidation.year(1899, CURRENT) shouldBe YearError.OutOfRange
            ListValidation.year(CURRENT + 51, CURRENT) shouldBe YearError.OutOfRange
            checkAll(Arb.int(Int.MIN_VALUE..1899)) { ListValidation.year(it, CURRENT) shouldBe YearError.OutOfRange }
            checkAll(Arb.int(CURRENT + 51..Int.MAX_VALUE)) {
                ListValidation.year(it, CURRENT) shouldBe YearError.OutOfRange
            }
        }

        test("year: the maximum moves with the injected current year") {
            ListValidation.year(2100, 2050) shouldBe null
            ListValidation.year(2101, 2050) shouldBe YearError.OutOfRange
        }

        test("years: either year alone, both, any order, none, on a collection") {
            checkAll(Arb.int(1900..CURRENT + 50), Arb.int(1900..CURRENT + 50)) { a, b ->
                ListValidation.years(ListKind.COLLECTION, a, b, CURRENT) shouldBe null
                ListValidation.years(ListKind.COLLECTION, a, null, CURRENT) shouldBe null
                ListValidation.years(ListKind.COLLECTION, null, b, CURRENT) shouldBe null
            }
            ListValidation.years(ListKind.COLLECTION, null, null, CURRENT) shouldBe null
        }

        test("years: each year is checked on its own on a collection") {
            ListValidation.years(ListKind.COLLECTION, 1899, 2000, CURRENT) shouldBe YearsError.ReleaseOutOfRange
            ListValidation.years(ListKind.COLLECTION, 2000, CURRENT + 51, CURRENT) shouldBe
                YearsError.ReReleaseOutOfRange
            ListValidation.years(ListKind.COLLECTION, null, 1899, CURRENT) shouldBe YearsError.ReReleaseOutOfRange
        }

        test("years: refused on a plain list, none is fine") {
            ListValidation.years(ListKind.PLAIN, null, null, CURRENT) shouldBe null
            ListValidation.years(ListKind.PLAIN, 2000, null, CURRENT) shouldBe YearsError.NotOnPlainList
            ListValidation.years(ListKind.PLAIN, null, 2000, CURRENT) shouldBe YearsError.NotOnPlainList
            ListValidation.years(ListKind.PLAIN, 1500, 2000, CURRENT) shouldBe YearsError.NotOnPlainList
        }
    })
